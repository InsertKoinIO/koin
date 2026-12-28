package org.koin.core

import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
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

    private val parentScope = named("parent")
    private val childScope = named("child")
    private val threads = ManagementFactory.getThreadMXBean()
    private val closer = AtomicReference<Thread>()

    @Test
    fun a_successful_creation_does_not_deadlock_with_the_close_of_the_linked_scope() = assertNoDeadlock(
        inParentFactory = {
            closeAndWaitUntilItNeedsOurLock(this)
            Component()
        },
        inChildCreation = { get<Component> { parametersOf("parameter") } },
    )

    @Test
    fun resolving_with_parameters_does_not_deadlock_with_the_close_of_the_linked_scope() = assertNoDeadlock(
        inParentFactory = { Component() },
        inChildCreation = {
            closeAndWaitUntilItNeedsOurLock(getScope("parent"))
            get<Component> { parametersOf("parameter") }
        },
    )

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

        val closing = assertNotNull(closer.get(), "close() was never started")
        closing.join(TIMEOUT_MILLIS)
        assertFalse(closing.isAlive, "close() did not return")
        assertTrue(parent.closed)
    }

    /** Starts close() on another thread and returns once it waits for a lock held by the caller. */
    private fun closeAndWaitUntilItNeedsOurLock(scope: Scope) {
        val caller = Thread.currentThread().id
        val closing = thread(isDaemon = true, name = "closer") { scope.close() }
        closer.set(closing)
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
