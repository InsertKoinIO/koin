package org.koin.core.instance

import org.koin.Simple
import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.context.loadKoinModules
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.context.unloadKoinModules
import org.koin.core.error.InstanceCreationException
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

// A module unload, or the close of Koin, landing while one of its singles is being created. The unload
// must not wait for the definition: it holds no lock the definition could need, and a UI thread can be
// the one unloading. The creating thread closes the instance once it is made, so onClose still sees it.
//
// Every test checks that the unload is over before it lets the definition go on: an unload that waits
// fails there, and never gets to a deadlock that would keep the GlobalContext lock for the next tests.
//
// One window stays open on purpose: the factory stays registered until its drop is done, so that
// onClose still sees its own definition. A lookup that finds it after the drop but before it is
// unlinked creates a new instance that nothing closes. That window is not covered here.
@OptIn(KoinInternalApi::class)
class SingleInstanceUnloadRaceTest {

    private val closed = CopyOnWriteArrayList<Any?>()

    @AfterTest
    fun after() = stopKoin()

    @Test
    fun unloading_does_not_wait_for_a_creation_and_the_instance_is_closed() {
        closeDuringCreation { koin, loaded -> koin.unloadModules(listOf(loaded)) }
    }

    @Test
    fun closing_koin_does_not_wait_for_a_creation_and_the_instance_is_closed() {
        closeDuringCreation { koin, _ -> koin.close() }
    }

    private fun closeDuringCreation(close: (Koin, Module) -> Unit) {
        val creation = Pause()
        val loaded = module { single { creation.hold(); Simple.ComponentA() } onClose { closed.add(it) } }
        val koin = koinApplication { modules(loaded) }.koin
        val lookup = Background { koin.getOrNull<Simple.ComponentA>() }
        creation.awaitHeld()

        Background { close(koin, loaded) }.result("closing while the definition runs")
        assertEquals(emptyList(), closed, "there is no instance to close yet")
        creation.release()

        val instance = assertNotNull(lookup.result("the lookup"), "the lookup that created the single must get it")
        assertEquals(listOf<Any?>(instance), closed, "onClose must run once, with the instance that was created")
        assertNull(koin.getOrNull<Simple.ComponentA>(), "the definition must be gone")
    }

    @Test
    fun a_lookup_waiting_for_the_creation_gets_its_instance() {
        val creation = Pause()
        val creations = AtomicInteger()
        val loaded = module {
            single { creations.incrementAndGet(); creation.hold(); Simple.ComponentA() } onClose { closed.add(it) }
        }
        val koin = koinApplication { modules(loaded) }.koin
        val creating = Background { koin.get<Simple.ComponentA>() }
        creation.awaitHeld()
        val waiting = Background { koin.get<Simple.ComponentA>() }
        waiting.awaitBlockedOnTheFactory()

        Background { koin.unloadModules(listOf(loaded)) }.result("unloading while the definition runs")
        creation.release()

        val instance = creating.result("the lookup that creates")
        assertSame(instance, waiting.result("the lookup that waits"), "one single, one instance")
        assertEquals(1, creations.get())
        assertEquals(listOf<Any?>(instance), closed)
    }

    // The factory belongs to the module: a Koin started again with it finds the creation of the closed one.
    @Test
    fun a_new_koin_does_not_get_the_instance_of_the_closed_one() {
        val creation = Pause()
        val shared = module { single { creation.hold(); Simple.ComponentA() } onClose { closed.add(it) } }
        val first = koinApplication { modules(shared) }.koin
        val creating = Background { first.get<Simple.ComponentA>() }
        creation.awaitHeld()
        Background { first.close() }.result("closing while the definition runs")

        val second = koinApplication { modules(shared) }.koin
        val waiting = Background { second.get<Simple.ComponentA>() }
        waiting.awaitBlockedOnTheFactory()
        creation.release()

        val closedInstance = creating.result("the lookup that creates")
        val instance = waiting.result("the lookup in the new Koin")
        assertNotSame(closedInstance, instance)
        assertSame(instance, second.get<Simple.ComponentA>())
        assertEquals(listOf<Any?>(closedInstance), closed)
    }

    // GlobalContext holds its lock while it unloads or closes, and the definition needs that lock.
    @Test
    fun unloadKoinModules_does_not_deadlock_with_a_definition_that_loads_modules() {
        val creation = Pause()
        val loaded = module {
            single {
                creation.hold()
                loadKoinModules(module { single(named("late")) { Simple.MySingle(1) } })
                Simple.ComponentA()
            } onClose { closed.add(it) }
        }
        val koin = startKoin { modules(loaded) }.koin
        val lookup = Background { koin.get<Simple.ComponentA>() }
        creation.awaitHeld()

        Background { unloadKoinModules(loaded) }.result("unloadKoinModules() while the definition runs")
        creation.release()

        assertEquals(listOf<Any?>(lookup.result("the lookup")), closed)
        assertEquals(1, koin.get<Simple.MySingle>(named("late")).id)
    }

