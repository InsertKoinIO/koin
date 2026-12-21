package org.koin.core.instance

import org.koin.Simple
import org.koin.core.Koin
import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

// A module unload, or the close of Koin, racing the first creation of one of its singles. The unload
// must wait for the creation to finish, then close the instance that was created: no internal
// exception for the caller, and no instance left behind that onClose never saw.
//
// One window stays open on purpose: the factory stays registered until its drop is done, so that
// onClose still sees its own definition. A lookup that finds it after the drop but before it is
// unlinked creates a new instance that nothing closes. That window is not covered here.
class SingleInstanceUnloadRaceTest {

    @Test
    fun unload_during_first_creation_closes_the_created_instance() {
        closeDuringFirstCreation(
            close = { koin, loaded -> koin.unloadModules(listOf(loaded)) },
            afterwards = { koin ->
                assertNull(koin.getOrNull<Simple.ComponentA>(), "the unloaded definition must be gone")
            },
        )
    }

    @Test
    fun close_during_first_creation_closes_the_created_instance() {
        closeDuringFirstCreation(close = { koin, _ -> koin.close() })
    }

    private fun closeDuringFirstCreation(
        close: (Koin, Module) -> Unit,
        afterwards: (Koin) -> Unit = {},
    ) {
        val creationStarted = CountDownLatch(1)
        val allowCreation = CountDownLatch(1)
        val closed = CopyOnWriteArrayList<Simple.ComponentA?>()
        val loaded = module {
            single {
                creationStarted.countDown()
                awaitOrFail(allowCreation, "creation was never released")
                Simple.ComponentA()
            } onClose { closed.add(it) }
        }
        val logger = CollectingLogger()
        val koin = koinApplication { logger(logger); modules(loaded) }.koin

        val resolved = AtomicReference<Simple.ComponentA?>()
        val readerError = AtomicReference<Throwable>()
        val reader = thread(isDaemon = true) {
            try {
                resolved.set(koin.getOrNull<Simple.ComponentA>())
            } catch (e: Throwable) {
                readerError.set(e)
            }
        }
        awaitOrFail(creationStarted, "creation never started")

        val unloadError = AtomicReference<Throwable>()
        val unloader = thread(isDaemon = true) {
            try {
                close(koin, loaded)
            } catch (e: Throwable) {
                unloadError.set(e)
            }
        }
        // Fixed: the closing thread waits on the factory, held by the creating thread. Unfixed: it drops
        // right away and finishes while the instance is still being created.
        awaitBlockedOrTerminated(unloader)

        allowCreation.countDown()
        reader.join(JOIN_TIMEOUT_MILLIS)
        unloader.join(JOIN_TIMEOUT_MILLIS)

        readerError.get()?.let { throw AssertionError("lookup failed", it) }
        unloadError.get()?.let { throw AssertionError("close failed", it) }
        val instance = assertNotNull(resolved.get(), "the lookup that created the single must get it")
        assertEquals(1, closed.size, "onClose must run exactly once, saw $closed")
        assertSame(instance, closed.single(), "onClose must receive the instance that was created")
        // Logged by the closing thread before it blocks, so it is there once the thread is blocked.
        val waiting = logger.messages.filter { "waiting" in it }
        assertEquals(1, waiting.size, "closing must say once that it waits for the creation, saw ${logger.messages}")
        assertTrue("ComponentA" in waiting.single(), "the message must name the definition: ${waiting.single()}")
        afterwards(koin)
    }

    private class CollectingLogger : Logger(Level.WARNING) {
        val messages = CopyOnWriteArrayList<String>()

        override fun display(level: Level, msg: MESSAGE) {
            messages += msg
        }
    }

    private fun awaitOrFail(latch: CountDownLatch, message: String) {
        if (!latch.await(JOIN_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) fail(message)
    }

    private fun awaitBlockedOrTerminated(target: Thread) {
        val deadline = System.nanoTime() + JOIN_TIMEOUT_MILLIS * 1_000_000L
        while (target.state != Thread.State.BLOCKED && target.state != Thread.State.TERMINATED) {
            if (System.nanoTime() > deadline) fail("closing neither blocked nor finished, state ${target.state}")
            Thread.onSpinWait()
        }
    }

    private companion object {
        const val JOIN_TIMEOUT_MILLIS = 5_000L
    }
}
