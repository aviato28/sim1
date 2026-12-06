package app.nook.devices.driver

/**
 * Sends the TV's IR power key (a toggle). Implemented by the Tuya driver; the TV driver reads it
 * from [DriverEnv.irTvPower] and should only call it when the TV reports off or unreachable.
 */
interface IrTvPower {
    suspend fun sendTvPower(): Result<Unit>
}
