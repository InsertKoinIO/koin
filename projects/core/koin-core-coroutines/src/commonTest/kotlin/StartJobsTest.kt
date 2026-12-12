package org.koin.test

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.awaitAllStartJobs
import org.koin.core.extension.coroutinesEngine
import org.koin.core.isAllStartedJobsDone
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Concurrent readers and waiters must not invalidate each other's view of startup.
 * @author curforever
 */
@OptIn(KoinInternalApi::class)
class StartJobsTest {
    @Test
    fun completing_a_wait_does_not_invalidate_a_reader() {
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val koin = koinApplication { coroutinesEngine(dispatcher) }.koin
            try {
                val engine = koin.coroutinesEngine
                repeat(2) { engine.launchStartJob { } }
                // Pause a readiness check between the two entries.
                val reader = engine.startJobs.iterator()
                reader.next()
                koin.awaitAllStartJobs()
                assertTrue(reader.next().isCompleted)
                assertTrue(engine.startJobs.isEmpty())
            } finally {
                koin.close()
            }
        }
    }

    @Test
    fun concurrent_waiters_retain_jobs_registered_while_waiting() {
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val koin = koinApplication { coroutinesEngine(dispatcher) }.koin
            try {
                val engine = koin.coroutinesEngine
                val first = CompletableDeferred<Unit>()
                val second = CompletableDeferred<Unit>()
                engine.launchStartJob { first.await() }
                val waiters = List(2) {
                    async(start = CoroutineStart.UNDISPATCHED) { koin.awaitAllStartJobs() }
                }
                assertTrue(waiters.all { it.isActive })
                engine.launchStartJob { second.await() }
                first.complete(Unit)
                waiters.forEach { it.await() }

                assertFalse(koin.isAllStartedJobsDone())
                val last = async(start = CoroutineStart.UNDISPATCHED) { koin.awaitAllStartJobs() }
                assertTrue(last.isActive)
                second.complete(Unit)
                last.await()
                assertTrue(koin.isAllStartedJobsDone())
                assertTrue(engine.startJobs.isEmpty())
            } finally {
                koin.close()
            }
        }
    }

    @Test
    fun cancelling_a_waiter_does_not_consume_the_jobs() {
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val koin = koinApplication { coroutinesEngine(dispatcher) }.koin
            try {
                val gate = CompletableDeferred<Unit>()
                koin.coroutinesEngine.launchStartJob { gate.await() }
                val waiter = async(start = CoroutineStart.UNDISPATCHED) { koin.awaitAllStartJobs() }
                waiter.cancelAndJoin()
                assertEquals(1, koin.coroutinesEngine.startJobs.size)
                assertFalse(koin.isAllStartedJobsDone())
                gate.complete(Unit)
                koin.awaitAllStartJobs()
                assertTrue(koin.isAllStartedJobsDone())
            } finally {
                koin.close()
            }
        }
    }
}
