package app.nook.devices.wiz

import app.nook.devices.BEDROOM
import app.nook.devices.BulbLight
import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.DeviceUnreachableException
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.DeviceDriver
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Philips WiZ bulbs over local UDP. Bulbs are the registry entries of brand WIZ, tracked by MAC;
 * the last known IP is only a hint and is refreshed by broadcast when the bulb stops answering.
 * No polling: state is read in [refresh] and after each command.
 */
class WizDriver internal constructor(
    private val registry: DeviceRegistry,
    private val client: WizClient,
    private val log: DebugLog,
    private val setupStatus: SetupStatus,
) : DeviceDriver {

    constructor(env: DriverEnv) : this(
        env.registry,
        WizClient(UdpWizTransport(env.network.udp, env.network)),
        env.log,
        env.setupStatus,
    )

    override val brand = Brand.WIZ

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    override val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val lock = Any()
    private var configured: List<ConfiguredDevice> = emptyList()
    private val pilots = HashMap<DeviceId, WizPilot>()
    private val unreachable = HashSet<DeviceId>()
    private val commandMutex = Mutex()
    private var job: Job? = null
    private var scope: CoroutineScope? = null

    override fun start(scope: CoroutineScope) {
        if (job != null) return
        this.scope = scope
        job = scope.launch {
            registry.observe(Brand.WIZ).collect { list ->
                val fresh = synchronized(lock) {
                    configured = list
                    pilots.keys.retainAll(list.map { it.id }.toSet())
                    unreachable.retainAll(list.map { it.id }.toSet())
                    list.filter { it.id !in pilots }
                }
                publish()
                WizSetupStatus.update(setupStatus, list.size)
                // A newly added bulb gets its state read once; there is no polling.
                fresh.forEach { launch { runCatching { refreshOne(it) } } }
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        scope = null
    }

    override suspend fun refresh() {
        val list = synchronized(lock) { configured }
        list.forEach { cfg -> try { refreshOne(cfg) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    override suspend fun refresh(deviceId: DeviceId) {
        val cfg = synchronized(lock) { configured.firstOrNull { it.id == deviceId } } ?: return
        try { refreshOne(cfg) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    override suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit> {
        val cfg = synchronized(lock) { configured.firstOrNull { it.id == deviceId } }
            ?: return Result.failure(IllegalArgumentException("Unknown device $deviceId"))
        val params = paramsFor(command)
            ?: return Result.failure(FriendlyDeviceException("The bulb can't do that"))
        return commandMutex.withLock { run(cfg, command, params) }
    }

    private suspend fun run(cfg: ConfiguredDevice, command: DeviceCommand, params: Map<String, Any>): Result<Unit> {
        if (!client.onWifi()) {
            setReachable(cfg.id, false)
            return Result.failure(FriendlyDeviceException("Not on home Wi-Fi"))
        }
        var ip = cfg.lastKnownIp
        var sent: Result<Unit> = if (ip != null) client.setPilot(ip, params) else Result.failure(WizTimeoutException())
        if (sent.exceptionOrNull() is WizTimeoutException) {
            // The address may have changed: find the bulb by MAC and try once more.
            val moved = rediscover(cfg)
            if (moved != null) {
                ip = moved
                sent = client.setPilot(moved, params)
            }
        }
        sent.onFailure { e ->
            log.log(TAG, "${command::class.simpleName} failed for ${WizProtocol.maskMac(cfg.hardwareId)}: ${e.message}")
            client.lastRefusal?.let { log.log(TAG, it); client.lastRefusal = null }
            setReachable(cfg.id, false)
            return Result.failure(if (e is WizTimeoutException) DeviceUnreachableException(cfg.name) else e)
        }
        // Optimistic, then confirm with the bulb's own report (best effort).
        synchronized(lock) {
            pilots[cfg.id] = applyOptimistic(pilots[cfg.id], command)
            unreachable.remove(cfg.id)
        }
        publish()
        client.getPilot(ip!!).onSuccess { p ->
            synchronized(lock) { pilots[cfg.id] = p }
            publish()
        }
        return Result.success(Unit)
    }

    private suspend fun refreshOne(cfg: ConfiguredDevice) {
        if (!client.onWifi()) {
            log.log(TAG, "refresh skipped (no Wi-Fi)")
            setReachable(cfg.id, false)
            return
        }
        val ip = cfg.lastKnownIp
        var pilot = if (ip != null) client.getPilot(ip).getOrNull()?.takeIf { it.mac == null || it.mac == cfg.hardwareId } else null
        if (pilot == null) {
            val moved = rediscover(cfg)
            if (moved != null) pilot = client.getPilot(moved).getOrNull()
        }
        if (pilot == null) {
            log.log(TAG, "bulb ${WizProtocol.maskMac(cfg.hardwareId)} unreachable")
            client.lastRefusal?.let { log.log(TAG, it); client.lastRefusal = null }
            setReachable(cfg.id, false)
            return
        }
        synchronized(lock) {
            pilots[cfg.id] = pilot
            unreachable.remove(cfg.id)
        }
        publish()
    }

    /** Broadcasts to find [cfg] by MAC; stores and returns its new IP, or null. */
    private suspend fun rediscover(cfg: ConfiguredDevice): String? {
        val found = try {
            client.discover().firstOrNull { it.mac == cfg.hardwareId }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        if (found.ip != cfg.lastKnownIp) {
            log.log(TAG, "bulb ${WizProtocol.maskMac(cfg.hardwareId)} moved; address updated")
            registry.upsert(cfg.copy(lastKnownIp = found.ip))
        }
        return found.ip
    }

    private fun setReachable(id: DeviceId, reachable: Boolean) {
        val changed = synchronized(lock) { if (reachable) unreachable.remove(id) else unreachable.add(id) }
        if (changed) publish()
    }

    private fun publish() {
        val list = synchronized(lock) { configured.map { toDevice(it, pilots[it.id], it.id !in unreachable) } }
        _devices.value = list
    }

    companion object {
        private const val TAG = "wiz"

        fun paramsFor(command: DeviceCommand): Map<String, Any>? = when (command) {
            is DeviceCommand.SetPower -> mapOf("state" to command.on)
            is DeviceCommand.SetBrightness -> mapOf("state" to true, "dimming" to WizProtocol.toWizDimming(command.pct))
            is DeviceCommand.SetColorTemp ->
                mapOf("state" to true, "temp" to command.kelvin.coerceIn(WizProtocol.MIN_KELVIN, WizProtocol.MAX_KELVIN))
            is DeviceCommand.SetColor -> mapOf(
                "state" to true,
                "r" to command.r.coerceIn(0, 255),
                "g" to command.g.coerceIn(0, 255),
                "b" to command.b.coerceIn(0, 255),
            )
            is DeviceCommand.SetScene -> command.id.toIntOrNull()?.let { mapOf("state" to true, "sceneId" to it) }
            else -> null
        }

        internal fun applyOptimistic(old: WizPilot?, command: DeviceCommand): WizPilot {
            val p = old ?: WizPilot()
            return when (command) {
                is DeviceCommand.SetPower -> p.copy(on = command.on)
                is DeviceCommand.SetBrightness -> p.copy(on = true, dimming = WizProtocol.toWizDimming(command.pct))
                is DeviceCommand.SetColorTemp ->
                    p.copy(on = true, temp = command.kelvin.coerceIn(WizProtocol.MIN_KELVIN, WizProtocol.MAX_KELVIN), rgb = null, sceneId = null)
                is DeviceCommand.SetColor ->
                    p.copy(on = true, temp = null, rgb = (command.r shl 16) or (command.g shl 8) or command.b, sceneId = null)
                is DeviceCommand.SetScene -> p.copy(on = true, sceneId = command.id.toIntOrNull())
                else -> p
            }
        }

        internal fun toDevice(cfg: ConfiguredDevice, pilot: WizPilot?, reachable: Boolean = true): Device.Bulb {
            val light: BulbLight = pilot?.light ?: BulbLight.Temperature(2700)
            return Device.Bulb(
                id = cfg.id,
                name = cfg.name,
                roomId = cfg.roomId.ifBlank { BEDROOM },
                on = pilot?.on ?: false,
                brightness = WizProtocol.fromWizDimming(pilot?.dimming ?: 100),
                light = light,
                sceneId = pilot?.sceneId?.toString(),
                reachable = reachable,
            )
        }
    }
}

/** Short Settings line for the WiZ brand. */
object WizSetupStatus {
    fun update(status: SetupStatus, count: Int) {
        status.set(Brand.WIZ, if (count <= 0) SetupStatus.NOT_SET_UP else if (count == 1) "1 bulb" else "$count bulbs")
    }
}
