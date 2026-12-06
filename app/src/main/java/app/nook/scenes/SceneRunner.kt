package app.nook.scenes

import app.nook.devices.DeviceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** A device that didn't answer in time. */
class SceneTimeoutException(val deviceName: String) : Exception("Couldn't reach $deviceName")

/**
 * Runs a [ScenePlan]: every device's step in parallel (the IR driver serialises its own sends),
 * each with its own result and timeout. One failing device never stops the others.
 */
class SceneRunner(
    private val repository: DeviceRepository,
    private val stepTimeoutMillis: Long = 10_000,
) {
    suspend fun run(
        plan: ScenePlan,
        onStepStart: (SceneStep) -> Unit = {},
        onStepDone: (StepResult) -> Unit = {},
    ): SceneResult = coroutineScope {
        val results = plan.steps.map { step ->
            async {
                onStepStart(step)
                StepResult(step, runStep(step)).also(onStepDone)
            }
        }.awaitAll()
        SceneResult(plan.kind, results)
    }

    private suspend fun runStep(step: SceneStep): Throwable? {
        var failure: Throwable? = null
        val finished = withTimeoutOrNull(stepTimeoutMillis) {
            for (command in step.commands) {
                val result = try {
                    repository.execute(step.deviceId, command)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                if (result.isFailure) {
                    failure = result.exceptionOrNull() ?: IllegalStateException("failed")
                    break
                }
            }
            true
        }
        return if (finished == null) SceneTimeoutException(step.deviceName) else failure
    }
}
