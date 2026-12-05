package dev.agner.chameidor.usecase.commons

import dev.agner.chameidor.usecase.task.EnqueueErrorClass
import dev.agner.chameidor.usecase.task.ExecutionErrorClass
import dev.agner.chameidor.usecase.task.TaskOutcome
import dev.agner.chameidor.usecase.task.TaskType
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class MetricCatalogTest : StringSpec({

    "the seven task instruments carry the catalog names" {
        listOf(
            MetricCatalog.TASKS_REGISTERED,
            MetricCatalog.TASKS_EXECUTION_DURATION,
            MetricCatalog.TASKS_EXECUTION_FAILURES,
            MetricCatalog.TASKS_ENQUEUE_DURATION,
            MetricCatalog.TASKS_ENQUEUE_BATCH,
            MetricCatalog.TASKS_ENQUEUE_FAILURES,
            MetricCatalog.TASKS_SCHEDULE_SKEW,
        ) shouldContainExactly listOf(
            "tasks.registered",
            "tasks.execution.duration",
            "tasks.execution.failures",
            "tasks.enqueue.duration",
            "tasks.enqueue.batch",
            "tasks.enqueue.failures",
            "tasks.schedule.skew",
        )
    }

    "each task instrument carries its spec unit" {
        MetricCatalog.EVENTS shouldBe "{event}"
        MetricCatalog.TASKS shouldBe "{task}"
        MetricCatalog.SECONDS shouldBe "s"
    }

    "the histograms carry the spec bucket boundaries" {
        MetricCatalog.TASK_EXECUTION_DURATION_BUCKETS shouldContainExactly listOf(
            0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0, 60.0, 120.0, 300.0, 600.0,
        )
        MetricCatalog.TASK_ENQUEUE_DURATION_BUCKETS shouldContainExactly listOf(
            0.001, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0, 60.0,
        )
        MetricCatalog.TASK_ENQUEUE_BATCH_BUCKETS shouldContainExactly listOf(
            0.0, 1.0, 2.0, 5.0, 10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0,
        )
        MetricCatalog.TASK_SCHEDULE_SKEW_BUCKETS shouldContainExactly listOf(
            0.1, 0.5, 1.0, 2.0, 5.0, 10.0, 30.0, 60.0, 120.0, 300.0, 600.0, 1800.0, 3600.0, 7200.0, 86400.0,
        )
    }

    "the bounded task attribute values match the spec" {
        MetricCatalog.TASK_TYPES shouldBe setOf("one_time", "periodic")
        MetricCatalog.TASK_OUTCOMES shouldBe setOf("success", "failure")
        MetricCatalog.EXECUTION_ERROR_CLASSES shouldBe setOf(
            "connect_refused",
            "connection",
            "dns",
            "timeout",
            "tls",
            "http_4xx",
            "http_5xx",
            "other",
        )
        MetricCatalog.ENQUEUE_ERROR_CLASSES shouldBe setOf("db", "other")
    }

    "the task enums mirror the catalog's bounded value sets" {
        TaskType.entries.map { it.value }.toSet() shouldBe MetricCatalog.TASK_TYPES
        TaskOutcome.entries.map { it.value }.toSet() shouldBe MetricCatalog.TASK_OUTCOMES
        ExecutionErrorClass.entries.map { it.value }.toSet() shouldBe MetricCatalog.EXECUTION_ERROR_CLASSES
        EnqueueErrorClass.entries.map { it.value }.toSet() shouldBe MetricCatalog.ENQUEUE_ERROR_CLASSES
    }

    "the per-instrument attribute allowlists match the catalog table" {
        MetricCatalog.TASK_REGISTERED_ATTRIBUTES shouldBe setOf(
            TelemetryAttributes.TASK_TYPE,
            TelemetryAttributes.EXTERNAL_SYSTEM,
        )
        MetricCatalog.TASK_EXECUTION_DURATION_ATTRIBUTES shouldBe setOf(
            TelemetryAttributes.TASK_TYPE,
            TelemetryAttributes.EXTERNAL_SYSTEM,
            TelemetryAttributes.TASK_OUTCOME,
        )
        MetricCatalog.TASK_EXECUTION_FAILURES_ATTRIBUTES shouldBe setOf(
            TelemetryAttributes.TASK_TYPE,
            TelemetryAttributes.EXTERNAL_SYSTEM,
            TelemetryAttributes.ERROR_TYPE,
        )
        MetricCatalog.TASK_ENQUEUE_FAILURES_ATTRIBUTES shouldBe setOf(TelemetryAttributes.ERROR_TYPE)
        MetricCatalog.TASK_SCHEDULE_SKEW_ATTRIBUTES shouldBe setOf(TelemetryAttributes.TASK_TYPE)
    }
})
