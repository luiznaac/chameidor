package dev.agner.chameidor.integrationTest.config

import io.kotest.core.config.AbstractProjectConfig
import io.kotest.extensions.spring.SpringExtension

object KotestConfig : AbstractProjectConfig() {
    override val extensions = listOf(
        SpringExtension(),
        MysqlContainerExtension,
        ResetWiremock,
    )
}
