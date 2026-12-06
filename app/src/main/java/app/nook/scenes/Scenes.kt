package app.nook.scenes

import app.nook.devices.BulbLight
import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.IR_OFF
import app.nook.devices.IR_ON
import app.nook.devices.driver.DeviceCommand

enum class SceneKind(val title: String, val doneText: String) {
    MOVIE("Movie", "Movie on"),
    ALL_OFF("All off", "All off"),
}

/**
 * One device's part of a scene: [commands] run in order (stopping at the first failure) and
 * [restore] puts the device back exactly as it was, but only if the step really ran.
 * [expected] is what the tile should look like meanwhile (optimistic UI).
 */
data class SceneStep(
    val deviceId: DeviceId,
    val deviceName: String,
    val commands: List<DeviceCommand>,
    val restore: List<DeviceCommand> = emptyList(),
    val expected: Device? = null,
)

data class ScenePlan(val kind: SceneKind, val steps: List<SceneStep>) {
    val isEmpty: Boolean get() = steps.isEmpty()
}

data class StepResult(val step: SceneStep, val error: Throwable?) {
    val ok: Boolean get() = error == null
}

data class SceneResult(val kind: SceneKind, val results: List<StepResult>) {
    val failedNames: List<String> get() = results.filter { !it.ok }.map { it.step.deviceName }
    val anyOk: Boolean get() = results.any { it.ok }

    /** What to run to undo this scene: the restore commands of the steps that succeeded and changed something. */
    fun undoPlan(): ScenePlan = ScenePlan(
        kind,
        results.filter { it.ok && it.step.restore.isNotEmpty() }.map {
            SceneStep(it.step.deviceId, it.step.deviceName, it.step.restore)
        },
    )

    fun message(): String = Scenes.message(kind, failedNames)
}

/** Pure scene planning: no I/O, so every starting state can be unit-tested. */
object Scenes {

    fun plan(kind: SceneKind, devices: List<Device>): ScenePlan = when (kind) {
        SceneKind.MOVIE -> movie(devices)
        SceneKind.ALL_OFF -> allOff(devices)
    }

    /** Bulb off, TV backlight On (IR, exact), TV on (only if it isn't already). */
    fun movie(devices: List<Device>): ScenePlan {
        val steps = listOfNotNull(
            devices.setUp<Device.Bulb>()?.let(::bulbOff),
            devices.setUp<Device.IrLights>()?.let { backlight(it, IR_ON) },
            devices.setUp<Device.Tv>()?.takeIf { !it.on }?.let { tv ->
                SceneStep(
                    tv.id, tv.name, listOf(DeviceCommand.SetPower(true)),
                    // Undo only turns off what Movie turned on.
                    restore = listOf(DeviceCommand.SetPower(false)),
                    expected = tv.copy(on = true),
                )
            },
        )
        return ScenePlan(SceneKind.MOVIE, steps)
    }

    /**
     * Bulb, geyser, TV (only if it reports on: never a toggle to an off TV), TV backlight (exact Off)
     * and fan (only if its last-sent state isn't already Off).
     */
    fun allOff(devices: List<Device>): ScenePlan {
        val steps = listOfNotNull(
            devices.setUp<Device.Bulb>()?.let(::bulbOff),
            devices.setUp<Device.Plug>()?.takeIf { it.on }?.let { plug ->
                SceneStep(
                    plug.id, plug.name, listOf(DeviceCommand.SetPower(false)),
                    // Turning it back on lets the driver re-apply its countdown and safety cap.
                    restore = listOf(DeviceCommand.SetPower(true)),
                    expected = plug.copy(on = false),
                )
            },
            devices.setUp<Device.Tv>()?.takeIf { it.on }?.let { tv ->
                SceneStep(
                    tv.id, tv.name, listOf(DeviceCommand.SetPower(false)),
                    // Allowed: the TV is off by our own hand, so a power-on can't be a wrong toggle.
                    restore = listOf(DeviceCommand.SetPower(true)),
                    expected = tv.copy(on = false),
                )
            },
            devices.setUp<Device.IrLights>()?.let { backlight(it, IR_OFF) },
            devices.setUp<Device.IrFan>()?.takeIf { it.lastSent != IR_OFF }?.let { fan ->
                SceneStep(
                    fan.id, fan.name, listOf(DeviceCommand.IrSend(IR_OFF)),
                    restore = fan.lastSent?.let { listOf(DeviceCommand.IrSend(it)) }.orEmpty(),
                    expected = fan.copy(lastSent = IR_OFF),
                )
            },
        )
        return ScenePlan(SceneKind.ALL_OFF, steps)
    }

    /** Movie is "active" when everything it sets up is already the way Movie leaves it (and at least two of its devices exist). */
    fun isMovieActive(devices: List<Device>): Boolean {
        val bulb = devices.setUp<Device.Bulb>()
        val lights = devices.setUp<Device.IrLights>()
        val tv = devices.setUp<Device.Tv>()
        val present = listOfNotNull(bulb, lights, tv).size
        return present >= 2 &&
            (bulb == null || !bulb.on) &&
            (lights == null || lights.lastSent == IR_ON) &&
            (tv == null || tv.on)
    }

    fun message(kind: SceneKind, failed: List<String>): String =
        if (failed.isEmpty()) kind.doneText else "${kind.doneText} · couldn't reach ${failed.joinToString(", ")}"

    // --- steps ---

    private fun bulbOff(bulb: Device.Bulb): SceneStep? {
        if (!bulb.on) return null
        return SceneStep(
            bulb.id, bulb.name, listOf(DeviceCommand.SetPower(false)),
            restore = bulbRestore(bulb),
            expected = bulb.copy(on = false),
        )
    }

    /** Back on with the exact brightness and colour / white / scene it had. */
    internal fun bulbRestore(bulb: Device.Bulb): List<DeviceCommand> = buildList {
        add(DeviceCommand.SetPower(true))
        val scene = bulb.sceneId
        if (scene != null) {
            add(DeviceCommand.SetScene(scene))
        } else {
            when (val light = bulb.light) {
                is BulbLight.Temperature -> add(DeviceCommand.SetColorTemp(light.kelvin))
                is BulbLight.Rgb -> add(DeviceCommand.SetColor((light.rgb shr 16) and 0xFF, (light.rgb shr 8) and 0xFF, light.rgb and 0xFF))
            }
        }
        add(DeviceCommand.SetBrightness(bulb.brightness))
    }

    /** IR commands are exact, so the backlight is always sent; it is only restored if its assumed state differed. */
    private fun backlight(lights: Device.IrLights, target: String): SceneStep {
        val before = lights.lastSent
        return SceneStep(
            lights.id, lights.name, listOf(DeviceCommand.IrSend(target)),
            restore = if (before != null && before != target) listOf(DeviceCommand.IrSend(before)) else emptyList(),
            expected = lights.copy(lastSent = target),
        )
    }

    // --- device lookup: skip anything not in the list or still showing a "Set up..." note ---

    private inline fun <reified T : Device> List<Device>.setUp(): T? =
        filterIsInstance<T>().firstOrNull { !it.notSetUp() }

    private fun Device.notSetUp(): Boolean = when (this) {
        is Device.IrFan -> statusNote?.startsWith("Set up") == true
        is Device.IrLights -> statusNote?.startsWith("Set up") == true
        else -> false
    }
}
