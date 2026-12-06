package app.nook.devices.wiz

import app.nook.devices.driver.Brand
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** What the "Find bulb" screen does: discover, add to the registry, remove. */
class WizSetup(
    private val client: WizClient,
    private val registry: DeviceRegistry,
    private val setupStatus: SetupStatus,
    private val log: DebugLog,
) {
    /** Bulbs already added. */
    val added: Flow<List<ConfiguredDevice>> = registry.observe(Brand.WIZ)

    /** Failure carries a user-readable FriendlyDeviceException message (e.g. no Wi-Fi). */
    suspend fun find(): Result<List<FoundBulb>> = runCatching { client.discover() }
        .onSuccess { log.log("wiz", "discovery found ${it.size} bulb(s)") }

    suspend fun add(bulb: FoundBulb, name: String) {
        registry.upsert(
            ConfiguredDevice(
                id = WizProtocol.deviceId(bulb.mac),
                brand = Brand.WIZ,
                name = name.trim().ifEmpty { DEFAULT_NAME },
                hardwareId = bulb.mac,
                lastKnownIp = bulb.ip,
            ),
        )
        log.log("wiz", "added bulb ${WizProtocol.maskMac(bulb.mac)}")
        refreshStatus()
    }

    suspend fun remove(id: String) {
        registry.remove(id)
        log.log("wiz", "removed a bulb")
        refreshStatus()
    }

    private suspend fun refreshStatus() =
        WizSetupStatus.update(setupStatus, registry.observe(Brand.WIZ).first().size)

    companion object {
        const val DEFAULT_NAME = "Bedside bulb"
    }
}
