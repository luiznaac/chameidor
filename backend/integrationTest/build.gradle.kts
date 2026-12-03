import java.util.concurrent.TimeUnit

dependencies {
    testImplementation(project(":application"))
    // Reaches KtorConfig etc. transitively via :application already, but MigrationSchemaTest
    // needs persistence's own migrate()/allTables directly — depend on it explicitly rather
    // than lean on the transitive edge.
    testImplementation(project(":persistence"))
    testImplementation(project(":http-api"))
    testImplementation(project(":gateway"))
    testImplementation(project(":usecase"))
    testImplementation(libs.bundles.testDependencies)
    testImplementation(libs.kotest.extensions.spring)
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.mysql)
    testImplementation(libs.wiremock)
    implementation(libs.jackson.kotlin)

    // persistence declares these as `implementation`, so they don't come along transitively;
    // MigrationSchemaTest calls Database.connect/transaction/MigrationUtils directly.
    testImplementation(libs.exposed.core)
    testImplementation(libs.exposed.jdbc)
    testImplementation(libs.exposed.migration.core)
    testImplementation(libs.exposed.migration.jdbc)
}

// Testcontainers only discovers an unreachable daemon once a spec's first container starts, which
// surfaces as an opaque DockerClientProviderStrategy error buried in the HTML report. Probe the
// daemon first so the whole integration lane fails in seconds with a message that says what to do.
val dockerPreflight by tasks.registering {
    group = "verification"
    description = "Fails fast, with an actionable message, when the Docker daemon is unavailable."

    doLast {
        fun dockerUnavailable(reason: String, detail: String = "", cause: Throwable? = null): Nothing =
            throw GradleException(
                """
                The integration tests need $reason
                Start Docker (or fix access to the daemon) and retry, or run the Docker-free unit suite with: npm run be:unit
                $detail
                """.trimIndent(),
                cause,
            )

        val process = try {
            ProcessBuilder("docker", "info").redirectErrorStream(true).start()
        } catch (exception: java.io.IOException) {
            dockerUnavailable("Docker, but the `docker` CLI is not on PATH.", cause = exception)
        }
        // Drain the output while the probe runs: a full pipe buffer would deadlock it before it returns.
        val output = StringBuilder()
        val drain = Thread {
            process.inputStream.bufferedReader().use { output.append(it.readText()) }
        }.apply { start() }
        // A wedged daemon would otherwise hang the preflight itself — the failure mode this task exists to cut short.
        val finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
        }
        drain.join(5_000)
        val exitCode = if (finished) process.exitValue() else null
        if (exitCode != 0) {
            val detail = output.lines()
                .filter { line ->
                    listOf("error", "denied", "cannot connect", "not running")
                        .any { line.contains(it, ignoreCase = true) }
                }
                .take(3)
                .ifEmpty { output.trim().lines().takeLast(3) }
                .joinToString("\n")
            dockerUnavailable(
                reason = if (exitCode == null) {
                    "a running Docker daemon, but `docker info` did not return in 30s."
                } else {
                    "an accessible Docker daemon, but `docker info` exited $exitCode."
                },
                detail = detail,
            )
        }
    }
}

tasks.test {
    dependsOn(dockerPreflight)
    // testcontainers' bundled docker-java defaults to Docker API 1.32, which Docker Engine 29+
    // rejects ("client version 1.32 is too old. Minimum supported API version is 1.40"). Pin a
    // version those daemons accept; it is also supported by every Docker the family runs against.
    systemProperty("api.version", "1.44")
    // Kotest 6 removed classpath scanning for the project config; it is only picked up at the
    // default FQN or the one named here.
    systemProperty("kotest.framework.config.fqn", "dev.agner.chameidor.integrationTest.config.KotestConfig")
}
