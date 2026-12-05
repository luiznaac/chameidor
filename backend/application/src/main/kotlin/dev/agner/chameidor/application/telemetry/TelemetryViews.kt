package dev.agner.chameidor.application.telemetry

import dev.agner.chameidor.usecase.commons.MetricCatalog
import io.opentelemetry.sdk.metrics.Aggregation
import io.opentelemetry.sdk.metrics.ExplicitBucketHistogramOptions
import io.opentelemetry.sdk.metrics.InstrumentSelector
import io.opentelemetry.sdk.metrics.View

/**
 * The SDK views that keep the emitted series inside the standard's catalog: the histograms use
 * the explicit bucket boundaries and every task instrument is filtered to its attribute
 * allowlist with a per-view cardinality limit; the duplicate count plus the `system.*` runtime
 * instruments are dropped.
 */
object TelemetryViews {

    val views: List<Pair<InstrumentSelector, View>> = listOf(
        histogram(
            MetricCatalog.HTTP_SERVER_DURATION,
            MetricCatalog.HTTP_DURATION_BUCKETS,
            MetricCatalog.HTTP_SERVER_ATTRIBUTES,
        ),
        histogram(
            MetricCatalog.HTTP_CLIENT_DURATION,
            MetricCatalog.HTTP_DURATION_BUCKETS,
            MetricCatalog.HTTP_CLIENT_ATTRIBUTES,
        ),
        counter(
            MetricCatalog.TASKS_REGISTERED,
            MetricCatalog.TASK_REGISTERED_ATTRIBUTES,
            MetricCatalog.TASK_REGISTERED_CARDINALITY_LIMIT,
        ),
        histogram(
            MetricCatalog.TASKS_EXECUTION_DURATION,
            MetricCatalog.TASK_EXECUTION_DURATION_BUCKETS,
            MetricCatalog.TASK_EXECUTION_DURATION_ATTRIBUTES,
            MetricCatalog.TASK_EXECUTION_DURATION_CARDINALITY_LIMIT,
        ),
        counter(
            MetricCatalog.TASKS_EXECUTION_FAILURES,
            MetricCatalog.TASK_EXECUTION_FAILURES_ATTRIBUTES,
            MetricCatalog.TASK_EXECUTION_FAILURES_CARDINALITY_LIMIT,
        ),
        histogram(
            MetricCatalog.TASKS_ENQUEUE_DURATION,
            MetricCatalog.TASK_ENQUEUE_DURATION_BUCKETS,
            emptySet(),
        ),
        histogram(
            MetricCatalog.TASKS_ENQUEUE_BATCH,
            MetricCatalog.TASK_ENQUEUE_BATCH_BUCKETS,
            emptySet(),
        ),
        counter(
            MetricCatalog.TASKS_ENQUEUE_FAILURES,
            MetricCatalog.TASK_ENQUEUE_FAILURES_ATTRIBUTES,
            MetricCatalog.TASK_ENQUEUE_FAILURES_CARDINALITY_LIMIT,
        ),
        histogram(
            MetricCatalog.TASKS_SCHEDULE_SKEW,
            MetricCatalog.TASK_SCHEDULE_SKEW_BUCKETS,
            MetricCatalog.TASK_SCHEDULE_SKEW_ATTRIBUTES,
            MetricCatalog.TASK_SCHEDULE_SKEW_CARDINALITY_LIMIT,
        ),
        drop(MetricCatalog.DROPPED_HTTP_SERVER_COUNT),
        drop(MetricCatalog.DROPPED_SYSTEM_PREFIX),
    )

    private fun histogram(
        name: String,
        buckets: List<Double>,
        attributeKeys: Set<String>,
        cardinalityLimit: Int? = null,
    ) = selector(name) to View.builder()
        .setAggregation(
            Aggregation.explicitBucketHistogram(
                ExplicitBucketHistogramOptions.builder()
                    .setBucketBoundaries(buckets)
                    .build(),
            ),
        )
        .setAttributeFilter(attributeKeys)
        .apply { if (cardinalityLimit != null) setCardinalityLimit(cardinalityLimit) }
        .build()

    private fun counter(
        name: String,
        attributeKeys: Set<String>,
        cardinalityLimit: Int? = null,
    ) = selector(name) to View.builder()
        .setAttributeFilter(attributeKeys)
        .apply { if (cardinalityLimit != null) setCardinalityLimit(cardinalityLimit) }
        .build()

    private fun drop(name: String) = selector(name) to View.builder()
        .setAggregation(Aggregation.drop())
        .build()

    private fun selector(name: String) = InstrumentSelector.builder().setName(name).build()
}
