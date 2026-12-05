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
import org.slf4j.LoggerFactory
import org.springframework.scheduling.support.CronExpression
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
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

    "mints a fresh job id at the enqueue point and hands it to the executor" {
        val repository = mockk<ITaskRepository>()
        val executor = mockk<TaskExecutor>()
        val tasks = mutableListOf<Task>()
        val jobIds = mutableListOf<String>()
        coEvery { repository.findExecutableTasks(any()) } returns listOf(task())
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

            tasks.shouldHaveSize(1).first().id shouldBe 7
            jobIds.single() shouldMatch RequestContext.GENERATED_REQUEST_ID
        } finally {
            service.destroy()
        }
    }

    "a scheduler failure is one ERROR carrying the scheduler job id" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.findExecutableTasks(any()) } throws IllegalStateException("db down")

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry().second, 10)
        try {
            runBlocking {
                service.enqueueOnce()
            }

            val event = events.list.single()
            event.level shouldBe Level.ERROR
            event.message shouldBe "tasks.enqueue.failed"
            event.throwableProxy.shouldNotBeNull().className shouldBe "java.lang.IllegalStateException"
            event.mdcPropertyMap[TaskTelemetryAttributes.JOB_ID] shouldMatch RequestContext.GENERATED_REQUEST_ID
            event.mdcPropertyMap["error.type"] shouldBe "IllegalStateException"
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

            val event = events.list.single()
            event.level shouldBe Level.INFO
            event.message shouldBe "tasks.registered"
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

            val event = events.list.single()
            event.mdcPropertyMap[TelemetryAttributes.TASK_TYPE] shouldBe "one_time"
            event.mdcPropertyMap.containsKey("cron") shouldBe false
        } finally {
            service.destroy()
        }
    }

    "a thrown registration records nothing and logs nothing" {
        val repository = mockk<ITaskRepository>()
        coEvery { repository.createTask(any(), any()) } throws IllegalStateException("db down")
        val (reader, telemetry) = telemetry()

        val service = TaskService(clock(), repository, mockk(relaxed = true), telemetry, 10)
        try {
            shouldThrow<IllegalStateException> {
                runBlocking { service.register(periodicCreation(), "valoab") }
            }

            reader.collectAllMetrics().none { it.name == MetricCatalog.TASKS_REGISTERED } shouldBe true
            events.list.shouldBeEmpty()
        } finally {
            service.destroy()
        }
    }
})

private fun clock(): Clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)

private fun task() = Task.OneTimeTask(
    id = 7,
    host = "http://host",
    endpoint = "/callback",
    data = null,
    createdBy = "sys",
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
