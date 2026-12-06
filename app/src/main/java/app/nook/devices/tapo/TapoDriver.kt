package app.nook.devices.tapo

import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.DeviceDriver
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.registry.ConfiguredDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Tapo P110 (geyser) driver. Talks to the plug only when started and asked: no background polling.
 * Turning on always arms the plug's own countdown (default and maximum 60 min).
 */
class TapoDriver internal constructor(
    private val service: TapoService,
    private val clock: () -> Long = System::currentTimeMillis,
) : DeviceDriver {
    constructor(env: DriverEnv) : this(TapoService.create(env))

    override val brand = Brand.TAPO

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    override val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val registry get() = service.registry
    private val log get() = service.log

    private class Conn(val ip: String, val api: TapoApi, val link: TapoLink, var verified: Boolean = false)

    private val lock = Mutex()
    private var configured: Map<String, ConfiguredDevice> = emptyMap()
    private val conns = HashMap<String, Conn>()
    private val plugs = LinkedHashMap<String, Device.Plug>()
    private val unreachable = HashSet<String>()
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private var lastRediscover = 0L

    override fun start(scope: CoroutineScope) {
        this.scope = scope
        job?.cancel()
        job = scope.launch {
            registry.observe(Brand.TAPO).collect { list -> onRegistry(list, scope) }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        scope = null
        conns.values.forEach { it.link.close() }
        conns.clear()
    }

    private suspend fun onRegistry(list: List<ConfiguredDevice>, scope: CoroutineScope) {
        val fresh = lock.withLock {
            val newIds = list.map { it.id }.filter { it !in plugs }
            configured = list.associateBy { it.id }
            plugs.keys.retainAll(configured.keys)
            unreachable.retainAll(configured.keys)
            conns.keys.retainAll(configured.keys)
            list.forEach { d ->
                plugs[d.id] = (plugs[d.id] ?: Device.Plug(d.id, d.name, d.roomId, on = false)).copy(name = d.name, roomId = d.roomId)
            }
            publish()
            newIds
        }
        runCatching { service.updateStatus() }
        fresh.forEach { id ->
            scope.launch {
                runCatching { refreshOne(id) }.onFailure { rethrowCancel(it) }
                // A newly added plug gets the safety cap right away.
                ensureSafetyCap(id)
            }
        }
    }

    override suspend fun refresh() {
        val ids = lock.withLock { configured.keys.toList() }
        coroutineScope {
            ids.map { id -> async { runCatching { refreshOne(id) }.onFailure { rethrowCancel(it) } } }.awaitAll()
        }
    }

    override suspend fun refresh(deviceId: DeviceId) {
        if (deviceId !in configured) return
        runCatching { refreshOne(deviceId) }.onFailure { rethrowCancel(it) }
    }

    override suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit> {
        if (deviceId !in configured) return Result.failure(IllegalArgumentException("Unknown plug"))
        return try {
            when (command) {
                is DeviceCommand.SetPower -> setPower(deviceId, command.on)
                is DeviceCommand.SetCountdown -> setCountdown(deviceId, command.minutes)
                else -> return Result.failure(FriendlyDeviceException("The geyser plug doesn't support that"))
            }
            runCatching { refreshOne(deviceId) }.onFailure { rethrowCancel(it) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TapoAuthException) {
            log.log(TapoService.TAG, "Login rejected")
            Result.failure(FriendlyDeviceException(e.message ?: KlapLink.AUTH_MESSAGE))
        } catch (e: FriendlyDeviceException) {
            Result.failure(e)
        } catch (e: Exception) {
            log.log(TapoService.TAG, "Command failed: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    private suspend fun setPower(id: String, on: Boolean) {
        val minutes = TapoMath.cappedMinutes(chosenMinutes(id))
        withDevice(id) { api ->
            if (on) {
                armSafetyCap(api)
                api.setPower(true)
                try {
                    api.setCountdown(minutes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Never leave the geyser on without its safety timer.
                    runCatching { api.setPower(false) }
                    throw FriendlyDeviceException("Couldn't set the safety timer, so the geyser stays off.")
                }
            } else {
                api.setPower(false)
                runCatching { api.setCountdown(null) }
            }
        }
    }

    /** Sets the plug's own 60 min auto-off. Failure is logged, never fatal (the countdown still follows). */
    private suspend fun armSafetyCap(api: TapoApi) {
        try {
            api.setSafetyCap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(TapoService.TAG, "Couldn't set the plug's own auto-off: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun ensureSafetyCap(id: String) {
        try {
            withDevice(id) { api -> armSafetyCap(api) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(TapoService.TAG, "Safety cap not set on a new plug: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun setCountdown(id: String, minutes: Int?) {
        if (minutes != null) remember(id, TapoMath.cappedMinutes(minutes))
        withDevice(id) { api ->
            // Only a running plug gets a live timer; otherwise the choice is used at the next turn-on.
            if (api.info().on) api.setCountdown(minutes?.let(TapoMath::cappedMinutes))
        }
    }

    private suspend fun chosenMinutes(id: String): Int? =
        lock.withLock { configured[id]?.extra?.get(EXTRA_MINUTES)?.toIntOrNull() }

    private suspend fun remember(id: String, minutes: Int) {
        val dev = lock.withLock { configured[id] } ?: return
        if (dev.extra[EXTRA_MINUTES] == minutes.toString()) return
        val updated = dev.copy(extra = dev.extra + (EXTRA_MINUTES to minutes.toString()))
        lock.withLock { configured = configured + (id to updated) }
        registry.upsert(updated)
    }

    private suspend fun refreshOne(id: String) {
        withDevice(id) { api ->
            val info = api.info()
            val energy = api.energy()
            val ends = if (info.on) api.countdownEndsAt(info) else null
            lock.withLock {
                val current = plugs[id] ?: return@withLock
                plugs[id] = current.copy(
                    on = info.on,
                    watts = energy.watts,
                    todayKwh = energy.todayKwh,
                    monthKwh = energy.monthKwh,
                    countdownEndsAt = ends,
                )
                publish()
            }
        }
    }

    /**
     * Runs [block] against the plug, creating the link on demand. Confirms the address still belongs
     * to this plug (MAC check) and, if the plug can't be reached there, looks for it on the network
     * once and retries.
     */
    private suspend fun <T> withDevice(id: String, block: suspend (TapoApi) -> T): T {
        val creds = service.credentials() ?: throw FriendlyDeviceException("Sign in to TP-Link in Settings first.")
        var rediscovered = false
        while (true) {
            val dev = lock.withLock { configured[id] } ?: throw FriendlyDeviceException("Plug not found")
            val ip = dev.lastKnownIp
            try {
                if (ip == null) throw WrongPlug()
                val conn = lock.withLock { conns[id]?.takeIf { it.ip == ip } ?: newConn(id, ip, creds) }
                if (!conn.verified) {
                    val mac = conn.api.info().mac
                    if (TapoMath.normalizeMac(mac) != TapoMath.normalizeMac(dev.hardwareId)) throw WrongPlug()
                    conn.verified = true
                }
                return block(conn.api).also { setReachable(id, true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val network = e is IOException || e is KlapException || e is WrongPlug
                if (!network || rediscovered) {
                    if (network) setReachable(id, false)
                    throw if (e is WrongPlug) IOException("Plug not at its last address") else e
                }
                rediscovered = true
                lock.withLock { conns.remove(id)?.link?.close() }
                if (!rediscover(dev, creds)) {
                    setReachable(id, false)
                    throw IOException("Plug not found on the network")
                }
            }
        }
    }

    private fun newConn(id: String, ip: String, creds: TapoCredentials): Conn {
        conns.remove(id)?.link?.close()
        val link = service.linkFactory.create(ip, creds)
        return Conn(ip, TapoApi(link, clock), link).also { conns[id] = it }
    }

    /** Scans for the plug by hardware id; stores its new address. At most once per 20 s. */
    private suspend fun rediscover(dev: ConfiguredDevice, creds: TapoCredentials): Boolean {
        val now = clock()
        if (now - lastRediscover < REDISCOVER_GAP_MS) return false
        lastRediscover = now
        val found = service.discover(creds).firstOrNull {
            TapoMath.normalizeMac(it.mac) == TapoMath.normalizeMac(dev.hardwareId)
        } ?: return false
        log.log(TapoService.TAG, "Plug ${TapoMath.tail(dev.hardwareId)} moved to ${TapoMath.tail(found.ip)}")
        registry.upsert(dev.copy(lastKnownIp = found.ip))
        lock.withLock { configured = configured + (dev.id to dev.copy(lastKnownIp = found.ip)) }
        return true
    }

    private suspend fun setReachable(id: String, reachable: Boolean) {
        lock.withLock {
            val changed = if (reachable) unreachable.remove(id) else unreachable.add(id)
            if (changed) publish()
        }
    }

    private fun publish() {
        _devices.value = plugs.map { (id, p) -> p.copy(reachable = id !in unreachable) }
    }

    private fun rethrowCancel(e: Throwable) {
        if (e is CancellationException) throw e
    }

    private class WrongPlug : Exception()

    companion object {
        const val EXTRA_MINUTES = "countdownMin"
        private const val REDISCOVER_GAP_MS = 20_000L
    }
}
