package org.koin.core.registry

import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// The index is replaced by a sized copy before a load that outgrows it. The JVM is the one target whose map
// can be sized, so the replacement itself is only visible here.
@OptIn(KoinInternalApi::class)
class IndexSizingJvmTest {

    class Early
    class Other

    private fun privateField(koin: Koin, name: String): Any =
        readField(readField(koin.instanceRegistry, "index"), name)

    private fun readField(owner: Any, name: String): Any {
        val field = owner.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(owner)
    }

    private fun indexOf(koin: Koin): Any = privateField(koin, "classIndex")

    private fun capacityOf(koin: Koin): Int = privateField(koin, "indexCapacity") as Int

    private fun moduleOf(definitions: Int, prefix: String = "k") = module {
        repeat(definitions) { index -> single(named("$prefix$index")) { Other() } }
    }

    @Test
    fun a_first_load_of_forty_keys_sizes_the_index_for_them() {
        val koin = koinApplication { }.koin
        val before = indexOf(koin)

        koin.loadModules(listOf(moduleOf(40)))

        assertNotSame(before, indexOf(koin), "the index kept its default size for a first load of 40 keys")
        assertEquals(40, capacityOf(koin))
    }

    @Test
    fun a_load_that_dwarfs_the_index_sizes_it_when_the_registry_already_holds_a_definition() {
        val koin = koinApplication { modules(module { single { Early() } }) }.koin
        val before = indexOf(koin)

        koin.loadModules(listOf(moduleOf(40)))

        assertNotSame(before, indexOf(koin), "the index kept its default size for a load of 40 keys")
        assertEquals(41, capacityOf(koin), "sized for the definition held and the 40 coming")
    }

    @Test
    fun a_load_smaller_than_the_index_leaves_it_in_place() {
        val koin = koinApplication { modules(moduleOf(40)) }.koin
        val before = indexOf(koin)

        koin.loadModules(listOf(moduleOf(20, prefix = "later")))

        assertSame(before, indexOf(koin))
    }

    @Test
    fun a_load_under_the_default_capacity_leaves_the_index_in_place() {
        val koin = koinApplication { modules(module { single { Early() } }) }.koin
        val before = indexOf(koin)

        koin.loadModules(listOf(moduleOf(5)))

        assertSame(before, indexOf(koin))
        assertEquals(0, capacityOf(koin))
    }

    @Test
    fun loading_again_a_module_that_was_unloaded_keeps_the_sized_index() {
        val koin = koinApplication { modules(moduleOf(4, prefix = "early")) }.koin
        val churned = moduleOf(14)
        koin.loadModules(listOf(churned))
        val sized = indexOf(koin)

        repeat(3) {
            koin.unloadModules(listOf(churned))
            koin.loadModules(listOf(churned))
        }

        assertSame(sized, indexOf(koin), "the index was copied again although it already had room")
        assertEquals(18, koin.instanceRegistry.size())
    }

    @Test
    fun readers_never_miss_an_earlier_definition_while_larger_loads_replace_the_index() {
        val failure = AtomicReference<String>()
        val readsDuringLoads = AtomicLong()
        repeat(ROUNDS) { round ->
            val koin = koinApplication { modules(earlyClasses()) }.koin
            val stop = AtomicBoolean(false)
            val loading = AtomicBoolean(false)
            val reading = CountDownLatch(READERS)
            val readers = List(READERS) {
                thread(isDaemon = true) {
                    reading.countDown()
                    while (!stop.get()) {
                        val missing = EARLY_TYPES.firstOrNull { koin.getOrNull<Any>(it) == null }
                        if (missing != null) failure.compareAndSet(null, "round $round: no definition found for $missing")
                        if (loading.get()) readsDuringLoads.incrementAndGet()
                    }
                }
            }
            try {
                reading.await()
                loading.set(true)
                var size = 16
                repeat(GROWTHS) { growth ->
                    koin.loadModules(listOf(moduleOf(size, prefix = "g$growth-")))
                    size *= 3
                }
            } finally {
                stop.set(true)
                readers.forEach { it.join() }
            }
        }
        assertNull(failure.get())
        assertTrue(readsDuringLoads.get() > ROUNDS, "readers hardly ran while the index was replaced: ${readsDuringLoads.get()} passes")
    }

    @Test
    fun writers_replacing_the_index_at_the_same_time_lose_no_definition() {
        repeat(ROUNDS) { round ->
            val koin = koinApplication { }.koin
            val start = CountDownLatch(1)
            val failure = AtomicReference<Throwable>()
            val writers = List(WRITERS) { writer ->
                thread(isDaemon = true) {
                    try {
                        start.await()
                        var size = 16
                        repeat(GROWTHS) { growth ->
                            koin.loadModules(listOf(moduleOf(size, prefix = "w$writer-g$growth-")))
                            size *= 3
                        }
                    } catch (error: Throwable) {
                        failure.compareAndSet(null, error)
                    }
                }
            }
            start.countDown()
            writers.forEach { it.join() }

            assertNull(failure.get(), "round $round")
            val lost = (0 until WRITERS).flatMap { writer ->
                var size = 16
                (0 until GROWTHS).flatMap { growth ->
                    val names = (0 until size).map { "w$writer-g$growth-$it" }
                    size *= 3
                    names
                }
            }.filter { name -> koin.getOrNull<Other>(named(name)) == null }
            assertEquals(emptyList(), lost.take(5), "round $round: ${lost.size} definitions are registered but cannot be resolved")
        }
    }

    class C01; class C02; class C03; class C04; class C05; class C06
    class C07; class C08; class C09; class C10; class C11; class C12

    private fun earlyClasses() = module {
        single { C01() }; single { C02() }; single { C03() }; single { C04() }; single { C05() }; single { C06() }
        single { C07() }; single { C08() }; single { C09() }; single { C10() }; single { C11() }; single { C12() }
    }

    private companion object {
        const val ROUNDS = 200
        const val READERS = 3
        const val WRITERS = 4
        const val GROWTHS = 4
        val EARLY_TYPES = listOf(
            C01::class, C02::class, C03::class, C04::class, C05::class, C06::class,
            C07::class, C08::class, C09::class, C10::class, C11::class, C12::class,
        )
    }
}
