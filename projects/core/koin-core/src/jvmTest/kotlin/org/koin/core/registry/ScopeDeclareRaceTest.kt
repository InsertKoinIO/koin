package org.koin.core.registry

import org.koin.core.definition.IndexKey
import org.koin.core.definition.indexKey
import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.koinApplication
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.fail

// #2470: two scopes of one qualifier declare the same type at once. The first is stopped while it registers a key, after
// the lookup that missed it and before the write. The second then runs to its end, or waits for a lock the first holds.
// No fixed delay: reaching a timeout is always a failure.
class ScopeDeclareRaceTest {

    private interface Contract
    private class Declared : Contract

    private val session = named("session")
    private val first = Declared()
    private val second = Declared()

    @Test
    fun a_value_declared_while_another_scope_registers_its_type_is_kept() {
        val race = declareWhileRegistering(Declared::class, { declare(first) }, { declare(second) })

        assertSame(first, race.firstScope.getOrNull<Declared>(), "the first scope lost its value")
        assertSame(second, race.secondScope.getOrNull<Declared>(), "the second scope lost its value")
    }

    // With holdInstance a lost value is not an error: the scope silently gets the instance of the other one.
    @Test
    fun a_held_value_declared_while_another_scope_registers_its_type_is_not_replaced_by_the_other_one() {
        val race = declareWhileRegistering(
            Declared::class,
            { declare(first, holdInstance = true) },
            { declare(second, holdInstance = true) },
        )

        assertSame(first, race.firstScope.getOrNull<Declared>(), "the first scope must keep its own value")
        assertSame(second, race.secondScope.getOrNull<Declared>(), "the second scope must keep its own value")
    }

    // The primary key is written before the secondary ones: finding the first is not enough to resolve the others.
    // Read in the declaring thread: once the first scope is released, the key is there and hides the failure.
    @Test
    fun a_secondary_type_resolves_right_after_a_declare_racing_its_registration() {
        val race = declareWhileRegistering(
            Contract::class,
            { declare(first, secondaryTypes = listOf(Contract::class)) },
            {
                declare(second, secondaryTypes = listOf(Contract::class))
                getOrNull<Contract>()
            },
        )

        assertSame(second, race.secondResult, "the second scope must resolve the secondary type it has just declared")
        assertSame(first, race.firstScope.getOrNull<Contract>(), "the first scope lost its value")
    }

    private class Race<T>(val firstScope: Scope, val secondScope: Scope, val secondResult: T)

    private fun <T> declareWhileRegistering(
        heldType: KClass<*>,
        declareFirst: Scope.() -> Unit,
        declareSecond: Scope.() -> T,
    ): Race<T> {
        val logger = HoldingLogger(indexKey(heldType, null, session))
        val koin = koinApplication { logger(logger) }.koin
        val firstScope = koin.createScope("first", session)
        val secondScope = koin.createScope("second", session)

        val registering = Background { firstScope.declareFirst() }
        logger.awaitHeld()
        val racing = Background { secondScope.declareSecond() }
        racing.awaitFinishedOrWaitingFor(registering)
        logger.release()

        registering.result("the first declare")
        return Race(firstScope, secondScope, racing.result("the second declare"))
    }

    // Koin logs a key at DEBUG after it looked it up and before it writes it: the first thread to log [key] stops there.
    // The line of a primary key also names its secondary types, hence the match on the start of the line.
    private class HoldingLogger(key: IndexKey) : Logger(Level.DEBUG) {
        private val line = "(+) index '$key' "
        private val armed = AtomicBoolean(true)
        private val held = CountDownLatch(1)
        private val released = CountDownLatch(1)

        override fun display(level: Level, msg: MESSAGE) {
            if (!msg.startsWith(line) || !armed.compareAndSet(true, false)) return
            held.countDown()
            if (!released.await(TIMEOUT_MILLIS * 2, TimeUnit.MILLISECONDS)) fail("never released")
        }

        fun awaitHeld() {
            if (!held.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) fail("the first declare never logged the key it registers")
        }

        fun release() = released.countDown()
    }

    private class Background<T>(body: () -> T) {
        private val outcome = AtomicReference<Result<T>>()
        private val thread = thread(isDaemon = true) { outcome.set(runCatching(body)) }

        // The owner of the lock, not only the BLOCKED state: a thread can also block briefly on an unrelated lock.
        fun awaitFinishedOrWaitingFor(owner: Background<*>) {
            val threads = ManagementFactory.getThreadMXBean()
            val deadline = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000L
            while (thread.isAlive && threads.getThreadInfo(thread.id)?.lockOwnerId != owner.thread.id) {
                if (System.nanoTime() > deadline) fail("the second declare neither finished nor waited for the first, its thread is ${thread.state}")
                Thread.sleep(1)
            }
        }

        fun result(what: String): T {
            thread.join(TIMEOUT_MILLIS)
            return (outcome.get() ?: fail("$what did not finish, its thread is ${thread.state}")).getOrThrow()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
