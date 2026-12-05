package dev.agner.chameidor.usecase.task

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import dev.agner.chameidor.usecase.commons.MetricCatalog
import dev.agner.chameidor.usecase.commons.RequestContext
import dev.agner.chameidor.usecase.commons.TelemetryAttributes
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.just
import io.mockk.mockk
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.metrics.data.MetricData
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import org.slf4j.LoggerFactory
import org.springframework.scheduling.support.CronExpression
import java.sql.SQLException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class TaskServiceTest : StringSpec({

    lateinit var serviceLogger: Logger
    lateinit var telemetryLogger: Logger
    lateinit var events: ListAppender<ILoggingEvent>

    beforeTest {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        serviceLogger = context.getLogger(TaskService::class.java)
        telemetryLogger = context.getLogger(TaskTelemetry::class.java)
        events = ListAppender()
        events.context = context
        events.start()
        serviceLogger.addAppender(events)
        telemetryLogger.addAppender(events)
    }

    afterTest {
        serviceLogger.detachAppender(events)
        telemetryLogger.detachAppender(events)
    }

    "a scheduler start emits one INFO carrying the effective enqueue period" {
        val repository = mockk<ITaskRepository>(relaxed = true)
        val (_, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking {
                withTimeout(5.seconds) {
                    while (events.list.named(SCHEDULER_STARTED).isEmpty()) {
                        delay(10.milliseconds)
                    }
                }
            }

            val started = events.list.named(SCHEDULER_STARTED)
            started shouldHaveSize 1
            started.single().level shouldBe Level.INFO
            started.single().mdcPropertyMap[ENQUEUE_PERIOD_SECONDS] shouldBe "10"
        } finally {
            service.destroy()
        }
    }

    "mints a fresh job id at the enqueue point and hands it to the executor" {
        val repository = mockk<ITaskRepository>()
        val executor = mockk<TaskExecutor>()
        val tasks = mutableListOf<ExecutableTask>()
        val jobIds = mutableListOf<String>()
        coEvery { repository.findExecutableTasks(any()) } returns listOf(executableTask())
        coEvery { repository.updateStatus(any(), any()) } just Runs
        coEvery { executor.execute(capture(tasks), capture(jobIds)) } just Runs

        val service = TaskService(clock(), repository, executor, telemetry().second, 10)
        try {
            runBlocking {
                service.enqueueTasks()
                withTimeout(5.seconds) {
                    while (jobIds.isEmpty()) {
                        delay(10.milliseconds)
                    }
                }
            }

            tasks.shouldHaveSize(1).first().task.id shouldBe 7
            jobIds.single() shouldMatch RequestContext.GENERATED_REQUEST_ID
        } finally {
            service.destroy()
        }
    }

    "a successful enqueue cycle records its duration and its batch size once" {
        val repository = mockk<ITaskRepository>()
        val executor = mockk<TaskExecutor>(relaxed = true)
        coEvery { repository.findExecutableTasks(any()) } returns listOf(executableTask(id = 7), executableTask(id = 8))
        coEvery { repository.updateStatus(any(), any()) } just Runs
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, executor, telemetry, 10)
        try {
            runBlocking { service.enqueueOnce() }

            metric(reader, MetricCatalog.TASKS_ENQUEUE_DURATION).histogramData.points.single().count shouldBe 1
            val batch = metric(reader, MetricCatalog.TASKS_ENQUEUE_BATCH).histogramData.points.single()
            batch.count shouldBe 1
            batch.sum shouldBe 2.0
        } finally {
            service.destroy()
        }
    }

    "an idle enqueue cycle records a zero batch" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.findExecutableTasks(any()) } returns emptyList()
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.enqueueOnce() }

            val batch = metric(reader, MetricCatalog.TASKS_ENQUEUE_BATCH).histogramData.points.single()
            batch.count shouldBe 1
            batch.sum shouldBe 0.0
        } finally {
            service.destroy()
        }
    }

    "a cycle failing after the query still records the batch it read" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.findExecutableTasks(any()) } returns listOf(executableTask(id = 7), executableTask(id = 8))
        coEvery { repository.updateStatus(any(), any()) } throws IllegalStateException("db down")
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.enqueueOnce() }

            val batch = metric(reader, MetricCatalog.TASKS_ENQUEUE_BATCH).histogramData.points.single()
            batch.count shouldBe 1
            batch.sum shouldBe 2.0
            metric(reader, MetricCatalog.TASKS_ENQUEUE_FAILURES).longSumData.points.single().value shouldBe 1L
        } finally {
            service.destroy()
        }
    }

    "a failed enqueue cycle records its duration and one other-class failure" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.findExecutableTasks(any()) } throws IllegalStateException("db down")
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.enqueueOnce() }

            metric(reader, MetricCatalog.TASKS_ENQUEUE_DURATION).histogramData.points.single().count shouldBe 1
            val point = metric(reader, MetricCatalog.TASKS_ENQUEUE_FAILURES).longSumData.points.single()
            point.value shouldBe 1L
            point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe "other"

            val event = events.list.named(ENQUEUE_FAILED).single()
            event.level shouldBe Level.ERROR
            event.throwableProxy.shouldNotBeNull().className shouldBe "java.lang.IllegalStateException"
            event.mdcPropertyMap[TaskTelemetryAttributes.JOB_ID] shouldMatch RequestContext.GENERATED_REQUEST_ID
            event.mdcPropertyMap[TelemetryAttributes.ERROR_TYPE] shouldBe "other"
        } finally {
            service.destroy()
        }
    }

    "an enqueue cycle failing on a sql exception is classified db" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.findExecutableTasks(any()) } throws RuntimeException("boom", SQLException("db down"))
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.enqueueOnce() }

            metric(reader, MetricCatalog.TASKS_ENQUEUE_DURATION).histogramData.points.single().count shouldBe 1
            val point = metric(reader, MetricCatalog.TASKS_ENQUEUE_FAILURES).longSumData.points.single()
            point.value shouldBe 1L
            point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe "db"

            events.list.named(ENQUEUE_FAILED).single()
                .mdcPropertyMap[TelemetryAttributes.ERROR_TYPE] shouldBe "db"
        } finally {
            service.destroy()
        }
    }

    "each failed cycle increments the failure counter once" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.findExecutableTasks(any()) } throws IllegalStateException("db down")
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking {
                service.enqueueOnce()
                service.enqueueOnce()
            }

            metric(reader, MetricCatalog.TASKS_ENQUEUE_FAILURES).longSumData.points.single().value shouldBe 2L
            metric(reader, MetricCatalog.TASKS_ENQUEUE_DURATION).histogramData.points.single().count shouldBe 2
        } finally {
            service.destroy()
        }
    }

    "an overrunning cycle logs a WARN carrying the job id and period but no duration" {
        val service = TaskService(
            clock(),
            mockk(relaxed = true),
            mockk(relaxed = true),
            telemetry().second,
            10,
        )
        try {
            val wait = service.waitAfter(11.seconds)

            wait shouldBe Duration.ZERO
            val event = events.list.named(ENQUEUE_SLOW).single()
            event.level shouldBe Level.WARN
            event.mdcPropertyMap[TaskTelemetryAttributes.JOB_ID] shouldMatch RequestContext.GENERATED_REQUEST_ID
            event.mdcPropertyMap[ENQUEUE_PERIOD_SECONDS] shouldBe "10"
            event.mdcPropertyMap.containsKey("enqueue.duration.ms") shouldBe false
        } finally {
            service.destroy()
        }
    }

    "a within-period cycle waits the remainder without a WARN" {
        val service = TaskService(
            clock(),
            mockk(relaxed = true),
            mockk(relaxed = true),
            telemetry().second,
            10,
        )
        try {
            service.waitAfter(3.seconds) shouldBe 7.seconds

            events.list.named(ENQUEUE_SLOW).shouldBeEmpty()
        } finally {
            service.destroy()
        }
    }

    "enqueues nothing when no task is due" {
        val repository = mockk<ITaskRepository>()
        val executor = mockk<TaskExecutor>()
        val jobIds = mutableListOf<String>()
        coEvery { repository.findExecutableTasks(any()) } returns emptyList()
        coEvery { executor.execute(any(), capture(jobIds)) } just Runs

        val service = TaskService(clock(), repository, executor, telemetry().second, 10)
        try {
            runBlocking {
                service.enqueueTasks()
                delay(200)
            }

            jobIds.shouldBeEmpty()
        } finally {
            service.destroy()
        }
    }

    "a periodic registration increments the counter with task type and external system" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.createTask(any(), any()) } returns periodicTask()
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.register(periodicCreation(), "valoab") }

            val counter = metric(reader, MetricCatalog.TASKS_REGISTERED)
            counter.unit shouldBe MetricCatalog.EVENTS
            val point = counter.longSumData.points.single()
            point.value shouldBe 1L
            point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_TYPE)) shouldBe "periodic"
            point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.EXTERNAL_SYSTEM)) shouldBe "valoab"
        } finally {
            service.destroy()
        }
    }

    "a periodic registration logs one INFO audit line carrying the cron" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.createTask(any(), any()) } returns periodicTask()
        val (_, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.register(periodicCreation(), "valoab") }

            val event = events.list.named(TASK_REGISTERED).single()
            event.level shouldBe Level.INFO
            event.mdcPropertyMap[TaskTelemetryAttributes.TASK_ID] shouldBe "7"
            event.mdcPropertyMap[TelemetryAttributes.TASK_TYPE] shouldBe "periodic"
            event.mdcPropertyMap[TelemetryAttributes.EXTERNAL_SYSTEM] shouldBe "valoab"
            event.mdcPropertyMap["cron"] shouldBe "0 0 * * * *"
        } finally {
            service.destroy()
        }
    }

    "a one-time registration logs the audit line without a cron" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.createTask(any(), any()) } returns task()
        val (_, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            runBlocking { service.register(oneTimeCreation(), "portfolio") }

            val event = events.list.named(TASK_REGISTERED).single()
            event.mdcPropertyMap[TelemetryAttributes.TASK_TYPE] shouldBe "one_time"
            event.mdcPropertyMap.containsKey("cron") shouldBe false
        } finally {
            service.destroy()
        }
    }

    "a thrown registration records nothing and logs no registration line" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.createTask(any(), any()) } throws IllegalStateException("db down")
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            shouldThrow<IllegalStateException> {
                runBlocking { service.register(periodicCreation(), "valoab") }
            }

            reader.collectAllMetrics().none { it.name == MetricCatalog.TASKS_REGISTERED } shouldBe true
            events.list.named(TASK_REGISTERED).shouldBeEmpty()
        } finally {
            service.destroy()
        }
    }
})

