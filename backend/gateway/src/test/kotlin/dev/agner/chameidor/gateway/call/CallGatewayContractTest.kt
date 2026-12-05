package dev.agner.chameidor.gateway.call

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import dev.agner.chameidor.usecase.configuration.JsonMapper
import dev.agner.chameidor.usecase.task.CallbackException
import dev.agner.chameidor.usecase.task.EXTERNAL_SYSTEM_HEADER
import dev.agner.chameidor.usecase.task.ExecutionErrorClass
import dev.agner.chameidor.usecase.task.TASK_ID_HEADER
import dev.agner.chameidor.usecase.task.Task.OneTimeTask
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.jackson.JacksonConverter
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import javax.net.ssl.SSLHandshakeException

// callback-request.json is the body of the POST chameidor makes to consumers when a task runs.
// This asserts the real CallGateway payload against the published fixture (contracts/README.md):
// the registered data verbatim, chameidor's Bearer credential and the creator/task identifying
// headers. It also pins the transport-to-class mapping the usecase consumes: every callback
// failure leaves the gateway as a CallbackException carrying a bounded error class, and the
// HTTP status only for a 4xx/5xx response.
class CallGatewayContractTest : StringSpec({

    "posts the registered data as exactly the published callback fixture, authenticated as chameidor" {
        val fixture = contractsDir().resolve("callback-request.json")
        val data = JsonMapper.jsonAdapter().readValue(fixture, Map::class.java)

        val request = captureRequest { it.makeCall(oneTimeTask(data)) }

        request.method shouldBe HttpMethod.Post
        request.url.toString() shouldBe "http://$HOST$ENDPOINT"
        request.headers[HttpHeaders.Authorization] shouldBe "Bearer $CHAMEIDOR_TOKEN"
        request.headers[EXTERNAL_SYSTEM_HEADER] shouldBe CREATED_BY
        request.headers[TASK_ID_HEADER] shouldBe TASK_ID.toString()
        request.body.contentType?.match(ContentType.Application.Json) shouldBe true
        JsonMapper.jsonAdapter().readTree(request.bodyText()) shouldBe
            JsonMapper.jsonAdapter().readTree(fixture)
    }

    "sends no body and no content type when the task carries no data, still authenticated" {
        val request = captureRequest { it.makeCall(oneTimeTask(null)) }

        request.headers[HttpHeaders.ContentType] shouldBe null
        request.headers[HttpHeaders.Authorization] shouldBe "Bearer $CHAMEIDOR_TOKEN"
        request.bodyText() shouldBe ""
    }

    transportFailures.forEach { failure ->
        "a ${failure.label} transport failure is classified ${failure.expected.value}" {
            val thrown = runCatching {
                gatewayThrowing(failure.build).makeCall(oneTimeTask(null))
            }.exceptionOrNull()

            val callback = thrown.shouldBeInstanceOf<CallbackException>()
            callback.errorClass shouldBe failure.expected
            callback.httpStatus shouldBe null
        }
    }

    "a transport failure wrapped in another exception is classified by its cause" {
        val thrown = runCatching {
            gatewayThrowing { IllegalStateException("wrapper", ConnectException("Connection refused")) }
                .makeCall(oneTimeTask(null))
        }.exceptionOrNull()

        thrown.shouldBeInstanceOf<CallbackException>().errorClass shouldBe ExecutionErrorClass.CONNECT_REFUSED
    }

    "a 4xx response throws an http_4xx callback exception carrying the status" {
        val thrown = runCatching {
            gatewayResponding(HttpStatusCode.NotFound).makeCall(oneTimeTask(null))
        }.exceptionOrNull()

        val callback = thrown.shouldBeInstanceOf<CallbackException>()
        callback.errorClass shouldBe ExecutionErrorClass.HTTP_4XX
        callback.httpStatus shouldBe 404
    }

    "a 5xx response throws an http_5xx callback exception carrying the status" {
        val thrown = runCatching {
            gatewayResponding(HttpStatusCode.ServiceUnavailable).makeCall(oneTimeTask(null))
        }.exceptionOrNull()

        val callback = thrown.shouldBeInstanceOf<CallbackException>()
        callback.errorClass shouldBe ExecutionErrorClass.HTTP_5XX
        callback.httpStatus shouldBe 503
    }

    "the gateway does not log the failure it rethrows" {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val logger = context.getLogger(CallGateway::class.java)
        val events = ListAppender<ILoggingEvent>()
        events.context = context
        events.start()
        logger.addAppender(events)
        try {
            runCatching { gatewayResponding(HttpStatusCode.BadGateway).makeCall(oneTimeTask(null)) }

            events.list.shouldBeEmpty()
        } finally {
            logger.detachAppender(events)
        }
    }
})

