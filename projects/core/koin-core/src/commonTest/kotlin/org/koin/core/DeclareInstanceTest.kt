package org.koin.core

import org.koin.Simple
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.error.NoDefinitionFoundException
import org.koin.core.logger.Level
import org.koin.core.qualifier.named
import org.koin.dsl.binds
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import org.koin.mp.KoinPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.test.fail

class DeclareInstanceTest {

    private open class SecondaryComponent

    private class StatefulComponent : SecondaryComponent() {
        var state: Int = 0
    }

    @Test
    fun `can declare a single on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(emptyList())
        }.koin

        val a = Simple.ComponentA()

        koin.declare(a)

        assertEquals(a, koin.get<Simple.ComponentA>())
    }

    @Test
    fun `can't declare a single on the fly`() {
        val koin = koinApplication {
            printLogger(Level.DEBUG)
            modules(
                module {
                    single { Simple.ComponentA() }
                },
            )
        }.koin

        val a = Simple.ComponentA()

        try {
            koin.declare(a, allowOverride = false)
            fail()
        } catch (e: DefinitionOverrideException) {
            e.printStackTrace()
        }
    }

    @Test
    fun `can declare and override a single on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    single { Simple.MySingle(1) }
                },
            )
        }.koin

        val a = Simple.MySingle(2)

        koin.declare(a, allowOverride = true)
        assertEquals(2, koin.get<Simple.MySingle>().id)
    }

    @Test
    fun `can declare and override a single on the fly when override is set to false`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    single { Simple.MySingle(1) }
                },
            )
        }.koin

        val a = Simple.MySingle(2)

        try {
            koin.declare(a, allowOverride = false)
            fail()
        } catch (e: DefinitionOverrideException) {
            e.printStackTrace()
        }
    }

    @Test
    fun `can declare a single with qualifier on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    single { Simple.ComponentA() }
                },
            )
        }.koin

        val a = Simple.ComponentA()

        koin.declare(a, named("another_a"))

        assertEquals(a, koin.get<Simple.ComponentA>(named("another_a")))
        assertNotEquals(a, koin.get<Simple.ComponentA>())
    }

    @Test
    fun `can declare and override a single with qualifier on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    single { Simple.ComponentA() }
                    single(named("another_a")) { Simple.ComponentA() }
                },
            )
        }.koin

        val a = Simple.ComponentA()

        koin.declare(a, named("another_a"), allowOverride = true)

        assertEquals(a, koin.get<Simple.ComponentA>(named("another_a")))
        assertNotEquals(a, koin.get<Simple.ComponentA>())
    }

    @Test
    fun `can declare a single with secondary type on the fly`() {
        val koin = koinApplication {
            printLogger()
        }.koin

        val a = Simple.Component1()

        koin.declare(a, secondaryTypes = listOf(Simple.ComponentInterface1::class))

        assertEquals(a, koin.get<Simple.Component1>())
        assertEquals(a, koin.get<Simple.ComponentInterface1>())
    }

    @Test
    fun `can override a single on the fly`() {
        val koin = koinApplication {
            printLogger(Level.DEBUG)
            modules(emptyList())
        }.koin

        val a = Simple.Component1()
        val b = Simple.Component1()

        koin.declare(a)
        koin.declare(b, allowOverride = true)

        assertEquals(b, koin.get<Simple.Component1>())
    }

    @Test
    fun `can declare and override a single with secondary type on the fly`() {
        val koin = koinApplication {
            printLogger(Level.DEBUG)
            modules(emptyList())
        }.koin

        val a = Simple.Component1()
        val b = Simple.Component1()

        koin.declare(a, secondaryTypes = listOf(Simple.ComponentInterface1::class))
        koin.declare(b, secondaryTypes = listOf(Simple.ComponentInterface1::class), allowOverride = true)

        assertEquals(b, koin.get<Simple.Component1>())
        assertEquals(koin.get<Simple.Component1>(), koin.get<Simple.Component1>())
        assertEquals(b, koin.get<Simple.ComponentInterface1>())
    }

    @Test
    fun `can declare a scoped on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    scope(named("Session")) {
                        scoped { Simple.ComponentB(get()) }
                    }
                },
            )
        }.koin

        val a = Simple.ComponentA()

        val session1 = koin.createScope("session1", named("Session"))

        session1.declare(a)
        assertEquals(a, session1.get<Simple.ComponentA>())
        assertEquals(a, session1.get<Simple.ComponentB>().a)
    }

    @Test
    fun `can declare a scoped on the fly with primary type`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    scope(named("Session")) {
                        scoped { B() }
                    }
                },
            )
        }.koin

        val a = Simple.Component2()

        val session1 = koin.createScope("session1", named("Session"))

        session1.declare<Simple.ComponentInterface1>(a, named("another_a"))
        assertEquals(a, session1.get<Simple.ComponentInterface1>(named("another_a")))
    }

    @Test
    fun `can't declare a scoped-single on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    scope(named("Session")) {
                        scoped { B() }
                    }
                },
            )
        }.koin

        val a = Simple.ComponentA()

        val session1 = koin.createScope("session1", named("Session"))
        session1.declare(a)

        try {
            koin.get<Simple.ComponentA>()
            fail()
        } catch (e: NoDefinitionFoundException) {
            e.printStackTrace()
        }
    }

    @Test
    fun `error message shows scope chain on resolution failure`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    scope(named("MyScope")) {
                    }
                },
            )
        }.koin

        val scope = koin.createScope("myId", named("MyScope"))

        try {
            scope.get<Simple.ComponentA>()
            fail("Should throw NoDefinitionFoundException")
        } catch (e: NoDefinitionFoundException) {
            println(e)
            val msg = e.message!!
            assertTrue(msg.contains("myId"), "Error should contain scope id, got: $msg")
            assertTrue(msg.contains("_root_"), "Error should contain linked root scope, got: $msg")
            assertTrue(msg.contains("Searched scopes"), "Error should contain searched scopes, got: $msg")
        }
    }

    @Test
    fun `can declare a other scoped on the fly`() {
        val koin = koinApplication {
            printLogger()
            modules(
                module {
                    scope(named("Session")) {
                        scoped { B() }
                    }
                },
            )
        }.koin

        val a = Simple.ComponentA()

        val session1 = koin.createScope("session1", named("Session"))
        val session2 = koin.createScope("session2", named("Session"))
        session1.declare(a, allowOverride = false, holdInstance = true)

        session2.get<Simple.ComponentA>()
    }

    @Test
    fun `can declare and resolve from getOrCreateScope - issue 2379`() {
        val koin = koinApplication {
            printLogger(level = Level.DEBUG)
            modules(
                module {
                    scope(named("MyScope")) {
                        scoped { Simple.ComponentB(get()) }
                    }
                },
            )
        }.koin

        val scope = koin.getOrCreateScope("someId", named("MyScope"))
        scope.declare(Simple.ComponentA())

        // should resolve ComponentA from the scope where it was declared
        val a = scope.getOrNull<Simple.ComponentA>()
        assertTrue (a != null)

        // should resolve ComponentB which depends on ComponentA via get()
        val b = scope.get<Simple.ComponentB>()
        assertEquals(a, b.a)
    }

    @Test
    fun `declare override does not leak displaced factory state across koin restarts - issue 2412`() {
        val sharedModule = module {
            single { StatefulComponent() }
        }

        startKoin { printLogger(); modules(sharedModule) }
        val first = KoinPlatform.getKoin().get<StatefulComponent>()
        first.state = 999

        KoinPlatform.getKoin().declare(StatefulComponent())
        stopKoin()

        startKoin { printLogger(); modules(sharedModule) }
        val second = KoinPlatform.getKoin().get<StatefulComponent>()
        stopKoin()

        assertNotSame(first, second)
        assertEquals(0, second.state)
    }

    @Test
    fun `declare override of one binding keeps displaced factory live under its other bindings`() {
        var closed = 0
        val sharedModule = module {
            single<StatefulComponent> { StatefulComponent() } onClose { closed++ } binds arrayOf(SecondaryComponent::class)
        }

        val koin = startKoin { printLogger(); modules(sharedModule) }.koin
        try {
            val first = koin.get<StatefulComponent>()

            koin.declare<StatefulComponent>(StatefulComponent())

            // the secondary binding still resolves to the displaced, still-active factory
            val viaSecondary = koin.get<SecondaryComponent>()
            // resolves the displaced, still-live instance, not the declared replacement
            assertTrue(first === viaSecondary)
            assertEquals(0, closed)
        } finally {
            stopKoin()
        }
    }

    @Test
    fun `declare override of every binding drops displaced factory and fires onClose once`() {
        var closed = 0
        val sharedModule = module {
            single<StatefulComponent> { StatefulComponent() } onClose { closed++ } binds arrayOf(SecondaryComponent::class)
        }

        val koin = startKoin { printLogger(); modules(sharedModule) }.koin
        try {
            val first = koin.get<StatefulComponent>()

            koin.declare<StatefulComponent>(StatefulComponent())
            koin.declare<SecondaryComponent>(SecondaryComponent())

            // no mapping references the displaced factory anymore: dropped, onClose fired once
            assertEquals(1, closed)
            assertNotSame(first, koin.get<StatefulComponent>())
        } finally {
            stopKoin()
        }
    }

    @Test
    fun `avoid to start eager instances`() {
        var count = 0
       koinApplication {
            modules(
                module {
                    single(createdAtStart = true){
                        count++
                        Simple.ComponentA()
                    }
                },
            )
        }

        assertEquals(1,count)
        count = 0

        koinApplication(createEagerInstances = false) {
            modules(
                module {
                    single(createdAtStart = true){
                        count++
                        Simple.ComponentA()
                    }
                },
            )
        }
        assertEquals(0,count)
    }
}