private const val SCHEDULER_STARTED = "tasks.scheduler.started"
private const val ENQUEUE_FAILED = "tasks.enqueue.failed"
private const val ENQUEUE_SLOW = "tasks.enqueue.slow"
private const val ENQUEUE_PERIOD_SECONDS = "enqueue.period.seconds"
private const val TASK_REGISTERED = "tasks.registered"

private fun List<ILoggingEvent>.named(name: String) = filter { it.message == name }

private fun clock(): Clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)

private fun task(id: Int = 7) = Task.OneTimeTask(
    id = id,
    host = "http://host",
    endpoint = "/callback",
    data = null,
    createdBy = "sys",
)

private fun executableTask(id: Int = 7) = ExecutableTask(
    task = task(id),
    scheduledAt = LocalDateTime.parse("2026-01-01T00:00:00"),
)

private fun periodicTask() = Task.PeriodicTask(
    id = 7,
    host = "http://host",
    endpoint = "/callback",
    data = null,
    createdBy = "sys",
    cron = CronExpression.parse("0 0 * * * *"),
)

private fun oneTimeCreation() = TaskCreation.OneTimeTaskCreation(
    host = "http://host",
    endpoint = "/callback",
    data = null,
)

private fun periodicCreation() = TaskCreation.PeriodicTaskCreation(
    host = "http://host",
    endpoint = "/callback",
    data = null,
    cron = CronExpression.parse("0 0 * * * *"),
)

private fun telemetry(): Pair<InMemoryMetricReader, TaskTelemetry> {
    val reader = InMemoryMetricReader.create()
    val sdk = OpenTelemetrySdk.builder()
        .setMeterProvider(SdkMeterProvider.builder().registerMetricReader(reader).build())
        .build()
    return reader to TaskTelemetry(sdk.meterBuilder("test-service").build())
}

private fun metric(reader: InMemoryMetricReader, name: String): MetricData = reader.collectAllMetrics()
    .single { it.name == name }
