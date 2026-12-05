package dev.agner.chameidor.usecase.task

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import dev.agner.chameidor.usecase.commons.MetricCatalog
import dev.agner.chameidor.usecase.commons.TelemetryAttributes
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.metrics.Aggregation
import io.opentelemetry.sdk.metrics.ExplicitBucketHistogramOptions
import io.opentelemetry.sdk.metrics.InstrumentSelector
import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.metrics.View
import io.opentelemetry.sdk.metrics.data.MetricData
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.slf4j.LoggerFactory
import org.springframework.scheduling.support.CronExpression
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

private const val JOB_ID = "job-12345678"
private const val TASK_ID = 7

@OptIn(ExperimentalTime::class)
class TaskExecutorTest : StringSpec({

    lateinit var logger: Logger
    lateinit var events: ListAppender<ILoggingEvent>

    beforeTest {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        logger = context.getLogger(TaskExecutor::class.java)
        events = ListAppender()
        events.context = context
        events.start()
        logger.addAppender(events)
    }

    afterTest {
        logger.detachAppender(events)
    }

    "a failed execution increments the failure counter once with the bounded class" {
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } throws CallbackException(ExecutionErrorClass.TIMEOUT, message = "timed out")
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_EXECUTION_FAILURES).longSumData.points.single()
        point.value shouldBe 1L
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe "timeout"
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_TYPE)) shouldBe "one_time"
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.EXTERNAL_SYSTEM)) shouldBe "valoab"
    }

    "a failed execution logs exactly one ERROR carrying the execution fields" {
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } throws CallbackException(ExecutionErrorClass.CONNECTION, message = "reset")
        }
        val executor = taskExecutor(callClient)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        val event = events.list.single()
        event.level shouldBe Level.ERROR
        event.message shouldBe "tasks.execution.failed"
        event.throwableProxy.shouldNotBeNull().className shouldBe CallbackException::class.java.name
        event.mdcPropertyMap[TaskTelemetryAttributes.JOB_ID] shouldBe JOB_ID
        event.mdcPropertyMap[TaskTelemetryAttributes.TASK_ID] shouldBe TASK_ID.toString()
        event.mdcPropertyMap[TelemetryAttributes.TASK_TYPE] shouldBe "one_time"
        event.mdcPropertyMap[TelemetryAttributes.EXTERNAL_SYSTEM] shouldBe "valoab"
        event.mdcPropertyMap[TelemetryAttributes.ERROR_TYPE] shouldBe "connection"
        event.mdcPropertyMap.containsKey(TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE) shouldBe false
        event.mdcPropertyMap.containsKey("request.id") shouldBe false
    }

    "a 4xx callback failure logs http_4xx and its HTTP status" {
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } throws CallbackException(ExecutionErrorClass.HTTP_4XX, 404, "not found")
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        metric(reader, MetricCatalog.TASKS_EXECUTION_FAILURES).longSumData.points.single()
            .attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe "http_4xx"
        val event = events.list.single()
        event.mdcPropertyMap[TelemetryAttributes.ERROR_TYPE] shouldBe "http_4xx"
        event.mdcPropertyMap[TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE] shouldBe "404"
    }

    "a 5xx callback failure logs http_5xx and its HTTP status" {
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } throws CallbackException(ExecutionErrorClass.HTTP_5XX, 503, "unavailable")
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        metric(reader, MetricCatalog.TASKS_EXECUTION_FAILURES).longSumData.points.single()
            .attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe "http_5xx"
        events.list.single().mdcPropertyMap[TelemetryAttributes.ERROR_TYPE] shouldBe "http_5xx"
        events.list.single().mdcPropertyMap[TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE] shouldBe "503"
    }

    "a non-callback failure is classified other and logs no HTTP status" {
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } throws IllegalStateException("boom")
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        metric(reader, MetricCatalog.TASKS_EXECUTION_FAILURES).longSumData.points.single()
            .attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe "other"
        val event = events.list.single()
        event.mdcPropertyMap[TelemetryAttributes.ERROR_TYPE] shouldBe "other"
        event.mdcPropertyMap.containsKey(TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE) shouldBe false
    }

    "a successful execution records no failure and no failure increment" {
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } returns "ok"
        }
        val (reader, telemetry) = telemetry()
        val executionRepository = mockk<ITaskExecutionRepository>(relaxed = true)
        val executor = taskExecutor(callClient, executionRepository, telemetry)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        events.list.shouldBeEmpty()
        reader.collectAllMetrics().none { it.name == MetricCatalog.TASKS_EXECUTION_FAILURES } shouldBe true
        coVerify { executionRepository.save(TASK_ID, any(), any()) }
    }

    "a successful execution records its callback duration under the success outcome" {
        val time = TestTimeSource()
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } coAnswers {
                time += 25.milliseconds
                "ok"
            }
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry, timeSource = time)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_EXECUTION_DURATION).histogramData.points.single()
        point.count shouldBe 1
        point.sum shouldBe 0.025
        point.boundaries shouldBe MetricCatalog.TASK_EXECUTION_DURATION_BUCKETS
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_OUTCOME)) shouldBe "success"
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_TYPE)) shouldBe "one_time"
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.EXTERNAL_SYSTEM)) shouldBe "valoab"
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe null
    }

    "a failed execution records its callback duration under the failure outcome" {
        val time = TestTimeSource()
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } coAnswers {
                time += 40.milliseconds
                throw IllegalStateException("boom")
            }
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry, timeSource = time)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_EXECUTION_DURATION).histogramData.points.single()
        point.count shouldBe 1
        point.sum shouldBe 0.04
        point.boundaries shouldBe MetricCatalog.TASK_EXECUTION_DURATION_BUCKETS
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_OUTCOME)) shouldBe "failure"
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.ERROR_TYPE)) shouldBe null
    }

    "the duration is recorded before the execution row is written" {
        val time = TestTimeSource()
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } coAnswers {
                time += 25.milliseconds
                "ok"
            }
        }
        val (reader, telemetry) = telemetry()
        val executionRepository = mockk<ITaskExecutionRepository>(relaxed = true) {
            coEvery { save(any(), any(), any()) } coAnswers {
                metric(reader, MetricCatalog.TASKS_EXECUTION_DURATION).histogramData.points.single().count shouldBe 1
            }
        }
        val executor = taskExecutor(callClient, executionRepository, telemetry, time)

        runTest {
            executor.execute(executableTask(), JOB_ID)
        }
    }

    "a periodic execution records schedule skew from its scheduled time" {
        val scheduledAt = LocalDateTime.parse("2025-12-31T23:59:30")
        val (reader, telemetry) = telemetry()
        val executor =
            taskExecutor(mockk<CallClient> { coEvery { makeCall(any()) } returns "ok" }, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(periodicTask(), scheduledAt), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_SCHEDULE_SKEW).histogramData.points.single()
        point.count shouldBe 1
        point.sum shouldBe 30.0
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_TYPE)) shouldBe "periodic"
    }

    "a one-time execution records its registration-to-start skew" {
        val scheduledAt = LocalDateTime.parse("2025-12-31T23:59:55")
        val (reader, telemetry) = telemetry()
        val executor =
            taskExecutor(mockk<CallClient> { coEvery { makeCall(any()) } returns "ok" }, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(oneTimeTask(), scheduledAt), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_SCHEDULE_SKEW).histogramData.points.single()
        point.count shouldBe 1
        point.sum shouldBe 5.0
        point.attributes.get(AttributeKey.stringKey(TelemetryAttributes.TASK_TYPE)) shouldBe "one_time"
    }

    "a negative schedule skew is clamped to zero" {
        val scheduledAt = LocalDateTime.parse("2026-01-01T00:00:10")
        val (reader, telemetry) = telemetry()
        val executor =
            taskExecutor(mockk<CallClient> { coEvery { makeCall(any()) } returns "ok" }, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(oneTimeTask(), scheduledAt), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_SCHEDULE_SKEW).histogramData.points.single()
        point.count shouldBe 1
        point.sum shouldBe 0.0
    }

    "schedule skew is recorded even when the callback fails" {
        val scheduledAt = LocalDateTime.parse("2025-12-31T23:59:30")
        val callClient = mockk<CallClient> {
            coEvery { makeCall(any()) } throws IllegalStateException("boom")
        }
        val (reader, telemetry) = telemetry()
        val executor = taskExecutor(callClient, telemetry = telemetry)

        runTest {
            executor.execute(executableTask(periodicTask(), scheduledAt), JOB_ID)
        }

        val point = metric(reader, MetricCatalog.TASKS_SCHEDULE_SKEW).histogramData.points.single()
        point.count shouldBe 1
        point.sum shouldBe 30.0
    }
})

