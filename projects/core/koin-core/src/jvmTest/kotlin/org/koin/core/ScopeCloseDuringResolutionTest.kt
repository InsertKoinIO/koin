package org.koin.core

import org.koin.core.error.InstanceCreationException
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A scope closed by one thread while another one resolves through it, with parameters.
 *
 * close() holds the lock of the scope while it takes the lock of every scoped definition. A thread
 * creating a scoped instance must therefore never wait for the lock of the closing scope.
 *
 * Threads are daemons and containers are never closed, so a deadlock fails the test without hanging
 * the suite.
 *
 * @author Romain Boisselle
 */
class ScopeCloseDuringResolutionTest {

    private class Component
    private class Holder
    private class Label(val value: String)

    private val parentScope = named("parent")
    private val childScope = named("child")
    private val otherScope = named("other")
    private val threads = ManagementFactory.getThreadMXBean()
    private val closer = AtomicReference<Thread>()
    private val closeFailure = AtomicReference<Throwable>()

    @Test
    fun a_successful_creation_does_not_deadlock_with_the_close_of_the_linked_scope() = assertNoDeadlock(
        inParentFactory = {
            closeAndWaitUntilItNeedsOurLock(this)
            Component()
        },
        inChildCreation = { get<Component> { parametersOf("parameter") } },
    )

    @Test
    fun a_failed_creation_does_not_deadlock_with_the_close_of_the_linked_scope() = assertNoDeadlock(
        inParentFactory = {
            closeAndWaitUntilItNeedsOurLock(this)
            error("creation failure")
        },
        inChildCreation = {
            assertFailsWith<InstanceCreationException> { get<Component> { parametersOf("parameter") } }
        },
    )

    @Test
    fun resolving_with_parameters_does_not_deadlock_with_the_close_of_the_linked_scope() = assertNoDeadlock(
        inParentFactory = { Component() },
        inChildCreation = {
            closeAndWaitUntilItNeedsOurLock(getScope("parent"))
            get<Component> { parametersOf("parameter") }
        },
    )

    @Test
    fun closing_a_linked_scope_from_another_thread_keeps_the_running_parameters() {
        var seen: String? = null
        var returnedDuringResolution = false
        val koin = koinApplication {
            modules(
                module {
                    single { Label("definition") }
                    scope(parentScope) {
                        factory<Component> {
                            val closing = startClosing(this)
                            closing.join(TIMEOUT_MILLIS)
                            returnedDuringResolution = !closing.isAlive
                            // "other" has no parameter of its own: it reads the running ones through the link
                            seen = getScope("other").get<Label>().value
                            Component()
                        }
                    }
                    scope(childScope) {}
                    scope(otherScope) {}
                },
            )
        }.koin
        val parent = koin.createScope("parent", parentScope)
        koin.createScope("other", otherScope).linkTo(parent)
        val child = koin.createScope("child", childScope)
        child.linkTo(parent)

        child.get<Component> { parametersOf(Label("parameter")) }

        assertTrue(returnedDuringResolution, "close() did not return during the resolution")
        assertClosed(parent)
        assertEquals("parameter", seen)
    }

    /**
     * Creates a scoped instance of a child scope on another thread. [inChildCreation] runs while that
     * thread holds the lock of the scoped definition; [inParentFactory] is the body of a factory of the
     * linked parent.
     */
    private fun assertNoDeadlock(
        inParentFactory: Scope.() -> Component,
        inChildCreation: Scope.() -> Unit,
    ) {
        val koin = koinApplication {
            modules(
                module {
                    scope(parentScope) {
                        factory { inParentFactory() }
                    }
                    scope(childScope) {
                        scoped {
                            inChildCreation()
                            Holder()
                        }
                    }
                },
            )
        }.koin
        val parent = koin.createScope("parent", parentScope)
        val child = koin.createScope("child", childScope)
        child.linkTo(parent)

        runUnlessDeadlocked { child.get<Holder>() }

        assertClosed(parent)
    }

    private fun startClosing(scope: Scope): Thread =
        thread(isDaemon = true, name = "closer") {
            try {
                scope.close()
            } catch (e: Throwable) {
                closeFailure.set(e)
            }
        }.also { closer.set(it) }

    private fun assertClosed(scope: Scope) {
        val closing = assertNotNull(closer.get(), "close() was never started")
        closing.join(TIMEOUT_MILLIS)
        assertFalse(closing.isAlive, "close() did not return")
        closeFailure.get()?.let { throw AssertionError("close() failed", it) }
        assertTrue(scope.closed)
    }

    /** Starts close() on another thread and returns once it waits for a lock held by the caller. */
    private fun closeAndWaitUntilItNeedsOurLock(scope: Scope) {
        val caller = Thread.currentThread().id
        val closing = startClosing(scope)
        val deadline = deadline()
        while (threads.getThreadInfo(closing.id)?.lockOwnerId != caller) {
            if (System.nanoTime() > deadline) fail("close() never waited for the creating thread")
            Thread.sleep(1)
        }
    }

    private fun runUnlessDeadlocked(block: () -> Unit) {
        val failure = AtomicReference<Throwable>()
        val creator = thread(isDaemon = true, name = "creator") {
            try {
                block()
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        val deadline = deadline()
        while (creator.isAlive) {
            if (threads.findDeadlockedThreads()?.contains(creator.id) == true) fail("deadlock between close() and the resolution")
            if (System.nanoTime() > deadline) fail("the creating thread did not finish")
            creator.join(10)
        }
        failure.get()?.let { throw AssertionError("the creating thread failed", it) }
    }

    private fun deadline() = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
