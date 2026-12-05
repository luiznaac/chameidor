package dev.agner.chameidor.usecase.task

import dev.agner.chameidor.usecase.commons.EventLevel
import dev.agner.chameidor.usecase.commons.RequestContext
import dev.agner.chameidor.usecase.commons.TelemetryAttributes
import dev.agner.chameidor.usecase.commons.event
import dev.agner.chameidor.usecase.commons.logger
import dev.agner.chameidor.usecase.commons.now
import dev.agner.chameidor.usecase.task.TaskStatus.QUEUED
import dev.agner.chameidor.usecase.task.TaskTelemetryAttributes.JOB_ID
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.sql.SQLException
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.ExperimentalTime
import kotlin.time.measureTimedValue

@OptIn(DelicateCoroutinesApi::class, ExperimentalTime::class)
@Service
class TaskService(
    private val clock: Clock,
    private val repository: ITaskRepository,
    private val taskExecutor: TaskExecutor,
    private val taskTelemetry: TaskTelemetry,
    @param:Value("\${enqueue.period}") private val enqueuePeriod: Long,
) : DisposableBean {

    private val logger = logger()
    private val schedulerJobId = RequestContext.newId()
    private val globalJob: Job

    init {
        globalJob = GlobalScope.launch { execute() }
    }

    // The loop must not outlive the context that owns it — a stale loop would keep polling and
    // executing tasks with beans (HTTP client, clock) that were already shut down with it.
    override fun destroy() {
        globalJob.cancel()
    }

    suspend fun execute() {
        logger.event(
            SCHEDULER_STARTED,
            ENQUEUE_PERIOD_SECONDS to enqueuePeriod,
            level = EventLevel.INFO,
        )
        delay(5.seconds)

        while (true) {
            val execDuration = enqueueOnce()
            delay(waitAfter(execDuration))
        }
    }

    suspend fun register(creation: TaskCreation, externalSystem: String): Task {
        val task = repository.createTask(creation, externalSystem)
        taskTelemetry.recordRegistration(task, externalSystem)
        return task
    }

    suspend fun isRunning() = globalJob.isActive

    // The between-cycle wait, computed from the cycle's own work; a cycle that overran the
    // period waits nothing and logs the slow scheduler cycle.
    internal fun waitAfter(execDuration: Duration): Duration {
        val wait = (enqueuePeriod.seconds - execDuration).coerceAtLeast(Duration.ZERO)
        if (wait == Duration.ZERO) {
            logger.event(
                ENQUEUE_SLOW,
                JOB_ID to schedulerJobId,
                ENQUEUE_PERIOD_SECONDS to enqueuePeriod,
                level = EventLevel.WARN,
            )
        }
        return wait
    }

    internal suspend fun enqueueOnce(): Duration {
        val timed = measureTimedValue {
            runCatching { enqueueTasks() }
        }
        taskTelemetry.recordEnqueueDuration(timed.duration.toDouble(DurationUnit.SECONDS))

        val failure = timed.value.exceptionOrNull()
        if (failure != null) {
            val errorClass = enqueueErrorClass(failure)
            taskTelemetry.recordEnqueueFailure(errorClass)
            logger.event(
                ENQUEUE_FAILED,
                JOB_ID to schedulerJobId,
                TelemetryAttributes.ERROR_TYPE to errorClass.value,
                level = EventLevel.ERROR,
                throwable = failure,
            )
        }
        return timed.duration
    }

    internal suspend fun enqueueTasks() {
        val now = LocalDateTime.now(clock)

        val due = repository.findExecutableTasks(now)
        taskTelemetry.recordEnqueueBatch(due.size.toLong())
        for (executable in due) {
            repository.updateStatus(executable.task.id, QUEUED)
            val jobId = RequestContext.newId()
            GlobalScope.launch {
                taskExecutor.execute(executable, jobId)
            }
        }
    }

    private fun enqueueErrorClass(error: Throwable): EnqueueErrorClass =
        if (hasSqlExceptionInCauseChain(error)) EnqueueErrorClass.DB else EnqueueErrorClass.OTHER

    private fun hasSqlExceptionInCauseChain(error: Throwable): Boolean {
        val seen = mutableSetOf<Throwable>()
        var current: Throwable? = error
        var found = false
        while (!found && current != null && seen.add(current)) {
            found = current is SQLException
            current = current.cause
        }
        return found
    }

    companion object {
        private const val SCHEDULER_STARTED = "tasks.scheduler.started"
        private const val ENQUEUE_FAILED = "tasks.enqueue.failed"
        private const val ENQUEUE_SLOW = "tasks.enqueue.slow"
        private const val ENQUEUE_PERIOD_SECONDS = "enqueue.period.seconds"
    }
}
