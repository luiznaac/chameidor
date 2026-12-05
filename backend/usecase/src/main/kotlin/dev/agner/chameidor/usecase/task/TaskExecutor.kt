package dev.agner.chameidor.usecase.task

import dev.agner.chameidor.usecase.commons.EventLevel
import dev.agner.chameidor.usecase.commons.TelemetryAttributes
import dev.agner.chameidor.usecase.commons.event
import dev.agner.chameidor.usecase.commons.logger
import dev.agner.chameidor.usecase.commons.now
import dev.agner.chameidor.usecase.task.Task.PeriodicTask
import dev.agner.chameidor.usecase.task.TaskStatus.EXECUTING
import dev.agner.chameidor.usecase.task.TaskTelemetryAttributes.JOB_ID
import dev.agner.chameidor.usecase.task.TaskTelemetryAttributes.TASK_ID
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toKotlinLocalDateTime
import org.springframework.scheduling.support.CronExpression
import org.springframework.stereotype.Service
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.TimeSource
import kotlin.time.measureTimedValue

@Service
class TaskExecutor(
    private val clock: Clock,
    private val callClient: CallClient,
    private val taskRepository: ITaskRepository,
    private val taskExecutionRepository: ITaskExecutionRepository,
    private val taskTelemetry: TaskTelemetry,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    private val log = logger()

    suspend fun execute(executable: ExecutableTask, jobId: String) {
        val task = executable.task
        val now = LocalDateTime.now(clock)
        taskTelemetry.recordScheduleSkew(task.type, skewSeconds(executable.scheduledAt, now))
        taskRepository.updateStatus(task.id, EXECUTING)

        val result = runTask(task, jobId)
        taskTelemetry.recordExecutionDuration(
            task.type,
            task.createdBy,
            result.outcome,
            result.duration.toDouble(DurationUnit.SECONDS),
        )
        taskExecutionRepository.save(task.id, now, result)

        taskRepository.updateExecutedAt(task.id, now)

        if (task is PeriodicTask) {
            val nextExecutionAt = now.nextBy(task.cron)
            taskRepository.updateNextExecution(task.id, nextExecutionAt)
        }
    }

    private fun skewSeconds(scheduledAt: LocalDateTime, startedAt: LocalDateTime): Double {
        val millis = java.time.Duration.between(
            scheduledAt.toJavaLocalDateTime(),
            startedAt.toJavaLocalDateTime(),
        ).toMillis()
        return (millis / 1000.0).coerceAtLeast(0.0)
    }

    private suspend fun runTask(task: Task, jobId: String): TaskExecutionResult {
        val exec = timeSource.measureTimedValue {
            runCatching {
                callClient.makeCall(task)
            }
        }

        val failure = exec.value.exceptionOrNull()
        return if (failure == null) {
            TaskExecutionResult.Success(exec.duration, exec.value.getOrNull())
        } else {
            val callback = failure as? CallbackException
            val errorClass = callback?.errorClass ?: ExecutionErrorClass.OTHER
            taskTelemetry.recordExecutionFailure(task.type, task.createdBy, errorClass)
            log.event(
                EXECUTION_FAILED,
                JOB_ID to jobId,
                TASK_ID to task.id,
                TelemetryAttributes.TASK_TYPE to task.type.value,
                TelemetryAttributes.EXTERNAL_SYSTEM to task.createdBy,
                TelemetryAttributes.ERROR_TYPE to errorClass.value,
                TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE to httpStatusFor(errorClass, callback),
                level = EventLevel.ERROR,
                throwable = failure,
            )
            TaskExecutionResult.Failure(exec.duration, failure.message ?: "Unknown error")
        }
    }

    // The HTTP status is a log attribute only for an HTTP failure; the metric never carries it.
    private fun httpStatusFor(errorClass: ExecutionErrorClass, callback: CallbackException?): Int? =
        if (errorClass.isHttpResponse) callback?.httpStatus else null

    companion object {
        private const val EXECUTION_FAILED = "tasks.execution.failed"
    }
}

private fun LocalDateTime.nextBy(cron: CronExpression) = cron.next(toJavaLocalDateTime())!!.toKotlinLocalDateTime()

sealed class TaskExecutionResult(
    val duration: Duration,
    val outcome: TaskOutcome,
) {
    class Success(duration: Duration, val response: Any?) : TaskExecutionResult(duration, TaskOutcome.SUCCESS)
    class Failure(duration: Duration, val message: String) : TaskExecutionResult(duration, TaskOutcome.FAILURE)
}