private fun clock(): Clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)

private fun oneTimeTask() = Task.OneTimeTask(
    id = TASK_ID,
    host = "http://host",
    endpoint = "/callback",
    data = null,
    createdBy = "valoab",
)

private fun periodicTask() = Task.PeriodicTask(
    id = TASK_ID,
    host = "http://host",
    endpoint = "/callback",
    data = null,
    createdBy = "valoab",
    cron = CronExpression.parse("0 0 * * * *"),
)

private fun executableTask(
    task: Task = oneTimeTask(),
    scheduledAt: LocalDateTime = LocalDateTime.parse("2026-01-01T00:00:00"),
) = ExecutableTask(task, scheduledAt)

private fun taskExecutor(
    callClient: CallClient,
    executionRepository: ITaskExecutionRepository = mockk(relaxed = true),
    telemetry: TaskTelemetry = telemetry().second,
    timeSource: TimeSource = TimeSource.Monotonic,
) = TaskExecutor(clock(), callClient, mockk(relaxed = true), executionRepository, telemetry, timeSource)

private fun telemetry(): Pair<InMemoryMetricReader, TaskTelemetry> {
    val reader = InMemoryMetricReader.create()
    val sdk = OpenTelemetrySdk.builder()
        .setMeterProvider(
            SdkMeterProvider.builder()
                .registerMetricReader(reader)
                .registerView(
                    selector(MetricCatalog.TASKS_EXECUTION_DURATION),
                    buckets(MetricCatalog.TASK_EXECUTION_DURATION_BUCKETS),
                )
                .registerView(
                    selector(MetricCatalog.TASKS_SCHEDULE_SKEW),
                    buckets(MetricCatalog.TASK_SCHEDULE_SKEW_BUCKETS),
                )
                .build(),
        )
        .build()
    return reader to TaskTelemetry(sdk.meterBuilder("test-service").build())
}

private fun selector(name: String) = InstrumentSelector.builder().setName(name).build()

private fun buckets(boundaries: List<Double>) = View.builder()
    .setAggregation(
        Aggregation.explicitBucketHistogram(
            ExplicitBucketHistogramOptions.builder().setBucketBoundaries(boundaries).build(),
        ),
    )
    .build()

private fun metric(reader: InMemoryMetricReader, name: String): MetricData = reader.collectAllMetrics()
    .single { it.name == name }
