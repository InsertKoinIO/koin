package org.koin.core.registry

import org.koin.Simple
import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

// Readers take no lock: an iteration or a lookup running beside loads, overrides and unloads must
// keep seeing every definition that is never touched, and writers must not lose each other's entries.
@OptIn(KoinInternalApi::class)
class RegistryConcurrentWritesTest {

    interface Stable
    class StableA : Stable
    class StableB : Stable
    class StableC : Stable
    class Churned

    @Test
    fun readers_keep_seeing_untouched_definitions_while_modules_are_loaded_and_unloaded() {
        val stable = module {
            single { StableA() } bind Stable::class
            single(named("b")) { StableB() }
            single(named("c")) { StableC() }
        }
        val koin = koinApplication { modules(stable) }.koin
        val stop = AtomicBoolean(false)
        val readerError = AtomicReference<Throwable>()

        val readers = List(READERS) {
            thread {
                try {
                    while (!stop.get()) {
                        val all = koin.getAll<Stable>()
                        check(all.size == 1 && all[0] is StableA) { "getAll lost a definition that was never unloaded: $all" }
                        val types = koin.instanceRegistry.instances.values.map { it.beanDefinition.primaryType }
                        check(types.containsAll(listOf(StableA::class, StableB::class, StableC::class))) { "instances lost a stable definition: $types" }
                        checkNotNull(koin.getOrNull<StableB>(named("b"))) { "lookup lost a stable definition" }
                        checkNotNull(koin.getOrNull<StableC>(named("c"))) { "lookup lost a stable definition" }
                    }
                } catch (e: Throwable) {
                    readerError.compareAndSet(null, e)
                }
            }
        }

        val deadline = System.nanoTime() + WRITE_NANOS
        var rounds = 0
        while (System.nanoTime() < deadline && readerError.get() == null) {
            val churn = module {
                // Not a Stable: resolving a single while its module is unloaded is a race of its own
                single { Churned() } bind Any::class
                repeat(VARIANTS) { id -> single(named("v$id")) { Simple.MySingle(id) } }
            }
            koin.loadModules(listOf(churn))
            koin.loadModules(listOf(module { single(named("v3")) { Simple.MySingle(-1) } }))
            koin.unloadModules(listOf(churn))
            rounds++
        }
        stop.set(true)
        readers.forEach { it.join(JOIN_MILLIS) }

        readerError.get()?.let { throw AssertionError("a reader failed after $rounds rounds", it) }
        assertEquals(4, koin.instanceRegistry.size())
        assertNull(koin.getOrNull<Simple.MySingle>(named("v3")))
        assertNotNull(koin.getOrNull<Stable>())
    }

    @Test
    fun modules_loaded_from_several_threads_are_all_registered() {
        val koin = koinApplication { }.koin
        val start = CountDownLatch(1)
        val writerError = AtomicReference<Throwable>()

        val writers = List(WRITERS) { writer ->
            thread {
                try {
                    start.await()
                    repeat(MODULES_PER_WRITER) { index ->
                        koin.loadModules(listOf(module { single(named("w$writer-$index")) { Simple.MySingle(index) } bind Any::class }))
                    }
                } catch (e: Throwable) {
                    writerError.compareAndSet(null, e)
                }
            }
        }
        start.countDown()
        writers.forEach { it.join(JOIN_MILLIS) }

        writerError.get()?.let { throw AssertionError("a writer failed", it) }
        assertEquals(WRITERS * MODULES_PER_WRITER * 2, koin.instanceRegistry.size())
        assertEquals(WRITERS * MODULES_PER_WRITER * 2, koin.instanceRegistry.instances.values.size)
        repeat(WRITERS) { writer ->
            repeat(MODULES_PER_WRITER) { index -> assertEquals(index, koin.get<Simple.MySingle>(named("w$writer-$index")).id) }
        }
    }

    private fun runTogether(vararg actions: () -> Unit) {
        val start = CountDownLatch(1)
        val error = AtomicReference<Throwable>()
        val threads = actions.map { action ->
            thread {
                try {
                    start.await()
                    action()
                } catch (e: Throwable) {
                    error.compareAndSet(null, e)
                }
            }
        }
        start.countDown()
        threads.forEach { it.join(JOIN_MILLIS) }
        error.get()?.let { throw AssertionError("a thread failed", it) }
    }

    private fun repeatFor(nanos: Long, action: () -> Unit) {
        val deadline = System.nanoTime() + nanos
        while (System.nanoTime() < deadline) action()
    }

