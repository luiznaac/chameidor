package dev.agner.chameidor.usecase.task

/**
 * The classified failure of a callback, thrown by a [CallClient] adapter at the transport
 * boundary. [errorClass] is the bounded [ExecutionErrorClass] the failures counter and its log
 * use; [httpStatus] is the response status and is present only for an HTTP failure that carried
 * one. The usecase consumes this type and never a transport exception, so an adapter maps its
 * client library's failures without leaking it inward (`docs/observability.md` §5).
 */
class CallbackException(
    val errorClass: ExecutionErrorClass,
    val httpStatus: Int? = null,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