    @Test
    fun stopKoin_does_not_deadlock_with_a_definition_that_loads_modules() {
        val creation = Pause()
        val loaded = module { single { creation.hold(); loadKoinModules(module { }); Simple.ComponentA() } }
        val koin = startKoin { modules(loaded) }.koin
        val lookup = Background { koin.get<Simple.ComponentA>() }
        creation.awaitHeld()

        Background { stopKoin() }.result("stopKoin() while the definition runs")
        creation.release()

        assertFailsWith<InstanceCreationException>("there is no global Koin left to load into") { lookup.result("the lookup") }
    }

    @Test
    fun a_failing_onClose_fails_the_lookup_that_was_creating() {
        val creation = Pause()
        val loaded = module { single { creation.hold(); Simple.ComponentA() } onClose { throw CloseFailure() } }
        val koin = koinApplication { modules(loaded) }.koin
        val lookup = Background { koin.get<Simple.ComponentA>() }
        creation.awaitHeld()

        Background { koin.unloadModules(listOf(loaded)) }.result("unloading while the definition runs")
        creation.release()

        assertFailsWith<CloseFailure> { lookup.result("the lookup") }
    }

    @Test
    fun a_creation_that_fails_after_an_unload_closes_nothing_and_the_module_can_be_loaded_again() {
        val creation = Pause()
        var failing = true
        val loaded = module {
            single {
                creation.hold()
                if (failing) error("creation failed")
                Simple.ComponentA()
            } onClose { closed.add(it) }
        }
        val koin = koinApplication { modules(loaded) }.koin
        val lookup = Background { koin.get<Simple.ComponentA>() }
        creation.awaitHeld()

        Background { koin.unloadModules(listOf(loaded)) }.result("unloading while the definition runs")
        creation.release()
        assertFailsWith<InstanceCreationException> { lookup.result("the lookup") }
        assertEquals(emptyList(), closed)

        failing = false
        koin.loadModules(listOf(loaded))
        assertSame(koin.get<Simple.ComponentA>(), koin.get<Simple.ComponentA>(), "the unload must not outlive the creation it landed on")
    }

    // An unload drops the factory once per type it is registered under.
    @Test
    fun a_single_bound_to_two_types_is_closed_once() {
        val creation = Pause()
        val loaded = module { single { creation.hold(); Simple.Component1() } bind Simple.ComponentInterface1::class onClose { closed.add(it) } }
        val koin = koinApplication { modules(loaded) }.koin
        val lookup = Background { koin.get<Simple.ComponentInterface1>() }
        creation.awaitHeld()

        Background { koin.unloadModules(listOf(loaded)) }.result("unloading while the definition runs")
        creation.release()

        assertEquals(listOf<Any?>(lookup.result("the lookup")), closed)
        assertEquals(0, koin.instanceRegistry.size())
    }

    @Test
    fun an_unload_and_a_close_at_once_close_the_instance_once() {
        val closing = Pause()
        val loaded = module { single { Simple.ComponentA() } onClose { closed.add(it); closing.hold() } }
        val koin = koinApplication { modules(loaded) }.koin
        val instance = koin.get<Simple.ComponentA>()
        val unload = Background { koin.unloadModules(listOf(loaded)) }
        closing.awaitHeld()

        Background { koin.close() }.result("closing while another thread runs onClose")
        closing.release()
        unload.result("the unload")

        assertEquals(listOf<Any?>(instance), closed)
        assertEquals(0, koin.instanceRegistry.size())
    }

    // onClose also runs for a single never created. That unload closes nothing, so it must not keep another one from closing.
    @Test
    fun an_instance_made_while_an_unload_has_nothing_to_close_is_closed_by_the_next_one() {
        val closingNothing = Pause()
        val loaded = module { single { Simple.ComponentA() } onClose { if (it == null) closingNothing.hold() else closed.add(it) } }
        val koin = koinApplication { modules(loaded) }.koin
        val unload = Background { koin.unloadModules(listOf(loaded)) }
        closingNothing.awaitHeld()

        val instance = Background { koin.get<Simple.ComponentA>() }.result("the lookup")
        Background { koin.close() }.result("closing while another thread runs onClose")
        closingNothing.release()
        unload.result("the unload")

        assertEquals(listOf<Any?>(instance), closed)
    }

    private class CloseFailure : RuntimeException()

    // Holds the thread that runs a definition, or an onClose, until the test releases it.
    private class Pause {
        private val held = CountDownLatch(1)
        private val released = CountDownLatch(1)

        fun hold() {
            held.countDown()
            if (!released.await(TIMEOUT_MILLIS * 2, TimeUnit.MILLISECONDS)) fail("never released")
        }

        fun awaitHeld() {
            if (!held.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) fail("never held")
        }

        fun release() = released.countDown()
    }

    private class Background<T>(body: () -> T) {
        private val outcome = AtomicReference<Result<T>>()
        private val thread = thread(isDaemon = true) { outcome.set(runCatching(body)) }

        fun awaitBlockedOnTheFactory() {
            val deadline = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000L
            while (thread.state != Thread.State.BLOCKED || thread.stackTrace.firstOrNull()?.className != SingleInstanceFactory::class.java.name) {
                if (System.nanoTime() > deadline) fail("the lookup did not wait for the creation, its thread is ${thread.state}")
                Thread.onSpinWait()
            }
        }

        fun result(what: String): T {
            thread.join(TIMEOUT_MILLIS)
            return (outcome.get() ?: fail("$what did not finish, its thread is ${thread.state}")).getOrThrow()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 2_000L
    }
}
