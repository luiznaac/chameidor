package dev.agner.chameidor.usecase.task

import dev.agner.chameidor.usecase.commons.EventLevel
import dev.agner.chameidor.usecase.commons.MetricCatalog
import dev.agner.chameidor.usecase.commons.TelemetryAttributes
import dev.agner.chameidor.usecase.commons.event
import dev.agner.chameidor.usecase.task.Task.PeriodicTask
import dev.agner.chameidor.usecase.task.TaskTelemetryAttributes.CRON
import dev.agner.chameidor.usecase.task.TaskTelemetryAttributes.TASK_ID
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.metrics.DoubleHistogram
import io.opentelemetry.api.metrics.LongCounter
import io.opentelemetry.api.metrics.Meter
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * The task-domain instruments, created once from the shared [Meter]. Registration feeds
 * [recordRegistration]; the scheduler cycle feeds the `enqueue.*` instruments; the executor
 * feeds the execution-duration and schedule-skew instruments, while execution-failures awaits
 * the failure-classification follow-up. `docs/observability.md` §5 (Task pipeline) and
 * [MetricCatalog] own the names, units, buckets and bounded attribute values; the SDK views
 * enforce the allowlist.
 */
class TaskTelemetry(
    meter: Meter,
    private val log: Logger = LoggerFactory.getLogger(TaskTelemetry::class.java),
) {

    private val registered: LongCounter = meter.counterBuilder(MetricCatalog.TASKS_REGISTERED)
        .setDescription("Number of tasks registered successfully")
        .setUnit(MetricCatalog.EVENTS)
        .build()

    private val executionDuration: DoubleHistogram = meter.histogramBuilder(MetricCatalog.TASKS_EXECUTION_DURATION)
        .setDescription("Outbound callback duration of one task execution")
        .setUnit(MetricCatalog.SECONDS)
        .build()

    private val executionFailures: LongCounter = meter.counterBuilder(MetricCatalog.TASKS_EXECUTION_FAILURES)
        .setDescription("Number of failed task executions by bounded error class")
        .setUnit(MetricCatalog.EVENTS)
        .build()

    private val enqueueDuration: DoubleHistogram = meter.histogramBuilder(MetricCatalog.TASKS_ENQUEUE_DURATION)
        .setDescription("Wall time of one scheduler enqueue cycle")
        .setUnit(MetricCatalog.SECONDS)
        .build()

    private val enqueueBatch: DoubleHistogram = meter.histogramBuilder(MetricCatalog.TASKS_ENQUEUE_BATCH)
        .setDescription("Number of due tasks returned by one scheduler enqueue cycle")
        .setUnit(MetricCatalog.TASKS)
        .build()

    private val enqueueFailures: LongCounter = meter.counterBuilder(MetricCatalog.TASKS_ENQUEUE_FAILURES)
        .setDescription("Number of failed scheduler enqueue cycles by bounded error class")
        .setUnit(MetricCatalog.EVENTS)
        .build()

    private val scheduleSkew: DoubleHistogram = meter.histogramBuilder(MetricCatalog.TASKS_SCHEDULE_SKEW)
        .setDescription("Execution start minus the scheduled due time")
        .setUnit(MetricCatalog.SECONDS)
        .build()

    fun recordRegistration(task: Task, externalSystem: String) {
        val registration = attributes(
            TelemetryAttributes.TASK_TYPE to task.type.value,
            TelemetryAttributes.EXTERNAL_SYSTEM to externalSystem,
        )
        registered.add(1, registration)
        log.event(
            MetricCatalog.TASKS_REGISTERED,
            TASK_ID to task.id,
            TelemetryAttributes.TASK_TYPE to task.type.value,
            TelemetryAttributes.EXTERNAL_SYSTEM to externalSystem,
            CRON to task.cronString(),
            level = EventLevel.INFO,
        )
    }

    internal fun recordExecutionDuration(
        taskType: TaskType,
        externalSystem: String,
        outcome: TaskOutcome,
        seconds: Double,
    ) {
        val execution = attributes(
            TelemetryAttributes.TASK_TYPE to taskType.value,
            TelemetryAttributes.EXTERNAL_SYSTEM to externalSystem,
            TelemetryAttributes.TASK_OUTCOME to outcome.value,
        )
        executionDuration.record(seconds, execution)
    }

    internal fun recordExecutionFailure(taskType: TaskType, externalSystem: String, errorClass: ExecutionErrorClass) {
        val failure = attributes(
            TelemetryAttributes.TASK_TYPE to taskType.value,
            TelemetryAttributes.EXTERNAL_SYSTEM to externalSystem,
            TelemetryAttributes.ERROR_TYPE to errorClass.value,
        )
        executionFailures.add(1, failure)
    }

    internal fun recordEnqueueDuration(seconds: Double) {
        enqueueDuration.record(seconds)
    }

    internal fun recordEnqueueBatch(count: Long) {
        enqueueBatch.record(count.toDouble())
    }

    internal fun recordEnqueueFailure(errorClass: EnqueueErrorClass) {
        enqueueFailures.add(1, attributes(TelemetryAttributes.ERROR_TYPE to errorClass.value))
    }

    internal fun recordScheduleSkew(taskType: TaskType, seconds: Double) {
        scheduleSkew.record(seconds, attributes(TelemetryAttributes.TASK_TYPE to taskType.value))
    }

    private fun attributes(vararg pairs: Pair<String, String>): Attributes {
        val builder = Attributes.builder()
        for ((key, value) in pairs) {
            builder.put(key, value)
        }
        return builder.build()
    }

    private fun Task.cronString(): String? = (this as? PeriodicTask)?.cron?.toString()
}
