package dev.agner.chameidor.usecase.auth

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import dev.agner.chameidor.usecase.commons.TelemetryAttributes
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.slf4j.LoggerFactory

private const val AUTH_ALIAS_USED = "auth.alias.used"

class AuthorizationServiceTest : StringSpec({

    val repository = mockk<IExternalSystemRepository>()
    val service = AuthorizationService(repository)

    val system = ExternalSystem(name = "valoab", active = true)
    val token = "valoab-dev-fixture-token"

    "authorize resolves an active system from its credential" {
        runTest {
            coEvery { repository.findByTokenHash(TokenHasher.sha256(token)) } returns system

            service.authorize(caller = null, target = "/tasks/one-time", credential = token) shouldBe
                AuthorizationResult.Authorized(system)
        }
    }

    "authorize accepts a caller claim matching the credential's system" {
        runTest {
            coEvery { repository.findByTokenHash(TokenHasher.sha256(token)) } returns system

            service.authorize(caller = "valoab", target = "/tasks/one-time", credential = token) shouldBe
                AuthorizationResult.Authorized(system)
        }
    }

    "authorize rejects a caller claim conflicting with the credential's system" {
        runTest {
            coEvery { repository.findByTokenHash(TokenHasher.sha256(token)) } returns system

            service.authorize(caller = "portfolio", target = "/tasks/one-time", credential = token) shouldBe
                AuthorizationResult.Unauthorized(AuthorizationResult.INVALID_CREDENTIAL)
        }
    }

    "authorize rejects missing or blank credentials without touching the registry" {
        runTest {
            val untouchedRegistry = mockk<IExternalSystemRepository>()
            val untouchingService = AuthorizationService(untouchedRegistry)

            untouchingService.authorize(caller = null, target = "/tasks/one-time", credential = null) shouldBe
                AuthorizationResult.Unauthorized(AuthorizationResult.MISSING_CREDENTIAL)
            untouchingService.authorize(caller = null, target = "/tasks/one-time", credential = "  ") shouldBe
                AuthorizationResult.Unauthorized(AuthorizationResult.MISSING_CREDENTIAL)

            coVerify(exactly = 0) { untouchedRegistry.findByTokenHash(any()) }
        }
    }

    "authorize rejects a credential that is not in the registry" {
        runTest {
            coEvery { repository.findByTokenHash(TokenHasher.sha256(token)) } returns null

            service.authorize(caller = null, target = "/tasks/one-time", credential = token) shouldBe
                AuthorizationResult.Unauthorized(AuthorizationResult.INVALID_CREDENTIAL)
        }
    }

    "authorize forbids an inactive system" {
        runTest {
            coEvery { repository.findByTokenHash(TokenHasher.sha256(token)) } returns system.copy(active = false)

            service.authorize(caller = null, target = "/tasks/one-time", credential = token) shouldBe
                AuthorizationResult.Forbidden(AuthorizationResult.INACTIVE_SYSTEM)
        }
    }

    "authorize accepts the deprecated X-External-System alias without a credential" {
        runTest {
            coEvery { repository.findByName("valoab") } returns system

            service.authorize(caller = "valoab", target = "/tasks/one-time", credential = null) shouldBe
                AuthorizationResult.Authorized(system)
        }
    }

    "authorize logs exactly one auth.alias.used WARN carrying the external system" {
        runTest {
            coEvery { repository.findByName("valoab") } returns system
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            val logger = LoggerFactory.getLogger(AuthorizationService::class.java) as Logger
            logger.addAppender(appender)

            try {
                service.authorize(caller = "valoab", target = "/tasks/one-time", credential = null)

                val event = appender.list.single { it.level == Level.WARN }
                event.level shouldBe Level.WARN
                event.message shouldBe AUTH_ALIAS_USED
                event.formattedMessage shouldBe AUTH_ALIAS_USED
                event.mdcPropertyMap[TelemetryAttributes.EVENT_NAME] shouldBe AUTH_ALIAS_USED
                event.mdcPropertyMap[TelemetryAttributes.EXTERNAL_SYSTEM] shouldBe "valoab"
                event.mdcPropertyMap.keys shouldBe setOf(
                    TelemetryAttributes.EVENT_NAME,
                    TelemetryAttributes.EXTERNAL_SYSTEM,
                )
            } finally {
                logger.detachAppender(appender)
            }
        }
    }

    "authorize rejects an alias for an unregistered system" {
        runTest {
            coEvery { repository.findByName("portfolio") } returns null

            service.authorize(caller = "portfolio", target = "/tasks/one-time", credential = null) shouldBe
                AuthorizationResult.Unauthorized(AuthorizationResult.INVALID_CREDENTIAL)
        }
    }

    "authorize forbids an inactive system reached through the alias" {
        runTest {
            coEvery { repository.findByName("valoab") } returns system.copy(active = false)

            service.authorize(caller = "valoab", target = "/tasks/one-time", credential = null) shouldBe
                AuthorizationResult.Forbidden(AuthorizationResult.INACTIVE_SYSTEM)
        }
    }

    "authorize treats a blank alias as a missing credential without touching the registry" {
        runTest {
            val untouchedRegistry = mockk<IExternalSystemRepository>()
            val untouchingService = AuthorizationService(untouchedRegistry)

            untouchingService.authorize(caller = "  ", target = "/tasks/one-time", credential = null) shouldBe
                AuthorizationResult.Unauthorized(AuthorizationResult.MISSING_CREDENTIAL)

            coVerify(exactly = 0) {
                untouchedRegistry.findByTokenHash(any())
                untouchedRegistry.findByName(any())
            }
        }
    }
})
