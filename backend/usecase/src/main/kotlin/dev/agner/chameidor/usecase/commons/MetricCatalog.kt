package dev.agner.chameidor.usecase.commons

/**
 * The emitted OTel metric names, units and bucket boundaries fixed by
 * `docs/observability.md` §5 (including the Task pipeline catalog). The SDK and the contract
 * tests both read this catalog, so a series cannot drift between the wiring and its assertion.
 */
object MetricCatalog {

    const val HTTP_SERVER_DURATION = "http.server.request.duration"
    const val HTTP_SERVER_ACTIVE_REQUESTS = "http.server.active_requests"
    const val HTTP_CLIENT_DURATION = "http.client.request.duration"
    const val HEALTH_STATUS = "health.check.status"
    const val HEALTH_FAILURES = "health.check.failures"

    const val SECONDS = "s"
    const val REQUESTS = "{request}"
    const val CHECKS = "{check}"
    const val EVENTS = "{event}"
    const val TASKS = "{task}"
    const val UNITY = "1"

    val HTTP_DURATION_BUCKETS = listOf(
        0.005,
        0.01,
        0.025,
        0.05,
        0.075,
        0.1,
        0.25,
        0.5,
        0.75,
        1.0,
        2.5,
        5.0,
        7.5,
        10.0,
    )

    val HTTP_SERVER_ATTRIBUTES = setOf(
        TelemetryAttributes.HTTP_REQUEST_METHOD,
        TelemetryAttributes.HTTP_ROUTE,
        TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE,
        TelemetryAttributes.ERROR_TYPE,
        TelemetryAttributes.URL_SCHEME,
        TelemetryAttributes.NETWORK_PROTOCOL_VERSION,
    )

    val HTTP_CLIENT_ATTRIBUTES = setOf(
        TelemetryAttributes.HTTP_REQUEST_METHOD,
        TelemetryAttributes.SERVER_ADDRESS,
        TelemetryAttributes.SERVER_PORT,
        TelemetryAttributes.HTTP_RESPONSE_STATUS_CODE,
        TelemetryAttributes.ERROR_TYPE,
    )

    const val TASKS_REGISTERED = "tasks.registered"
    const val TASKS_EXECUTION_DURATION = "tasks.execution.duration"
    const val TASKS_EXECUTION_FAILURES = "tasks.execution.failures"
    const val TASKS_ENQUEUE_DURATION = "tasks.enqueue.duration"
    const val TASKS_ENQUEUE_BATCH = "tasks.enqueue.batch"
    const val TASKS_ENQUEUE_FAILURES = "tasks.enqueue.failures"
    const val TASKS_SCHEDULE_SKEW = "tasks.schedule.skew"

    val TASK_EXECUTION_DURATION_BUCKETS = listOf(
        0.01,
        0.025,
        0.05,
        0.1,
        0.25,
        0.5,
        1.0,
        2.5,
        5.0,
        10.0,
        30.0,
        60.0,
        120.0,
        300.0,
        600.0,
    )

    val TASK_ENQUEUE_DURATION_BUCKETS = listOf(
        0.001,
        0.005,
        0.01,
        0.025,
        0.05,
        0.1,
        0.25,
        0.5,
        1.0,
        2.5,
        5.0,
        10.0,
        30.0,
        60.0,
    )

    val TASK_ENQUEUE_BATCH_BUCKETS = listOf(
        0.0,
        1.0,
        2.0,
        5.0,
        10.0,
        25.0,
        50.0,
        100.0,
        250.0,
        500.0,
        1000.0,
    )

    val TASK_SCHEDULE_SKEW_BUCKETS = listOf(
        0.1,
        0.5,
        1.0,
        2.0,
        5.0,
        10.0,
        30.0,
        60.0,
        120.0,
        300.0,
        600.0,
        1800.0,
        3600.0,
        7200.0,
        86400.0,
    )

    /** The bounded `task.type` wire values; the code enum mirrors this set. */
    val TASK_TYPES = setOf("one_time", "periodic")

    /** The bounded `task.outcome` wire values. */
    val TASK_OUTCOMES = setOf("success", "failure")

    /** The bounded execution-failure taxonomy shared by the failures counter and its log. */
    val EXECUTION_ERROR_CLASSES = setOf(
        "connect_refused",
        "connection",
        "dns",
        "timeout",
        "tls",
        "http_4xx",
        "http_5xx",
        "other",
    )

    /** The bounded scheduler enqueue-failure classes. */
    val ENQUEUE_ERROR_CLASSES = setOf("db", "other")

    /**
     * `external.system` is bounded by the auth registry, not enumerated here; a value only
     * enters the catalog through a registry registration.
     */
    val TASK_REGISTERED_ATTRIBUTES = setOf(
        TelemetryAttributes.TASK_TYPE,
        TelemetryAttributes.EXTERNAL_SYSTEM,
    )

    val TASK_EXECUTION_DURATION_ATTRIBUTES = setOf(
        TelemetryAttributes.TASK_TYPE,
        TelemetryAttributes.EXTERNAL_SYSTEM,
        TelemetryAttributes.TASK_OUTCOME,
    )

    val TASK_EXECUTION_FAILURES_ATTRIBUTES = setOf(
        TelemetryAttributes.TASK_TYPE,
        TelemetryAttributes.EXTERNAL_SYSTEM,
        TelemetryAttributes.ERROR_TYPE,
    )

    val TASK_ENQUEUE_FAILURES_ATTRIBUTES = setOf(TelemetryAttributes.ERROR_TYPE)

    val TASK_SCHEDULE_SKEW_ATTRIBUTES = setOf(TelemetryAttributes.TASK_TYPE)

    /** Per-view cardinality limits (combinations), 2-4x the expected value set. */
    const val TASK_REGISTERED_CARDINALITY_LIMIT = 32
    const val TASK_EXECUTION_DURATION_CARDINALITY_LIMIT = 32
    const val TASK_EXECUTION_FAILURES_CARDINALITY_LIMIT = 128
    const val TASK_ENQUEUE_FAILURES_CARDINALITY_LIMIT = 16
    const val TASK_SCHEDULE_SKEW_CARDINALITY_LIMIT = 16

    const val RUNTIME_MEMORY_USED = "jvm.memory.used"
    const val RUNTIME_MEMORY_LIMIT = "jvm.memory.limit"
    const val RUNTIME_GC_DURATION = "jvm.gc.duration"
    const val RUNTIME_THREAD_COUNT = "jvm.thread.count"
    const val RUNTIME_CPU_UTILIZATION = "jvm.cpu.recent_utilization"
    const val RUNTIME_CLASS_COUNT = "jvm.class.count"
    const val DROPPED_HTTP_SERVER_COUNT = "http.server.request.count"
    const val DROPPED_SYSTEM_PREFIX = "system.*"
}
