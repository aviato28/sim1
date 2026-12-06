package app.nook.devices.driver

/**
 * The one place drivers are registered. Each brand adds exactly ONE line at its marker, e.g.
 * `WizDriver(env),` (keep the blank lines between markers so parallel branches merge cleanly).
 */
fun registeredDrivers(env: DriverEnv): List<DeviceDriver> = listOf(
    // TUYA_IR_DRIVER_HERE
    app.nook.devices.tuya.TuyaIrDriver(env),

    // WIZ_DRIVER_HERE
    app.nook.devices.wiz.WizDriver(env),

    // TAPO_DRIVER_HERE
    app.nook.devices.tapo.TapoDriver(env),

    // TV_DRIVER_HERE
    app.nook.devices.tv.TvDriver(env),
)