private const val HOST = "portfolio:8080"
private const val ENDPOINT = "/consolidations/BOND/1"
private const val CHAMEIDOR_TOKEN = "dev-chameidor-fixture-token"
private const val CREATED_BY = "valoab"
private const val TASK_ID = 7

private data class TransportFailure(
    val label: String,
    val expected: ExecutionErrorClass,
    val build: (HttpRequestData) -> Throwable,
)

private val transportFailures = listOf(
    TransportFailure("ConnectException", ExecutionErrorClass.CONNECT_REFUSED) {
        ConnectException("Connection refused")
    },
    TransportFailure("UnknownHostException", ExecutionErrorClass.DNS) {
        UnknownHostException("unknown host")
    },
    TransportFailure("UnresolvedAddressException", ExecutionErrorClass.DNS) {
        UnresolvedAddressException()
    },
    TransportFailure("SocketTimeoutException", ExecutionErrorClass.TIMEOUT) {
        SocketTimeoutException("read timed out")
    },
    TransportFailure("ConnectTimeoutException", ExecutionErrorClass.TIMEOUT) {
        ConnectTimeoutException("connect timed out", IOException("timeout"))
    },
    TransportFailure("HttpRequestTimeoutException", ExecutionErrorClass.TIMEOUT) {
        HttpRequestTimeoutException(it)
    },
    TransportFailure("SSLHandshakeException", ExecutionErrorClass.TLS) {
        SSLHandshakeException("handshake failed")
    },
    TransportFailure("IOException", ExecutionErrorClass.CONNECTION) {
        IOException("connection reset")
    },
    TransportFailure("unrecognized", ExecutionErrorClass.OTHER) {
        IllegalStateException("boom")
    },
)

private fun oneTimeTask(data: Any?) = OneTimeTask(
    id = TASK_ID,
    host = HOST,
    endpoint = ENDPOINT,
    data = data,
    createdBy = CREATED_BY,
)

private suspend fun captureRequest(block: suspend (CallGateway) -> Unit): HttpRequestData {
    lateinit var captured: HttpRequestData
    val engine = MockEngine { request ->
        captured = request
        respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    block(CallGateway(client(engine), CHAMEIDOR_TOKEN))
    return captured
}

private fun gatewayThrowing(build: (HttpRequestData) -> Throwable) =
    CallGateway(client(MockEngine { request -> throw build(request) }), CHAMEIDOR_TOKEN)

private fun gatewayResponding(status: HttpStatusCode) =
    CallGateway(
        client(
            MockEngine {
                respond("{}", status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
        CHAMEIDOR_TOKEN,
    )

private fun client(engine: MockEngine): HttpClient = HttpClient(engine) {
    install(ContentNegotiation) {
        register(ContentType.Application.Json, JacksonConverter(JsonMapper.jsonAdapter()))
    }
}

private suspend fun HttpRequestData.bodyText(): String = body.toByteArray().decodeToString()

private fun contractsDir(): File =
    File(
        System.getProperty("contractsDir")
            ?: error("contractsDir system property is not set; see backend/build.gradle.kts"),
    )
