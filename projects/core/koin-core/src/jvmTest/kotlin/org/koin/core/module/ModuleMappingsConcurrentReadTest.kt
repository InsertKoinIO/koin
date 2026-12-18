package org.koin.core.module

import org.koin.Simple
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertSame

// A module's String-keyed mappings are built on first read: readers that race that first read
// must all get the one map the module keeps, or the edits made through the others are lost.
@OptIn(KoinInternalApi::class)
class ModuleMappingsConcurrentReadTest {

    @Test
    fun first_readers_of_mappings_get_the_same_map() {
        val readers = 4
        val modules = List(2_000) { module { repeat(40) { id -> single(named("q$id")) { Simple.MySingle(id) } } } }
        val seen = Array(readers) { arrayOfNulls<Any>(modules.size) }
        val start = CyclicBarrier(readers)

        val threads = List(readers) { reader ->
            thread {
                start.await()
                modules.forEachIndexed { index, module -> seen[reader][index] = module.mappings }
            }
        }
        threads.forEach { it.join() }

        modules.indices.forEach { index ->
            repeat(readers) { reader -> assertSame(seen[0][index], seen[reader][index], "module $index, reader $reader") }
        }
    }

    @Test
    fun first_readers_of_a_lazy_member_get_the_same_value() {
        assertOneValuePerModule { it.id }
        assertOneValuePerModule { it.scopes }
        assertOneValuePerModule { it.includedModules }
        assertOneValuePerModule { it.eagerInstances }
    }

    private fun assertOneValuePerModule(read: (Module) -> Any) {
        val readers = 4
        val modules = List(100_000) { Module() }
        val seen = Array(readers) { arrayOfNulls<Any>(modules.size) }
        val start = CyclicBarrier(readers)
        val threads = List(readers) { reader ->
            thread {
                start.await()
                modules.forEachIndexed { index, module -> seen[reader][index] = read(module) }
            }
        }
        threads.forEach { it.join() }

        modules.indices.forEach { index ->
            for (reader in 1 until readers) assertSame(seen[0][index], seen[reader][index], "module $index, reader $reader")
        }
    }
}
