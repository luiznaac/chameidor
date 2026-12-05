package dev.agner.chameidor.usecase.task

import kotlinx.datetime.LocalDateTime

/**
 * A due task paired with the time it was scheduled to run. The scheduler hands this pair to the
 * executor so an execution can record its schedule skew without the domain [Task] carrying a
 * scheduling field; the persistence adapter maps the row's next-execution time here.
 */
data class ExecutableTask(
    val task: Task,
    val scheduledAt: LocalDateTime,
)
