package dev.agner.chameidor.gateway.call

import dev.agner.chameidor.usecase.commons.causeChain
import dev.agner.chameidor.usecase.task.CallClient
import dev.agner.chameidor.usecase.task.CallbackException
import dev.agner.chameidor.usecase.task.EXTERNAL_SYSTEM_HEADER
import dev.agner.chameidor.usecase.task.ExecutionErrorClass
import dev.agner.chameidor.usecase.task.TASK_ID_HEADER
import dev.agner.chameidor.usecase.task.Task
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import javax.net.ssl.SSLException

@Component
class CallGateway(
    private val client: HttpClient,
    @param:Value("\${chameidor.token}") private val token: String,
) : CallClient {

    override suspend fun makeCall(task: Task): Any? {
        val response = try {
            send(task)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e.toCallbackException(task)
        }

        if (!response.status.isSuccess()) {
            throw response.status.toCallbackException(task)
        }
        return response.bodyOrNull()
    }

    private suspend fun send(task: Task): HttpResponse =
        client.post("http://${task.host}${task.endpoint}") {
            timeout { requestTimeoutMillis = 600000 } // 10 minutes

            header(HttpHeaders.Authorization, "Bearer $token")
            header(EXTERNAL_SYSTEM_HEADER, task.createdBy)
            header(TASK_ID_HEADER, task.id.toString())

            task.data?.let {
                contentType(ContentType.Application.Json)
                setBody(it)
            }
        }

    private suspend fun HttpResponse.bodyOrNull(): Map<String, Any?>? =
        try {
            body()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
}

private fun Throwable.toCallbackException(task: Task): CallbackException =
    CallbackException(
        errorClass = classifyTransportFailure(),
        message = message ?: "Call to ${task.callTarget} failed",
        cause = this,
    )

// The transport-to-class mapping lives only here, at the outbound boundary: the usecase
// receives a bounded class and never a client-library exception (docs/observability.md §5).
private fun Throwable.classifyTransportFailure(): ExecutionErrorClass {
    val chain = causeChain()
    return when {
        chain.any { it is SSLException } -> ExecutionErrorClass.TLS
        chain.any { it is UnknownHostException || it is UnresolvedAddressException } -> ExecutionErrorClass.DNS
        chain.any {
            it is HttpRequestTimeoutException ||
                it is ConnectTimeoutException ||
                it is SocketTimeoutException
        } -> ExecutionErrorClass.TIMEOUT
        chain.any { it is ConnectException } -> ExecutionErrorClass.CONNECT_REFUSED
        chain.any { it is IOException } -> ExecutionErrorClass.CONNECTION
        else -> ExecutionErrorClass.OTHER
    }
}

private fun HttpStatusCode.toCallbackException(task: Task): CallbackException {
    val errorClass = when (value) {
        in 400..499 -> ExecutionErrorClass.HTTP_4XX
        in 500..599 -> ExecutionErrorClass.HTTP_5XX
        else -> ExecutionErrorClass.OTHER
    }
    return CallbackException(
        errorClass = errorClass,
        httpStatus = if (errorClass.isHttpResponse) value else null,
        message = "Call to ${task.callTarget} failed with status $this",
    )
}

private val Task.callTarget: String get() = "$host$endpoint"
