package app.nook.devices.tv

import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.DeviceDriver
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.driver.TvKey
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import app.nook.store.BrandSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.math.abs

/**
 * TCL Google TV over the Android TV Remote v2 protocol. One connection is opened on demand
 * (app/TV screen use, a command) and closed after [idleMs] without use; nothing polls in between.
 */
class TvDriver(
    private val registry: DeviceRegistry,
    private val log: DebugLog,
    private val setupStatus: SetupStatus,
    private val connector: RemoteConnector,
    private val discovery: TvDiscovery,
    private val idleMs: Long = IDLE_MS,
    /** Optional extra controls over the TV's debugging port; everything falls back to the remote when absent. */
    private val adb: TvAdb? = null,
    /** IR power key through the HomeMate blaster, used only when the TV doesn't answer on the network. */
    private val irPower: () -> app.nook.devices.driver.IrTvPower? = { null },
) : DeviceDriver {

    constructor(env: DriverEnv) : this(
        registry = env.registry,
        log = env.log,
        setupStatus = env.setupStatus,
        connector = TlsRemoteConnector(TvIdentityStore(env.secrets)::get, env.scope),
        discovery = NsdTvDiscovery(env.context, env.network),
        adb = TvAdb(env.registry, DadbConnector.create(env.context, env.secrets), env.log),
        irPower = { env.irTvPower },
    )

    override val brand = Brand.GOOGLE_TV

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    override val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private var scope: CoroutineScope? = null
    private var configured: ConfiguredDevice? = null
    private var live = TvLiveState()
    private var reachable = true
    private var nowPlaying: NowPlaying? = null
    private var connection: RemoteConnection? = null
    private var stateJob: Job? = null
    private var idleJob: Job? = null
    private val connectLock = Mutex()

    override fun start(scope: CoroutineScope) {
        stop()
        val own = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + scope.coroutineContext.minusKey(Job))
        this.scope = own
        own.launch {
            registry.observe(Brand.GOOGLE_TV).collect { list ->
                val cfg = list.firstOrNull()
                if (cfg?.id != configured?.id) {
                    closeConnection()
                    reachable = true
                }
                if (cfg == null || !TvAdb.isLinked(cfg)) nowPlaying = null
                configured = cfg
                if (cfg != null) setupStatus.set(Brand.GOOGLE_TV, TvSetup.PAIRED) else setupStatus.set(Brand.GOOGLE_TV, SetupStatus.NOT_SET_UP)
                if (cfg == null) live = TvLiveState()
                publish()
            }
        }
    }

    override fun stop() {
        closeConnection()
        scope?.cancel()
        scope = null
    }

    override suspend fun refresh() {
        if (configured == null) return
        try {
            ensureConnection()
            touch()
            fetchNowPlaying()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(TAG, "refresh: ${e.javaClass.simpleName}: ${e.message}")
            if (reachable) markUnreachable()
        }
    }

    override suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit> {
        val cfg = configured?.takeIf { it.id == deviceId }
            ?: return Result.failure(FriendlyDeviceException("TV isn't set up yet. Pair it in Settings."))
        return try {
            run(cfg, command)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(TAG, "${command.javaClass.simpleName} failed: ${e.javaClass.simpleName}: ${e.message}")
            if (e is IOException && reachable) markUnreachable()
            Result.failure(if (e is IOException) FriendlyDeviceException("Couldn't reach the TV.") else e)
        }
    }

    private suspend fun run(cfg: ConfiguredDevice, command: DeviceCommand) {
        when (command) {
            is DeviceCommand.SetPower -> setPower(cfg, command.on)
            is DeviceCommand.TvKey -> {
                val c = ensureConnection()
                c.sendKey(TvKeyCodes.of(command.key))
            }
            is DeviceCommand.TvVolume -> setVolume(command.level)
            is DeviceCommand.TvLaunchApp -> launchApp(cfg, command.appId)
            is DeviceCommand.TvText -> {
                if (command.text.isEmpty()) throw FriendlyDeviceException("Nothing to type.")
                typeText(cfg, command.text)
            }
            else -> throw FriendlyDeviceException("The TV can't do that.")
        }
        touch()
        if ((command is DeviceCommand.TvKey && command.key == TvKey.PLAY_PAUSE) || command is DeviceCommand.TvLaunchApp) {
            fetchNowPlaying(delayMs = NOW_PLAYING_SETTLE_MS)
        }
    }

    /** The debugging port when it is linked, else null: the extra controls are used only when linked. */
    private fun linkedAdb(cfg: ConfiguredDevice): TvAdb? = adb?.takeIf { TvAdb.isLinked(cfg) }

    /** Runs [block] on the debugging port if linked; true when it worked, false (silently) when it didn't or isn't linked. */
    private suspend fun viaAdb(cfg: ConfiguredDevice, what: String, block: suspend (TvAdb) -> Unit): Boolean {
        val a = linkedAdb(cfg) ?: return false
        return try {
            block(a)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(TAG, "adb $what failed, using the remote: ${e.message}")
            false
        }
    }

    private suspend fun launchApp(cfg: ConfiguredDevice, appId: String) {
        val learned = cfg.extra[TvApps.EXTRA_PENUMBRA_PACKAGE]
        val pkg = when {
            appId == TvApps.PENUMBRA -> learned
            "://" !in appId && AdbWhitelist.PackageName.matches(appId) -> appId
            else -> null
        }
        if (pkg != null && viaAdb(cfg, "launch") { it.launch(pkg) }) return
        ensureConnection().launch(TvApps.launchLink(appId, learned))
    }

    private suspend fun typeText(cfg: ConfiguredDevice, text: String) {
        if (TvTyping.canType(text) && viaAdb(cfg, "type") { it.type(text) }) return
        ensureConnection().sendText(text)
    }

    /** Reads what is playing (once, not polled) when linked; failures just mean "unknown". */
    private fun fetchNowPlaying(delayMs: Long = 0) {
        val cfg = configured ?: return
        val a = linkedAdb(cfg) ?: return
        scope?.launch {
            if (delayMs > 0) delay(delayMs)
            nowPlaying = try {
                withTimeoutOrNull(NOW_PLAYING_TIMEOUT_MS) { a.nowPlaying() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.log(TAG, "now playing: ${e.message}")
                null
            }
            publish()
        }
    }

    private suspend fun setPower(cfg: ConfiguredDevice, on: Boolean) {
        val c = try {
            ensureConnection()
        } catch (e: TvUnreachableException) {
            // A TV that doesn't answer is off (or asleep): "off" is already true.
            if (!on) return
            // Unreachable means off, so the IR toggle can only turn it on here.
            val ir = irPower() ?: throw FriendlyDeviceException("TV is off. Set up HomeMate in Settings to turn it on from Nook.")
            ir.sendTvPower().getOrElse { e ->
                throw FriendlyDeviceException("Couldn't send TV power through HomeMate: ${e.message}")
            }
            log.log(TAG, "TV unreachable: sent IR power")
            return
        }
        if (c.state.value.on == on) return
        // Sleep is exact (power is a toggle), so prefer it when the debugging port is linked.
        if (!on && viaAdb(cfg, "sleep") { it.sleep() }) return
        c.sendKey(TvKeyCodes.POWER)
    }

    private suspend fun setVolume(level: Int) {
        val c = ensureConnection()
        val state = withTimeoutOrNull(1_500) { c.state.first { it.volume != null } }
            ?: throw FriendlyDeviceException("The TV hasn't reported its volume yet.")
        val target = level.coerceIn(0, state.maxVolume?.takeIf { it > 0 } ?: 100)
        val delta = target - (state.volume ?: target)
        repeat(abs(delta).coerceAtMost(MAX_VOLUME_PRESSES)) {
            c.sendKey(if (delta > 0) TvKeyCodes.VOLUME_UP else TvKeyCodes.VOLUME_DOWN)
            delay(VOLUME_PRESS_GAP_MS)
        }
    }

    /** The open connection, opened (and the TV rediscovered if it moved) when needed. */
    private suspend fun ensureConnection(): RemoteConnection = connectLock.withLock {
        connection?.takeIf { it.isOpen }?.let { return it }
        val cfg = configured ?: throw FriendlyDeviceException("TV isn't set up yet. Pair it in Settings.")
        val pin = cfg.extra[EXTRA_PIN]
        val opened = try {
            connectTo(cfg.lastKnownIp, pin) ?: throw TvUnreachableException("No address")
        } catch (e: TvUnreachableException) {
            // Maybe the TV got a new address.
            val found = discovery.find(cfg.hardwareId)
            if (found == null || found.host == cfg.lastKnownIp) {
                markUnreachable()
                throw e
            }
            val c = try {
                connectTo(found.host, pin)!!
            } catch (e2: TvUnreachableException) {
                markUnreachable()
                throw e2
            }
            registry.upsert(cfg.copy(lastKnownIp = found.host))
            c
        }
        attach(opened)
        if (!reachable) {
            reachable = true
            publish()
        }
        opened
    }

    private suspend fun connectTo(host: String?, pin: String?): RemoteConnection? {
        if (host == null) return null
        return connector.connect(host, pin)
    }

    private fun attach(c: RemoteConnection) {
        stateJob?.cancel()
        connection = c
        stateJob = scope?.launch {
            c.state.collect {
                val changed = it.on == true && (live.on != true || it.appPackage != live.appPackage)
                live = it
                publish()
                if (changed) fetchNowPlaying()
            }
        }
    }

    private fun markUnreachable() {
        reachable = false
        live = TvLiveState(on = false)
        publish()
    }

    private fun touch() {
        idleJob?.cancel()
        idleJob = scope?.launch {
            delay(idleMs)
            closeConnection()
        }
    }

    private fun closeConnection() {
        idleJob?.cancel()
        idleJob = null
        stateJob?.cancel()
        stateJob = null
        connection?.let { runCatching { it.close() } }
        if (connection != null) live = live.copy(connected = false)
        connection = null
    }

    private fun publish() {
        val cfg = configured
        _devices.value = if (cfg == null) {
            emptyList()
        } else {
            listOf(
                Device.Tv(
                    id = cfg.id,
                    name = cfg.name,
                    roomId = cfg.roomId,
                    on = live.on == true,
                    currentApp = if (live.on == true) TvApps.appName(live.appPackage, cfg.extra[TvApps.EXTRA_PENUMBRA_PACKAGE]) else null,
                    currentAppPackage = if (live.on == true) live.appPackage else null,
                    nowPlayingTitle = if (live.on == true) nowPlaying?.title else null,
                    playing = if (live.on == true) nowPlaying?.playing else null,
                    volume = live.volume,
                    maxVolume = live.maxVolume,
                    muted = live.muted,
                    // A TV in standby drops off the network, so "unreachable" is its normal Off state:
                    // show it as Off, not "Couldn't reach". Turning it on then explains itself (IR in a later step).
                    reachable = true,
                ),
            )
        }
    }

    companion object {
        const val EXTRA_PIN = "pin"
        const val IDLE_MS = 60_000L
        private const val TAG = "tv"
        private const val NOW_PLAYING_TIMEOUT_MS = 8_000L
        private const val NOW_PLAYING_SETTLE_MS = 1_500L
        private const val MAX_VOLUME_PRESSES = 40
        private const val VOLUME_PRESS_GAP_MS = 60L
    }
}
