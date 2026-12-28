package org.koin.ktor.di

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.plugins.di.resolve
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import org.junit.Test
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.ktor.ext.getKoin
import org.koin.ktor.plugin.Koin
import kotlin.test.assertEquals

private class Db(val id: String)
private class Repository(val db: Db)

private const val NOT_IN_KOIN = "NoDefinitionFoundException"
private const val NOT_IN_KTOR = "MissingDependencyException"

/**
 * Named dependencies through the Koin / Ktor DI bridge, and lookups that neither side can answer
 */
class KtorDINamedBridgeTest {

    @Test(timeout = 30_000)
    fun `Koin finds a named Ktor dependency`() = bridge(
        ktorToKoin = false,
        ktor = { dependencies { provide<Db>("replica") { Db("ktor-replica") } } },
        lookup = { getKoin().get<Db>(named("replica")).id },
        expected = "ktor-replica",
    )

    @Test(timeout = 30_000)
    fun `Koin keeps named and unnamed Ktor dependencies apart`() = bridge(
        ktorToKoin = false,
        ktor = {
            dependencies {
                provide<Db> { Db("ktor-main") }
                provide<Db>("replica") { Db("ktor-replica") }
            }
        },
        lookup = { getKoin().get<Db>().id + " " + getKoin().get<Db>(named("replica")).id },
        expected = "ktor-main ktor-replica",
    )

    @Test(timeout = 30_000)
    fun `Koin does not take an unnamed Ktor dependency for a named one`() = bridge(
        ktorToKoin = false,
        ktor = { dependencies { provide<Db> { Db("ktor-main") } } },
        lookup = { getKoin().get<Db>(named("replica")).id },
        expected = NOT_IN_KOIN,
    )

    @Test(timeout = 30_000)
    fun `both directions - named dependencies are found from the other side`() = bridge(
        koin = module { single(named("primary")) { Db("koin-primary") } },
        ktor = { dependencies { provide<Db>("replica") { Db("ktor-replica") } } },
        lookup = { getKoin().get<Db>(named("replica")).id + " " + dependencies.resolve<Db>("primary").id },
        expected = "ktor-replica koin-primary",
    )

    @Test(timeout = 30_000)
    fun `both directions - an unknown name does not give the unnamed Koin definition`() = bridge(
        koin = module { single { Db("koin-main") } },
        lookup = { getKoin().get<Db>(named("replica")).id },
        expected = NOT_IN_KOIN,
    )

    @Test(timeout = 30_000)
    fun `both directions - Koin reports a type that is missing on both sides`() = bridge(
        lookup = { getKoin().get<Db>().id },
        expected = NOT_IN_KOIN,
    )

    @Test(timeout = 30_000)
    fun `both directions - Ktor reports a type that is missing on both sides`() = bridge(
        lookup = { dependencies.resolve<Db>().id },
        expected = NOT_IN_KTOR,
    )

    @Test(timeout = 30_000)
    fun `both directions - Ktor gets a Koin definition that depends on Ktor`() = bridge(
        koin = module { single { Repository(get(named("replica"))) } },
        ktor = { dependencies { provide<Db>("replica") { Db("ktor-replica") } } },
        lookup = { dependencies.resolve<Repository>().db.id },
        expected = "ktor-replica",
    )

    private fun bridge(
        ktorToKoin: Boolean = true,
        koin: Module = module { },
        ktor: Application.() -> Unit = {},
        lookup: suspend Application.() -> String,
        expected: String,
    ) = testApplication {
        application {
            install(Koin) {
                modules(koin)
                bridge {
                    koinToKtor()
                    if (ktorToKoin) ktorToKoin()
                }
            }
            ktor()
            val app = this
            routing {
                get("/lookup") {
                    call.respond(runCatching { app.lookup() }.getOrElse { it::class.simpleName.orEmpty() })
                }
            }
        }
        assertEquals(expected, client.get("/lookup").bodyAsText())
    }
}
