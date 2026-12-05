package dev.agner.chameidor.usecase.task

/**
 * The bounded task metric/log attribute values from `docs/observability.md` §5 (Task
 * pipeline). The wire [value] strings match the `MetricCatalog` value sets, so a metric and
 * its log cannot drift onto an out-of-catalog value.
 */
enum class TaskType(val value: String) {
    ONE_TIME("one_time"),
    PERIODIC("periodic"),
}

enum class TaskOutcome(val value: String) {
    SUCCESS("success"),
    FAILURE("failure"),
}

/** The 8-class execution-failure taxonomy shared by the failures counter and its log. */
enum class ExecutionErrorClass(val value: String) {
    CONNECT_REFUSED("connect_refused"),
    CONNECTION("connection"),
    DNS("dns"),
    TIMEOUT("timeout"),
    TLS("tls"),
    HTTP_4XX("http_4xx"),
    HTTP_5XX("http_5xx"),
    OTHER("other"),
}

/** The scheduler enqueue-failure classes. */
enum class EnqueueErrorClass(val value: String) {
    DB("db"),
    OTHER("other"),
}