    private fun assertEveryListedKeyIsFound(koin: Koin) {
        val instances = koin.instanceRegistry.instances
        assertEquals(koin.instanceRegistry.size(), instances.entries.count())
        instances.forEach { (key, factory) -> assertSame(factory, instances[key], "key '$key'") }
    }

    @Test
    fun readers_never_get_a_definition_of_a_refused_module() {
        class Guarded(val accepted: Boolean)
        class AfterRefusal

        val koin = koinApplication { modules(module { single { Guarded(true) } }) }.koin
        val stop = AtomicBoolean(false)
        val refusedReads = AtomicInteger()
        val readers = List(READERS) {
            thread {
                while (!stop.get()) {
                    if (!koin.get<Guarded>().accepted || koin.getOrNull<AfterRefusal>() != null) refusedReads.incrementAndGet()
                }
            }
        }

        repeatFor(RACE_NANOS) {
            val refused = module {
                single { Guarded(false) }
                single { AfterRefusal() }
                repeat(VARIANTS) { id -> single(named("v$id")) { Simple.MySingle(id) } }
            }
            assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(refused), allowOverride = false) }
        }
        stop.set(true)
        readers.forEach { it.join(JOIN_MILLIS) }

        assertEquals(0, refusedReads.get())
        assertEquals(1, koin.instanceRegistry.size())
    }

    @Test
    fun definitions_declared_while_modules_load_are_all_registered() {
        repeatFor(RACE_NANOS) {
            val koin = koinApplication { }.koin
            fun declareAll(writer: Int) = repeat(DEFINITIONS_PER_WRITER) { id -> koin.declare(Simple.MySingle(id), named("d$writer-$id")) }
            fun loadAll(writer: Int) = repeat(DEFINITIONS_PER_WRITER) { id ->
                koin.loadModules(listOf(module { single(named("m$writer-$id")) { Simple.MySingle(id) } }))
            }

            runTogether({ declareAll(0) }, { declareAll(1) }, { loadAll(0) }, { loadAll(1) })

            assertEquals(4 * DEFINITIONS_PER_WRITER, koin.instanceRegistry.size())
            assertEveryListedKeyIsFound(koin)
        }
    }

    @Test
    fun closing_koin_while_modules_load_and_unload_leaves_a_consistent_registry() {
        fun variants(writer: Int) = module { repeat(VARIANTS) { id -> single(named("w$writer-$id")) { Simple.MySingle(id) } bind Any::class } }
        fun largeModule(writer: Int) = module {
            repeat(40) { id -> single(named("large$writer-$id")) { Churned() } }
            single { Simple.ComponentA() }
            single { Simple.ComponentB(get()) }
            single { Simple.ComponentC(get()) }
        }

        repeatFor(WRITE_NANOS) {
            val koin = koinApplication { }.koin
            val churns = List(READERS) { writer ->
                {
                    repeat(6) {
                        val churn = variants(writer)
                        koin.loadModules(listOf(churn, largeModule(writer)))
                        koin.unloadModules(listOf(churn))
                    }
                }
            }
            runTogether(*churns.toTypedArray(), { repeat(4) { koin.close() } })
            assertEveryListedKeyIsFound(koin)

            koin.close()
            assertEquals(0, koin.instanceRegistry.size())
            koin.loadModules(listOf(variants(0)))
            assertEquals(2 * VARIANTS, koin.instanceRegistry.size())
            assertEveryListedKeyIsFound(koin)
        }
    }

    @Test
    fun a_single_and_a_scoped_instance_are_created_once_by_racing_threads() {
        repeatFor(RACE_NANOS) {
            val koin = koinApplication {
                modules(module { single { StableA() }; scope(named("s")) { scoped { StableB() } } })
            }.koin
            val scope = koin.createScope("id", named("s"))
            val singles = arrayOfNulls<Any>(WRITERS)
            val scoped = arrayOfNulls<Any>(WRITERS)

            runTogether(*Array(WRITERS) { index -> { singles[index] = koin.get<StableA>(); scoped[index] = scope.get<StableB>() } })

            assertEquals(1, singles.toSet().size)
            assertEquals(1, scoped.toSet().size)
        }
    }

    private companion object {
        const val READERS = 3
        const val WRITERS = 4
        const val MODULES_PER_WRITER = 500
        const val VARIANTS = 12
        const val DEFINITIONS_PER_WRITER = 40
        const val WRITE_NANOS = 2_000_000_000L
        const val RACE_NANOS = 1_000_000_000L
        const val JOIN_MILLIS = 10_000L
    }
}
