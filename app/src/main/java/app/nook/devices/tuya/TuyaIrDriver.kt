package app.nook.devices.tuya

import app.nook.devices.BEDROOM
import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.IR_OFF
import app.nook.devices.IR_ON
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.DeviceDriver
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.IrTvPower
import app.nook.devices.registry.ConfiguredDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * HomeMate IR blaster via the Tuya cloud: the fan (`fan`), the TV backlight (`tv-backlight`) and
 * the TV's IR power key ([IrTvPower]). IR is one-way, so tiles only ever show "Last sent".
 * Works away from home (it's cloud). TODO(later step): local Tuya control first, cloud as fallback.
 */
class TuyaIrDriver internal constructor(
    private val service: TuyaService,
    private val env: DriverEnv? = null,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : DeviceDriver, IrTvPower {
    constructor(env: DriverEnv) : this(TuyaService.create(env), env) {
        env.irTvPower = this
    }

    override val brand = Brand.TUYA_IR

    private val _devices = MutableStateFlow(initial())
    override val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val log get() = service.log
    private val registry get() = service.registry

    /** Serialises sends so a fan "off" (speed 1, pause, power) can't interleave with another tap. */
    private val sendLock = Mutex()
    private val state = Mutex()
    private var entries: Map<String, ConfiguredDevice> = emptyMap()
    private var job: Job? = null
    private var apiCreds: TuyaCredentials? = null
    private var api: TuyaIrApi? = null
    private val keyCache = HashMap<String, List<IrKey>>()

    override fun start(scope: CoroutineScope) {
        job?.cancel()
        job = scope.launch {
            registry.observe(Brand.TUYA_IR).collect { list ->
                state.withLock {
                    entries = list.associateBy { it.id }
                    keyCache.clear()
                    publish()
                }
                service.updateStatus()
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
    }

    override suspend fun refresh() = Unit

    // --- commands ---

    override suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit> {
        val code = when (command) {
            is DeviceCommand.IrSend -> command.code
            is DeviceCommand.SetPower -> if (command.on) IR_ON else IR_OFF
            else -> return Result.failure(FriendlyDeviceException("This device doesn't support that"))
        }
        return guard {
            when (deviceId) {
                TuyaMappings.FAN_ID -> sendLock.withLock { fan(code) }
                TuyaMappings.LIGHTS_ID -> sendLock.withLock { lights(code) }
                else -> throw IllegalArgumentException("Unknown device")
            }
        }
    }

    override suspend fun sendTvPower(): Result<Unit> = guard {
        val m = TuyaMappings.tv(state.withLock { entries[TuyaMappings.TV_ID] })
            ?: throw FriendlyDeviceException("TV power isn't set up yet. Open Settings, HomeMate, and pick the TV's power key.")
        sendLock.withLock { send(m.hubId, m.remoteId, m.power) }
    }

    private suspend fun fan(code: String) {
        val m = TuyaMappings.fan(state.withLock { entries[TuyaMappings.FAN_ID] }) ?: throw notSetUp("fan")
        val count = m.speeds.size
        when {
            code == IR_OFF -> {
                // Speed 1 always lands the fan on; power then toggles it off from any state.
                m.speeds.firstOrNull()?.let {
                    send(m.hubId, m.remoteId, it)
                    pause(OFF_GAP_MS)
                }
                send(m.hubId, m.remoteId, m.power)
                remember(TuyaMappings.FAN_ID, mapOf(TuyaMappings.LAST_SENT to IR_OFF))
            }
            code == IR_ON -> {
                if (count == 0) throw FriendlyDeviceException("The fan has no speed keys mapped. Open Settings, HomeMate.")
                val last = state.withLock { entries[TuyaMappings.FAN_ID]?.extra?.get(TuyaMappings.LAST_SPEED) }?.toIntOrNull()
                val n = (last ?: DEFAULT_SPEED).coerceIn(1, count)
                sendSpeed(m, n)
            }
            else -> {
                val n = code.removePrefix("Speed ").trim().toIntOrNull()
                if (!code.startsWith("Speed ") || n == null || n !in 1..maxOf(count, 1) || count == 0) {
                    throw FriendlyDeviceException("The fan doesn't have \"$code\"")
                }
                sendSpeed(m, n)
            }
        }
    }

    private suspend fun sendSpeed(m: FanMapping, n: Int) {
        send(m.hubId, m.remoteId, m.speeds[n - 1])
        remember(TuyaMappings.FAN_ID, mapOf(TuyaMappings.LAST_SPEED to n.toString(), TuyaMappings.LAST_SENT to "Speed $n"))
    }

    private suspend fun lights(code: String) {
        val m = TuyaMappings.lights(state.withLock { entries[TuyaMappings.LIGHTS_ID] }) ?: throw notSetUp("TV backlight")
        when (code) {
            IR_ON -> send(m.hubId, m.remoteId, m.on)
            IR_OFF -> send(m.hubId, m.remoteId, m.off)
            else -> throw FriendlyDeviceException("The backlight doesn't have \"$code\"")
        }
        remember(TuyaMappings.LIGHTS_ID, mapOf(TuyaMappings.LAST_SENT to code))
    }

    private fun notSetUp(what: String) =
        FriendlyDeviceException("The $what isn't set up yet. Open Settings, HomeMate.")

    /** Finds the key by its saved token among the remote's current keys and sends it. */
    private suspend fun send(hubId: String, remoteId: String, token: String) {
        val api = currentApi() ?: throw FriendlyDeviceException("HomeMate isn't connected. Open Settings, HomeMate.")
        val cacheKey = "$hubId/$remoteId"
        var keys = state.withLock { keyCache[cacheKey] }
        if (keys == null) {
            keys = api.keys(hubId, remoteId)
            state.withLock { keyCache[cacheKey] = keys }
        }
        val key = keys.firstOrNull { it.matches(token) }
            ?: throw FriendlyDeviceException("A button is missing from the remote \"$token\". Map the buttons again in Settings, HomeMate.")
        api.sendKey(hubId, remoteId, key)
        log.log(TuyaService.TAG, "Sent a key via blaster ${hubId.tail4()} remote ${remoteId.tail4()}")
    }

    private suspend fun currentApi(): TuyaIrApi? {
        val c = service.credentials() ?: return null
        state.withLock {
            if (apiCreds != c || api == null) {
                apiCreds = c
                api = service.apiFor(c)
            }
            return api
        }
    }

    private suspend fun remember(id: String, changes: Map<String, String>) {
        val updated = state.withLock {
            val cur = entries[id] ?: return
            if (changes.all { cur.extra[it.key] == it.value }) return
            val next = cur.copy(extra = cur.extra + changes)
            entries = entries + (id to next)
            publish()
            next
        }
        registry.upsert(updated)
    }

    private suspend fun guard(block: suspend () -> Unit): Result<Unit> = try {
        block()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: FriendlyDeviceException) {
        Result.failure(e)
    } catch (e: TuyaApiException) {
        log.log(TuyaService.TAG, "Tuya refused a command (code ${e.code})")
        Result.failure(FriendlyDeviceException(e.message ?: "Tuya refused the command"))
    } catch (e: IOException) {
        log.log(TuyaService.TAG, "Couldn't reach Tuya: ${e.javaClass.simpleName}")
        Result.failure(FriendlyDeviceException("Couldn't reach the Tuya cloud. Check your internet connection."))
    } catch (e: Exception) {
        log.log(TuyaService.TAG, "Command failed: ${e.javaClass.simpleName}")
        Result.failure(e)
    }

    // --- devices ---

    private fun initial(): List<Device> = build(emptyMap())

    private fun publish() {
        _devices.value = build(entries)
    }

    private fun build(entries: Map<String, ConfiguredDevice>): List<Device> {
        val fanEntry = entries[TuyaMappings.FAN_ID]
        val fan = TuyaMappings.fan(fanEntry)
        val lightsEntry = entries[TuyaMappings.LIGHTS_ID]
        val lights = TuyaMappings.lights(lightsEntry)
        return listOf(
            Device.IrFan(
                TuyaMappings.FAN_ID, fanEntry?.name ?: "Fan", fanEntry?.roomId ?: BEDROOM,
                lastSent = fanEntry?.extra?.get(TuyaMappings.LAST_SENT),
                statusNote = if (fan == null) SETUP_NOTE else null,
                speedCount = fan?.speeds?.size ?: 0,
            ),
            Device.IrLights(
                TuyaMappings.LIGHTS_ID, lightsEntry?.name ?: "TV backlight", lightsEntry?.roomId ?: BEDROOM,
                lastSent = lightsEntry?.extra?.get(TuyaMappings.LAST_SENT),
                statusNote = if (lights == null) SETUP_NOTE else null,
            ),
        )
    }

    companion object {
        const val SETUP_NOTE = "Set up in Settings"
        const val OFF_GAP_MS = 600L
        const val DEFAULT_SPEED = 3
    }
}
