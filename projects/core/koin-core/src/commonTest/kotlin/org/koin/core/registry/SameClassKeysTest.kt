package org.koin.core.registry

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.KoinDefinition
import org.koin.core.definition.indexKey
import org.koin.core.module.dsl.named
import org.koin.core.module.dsl.withOptions
import org.koin.core.qualifier.named
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

// Past 32 records a module finds a key through a hash table: one class under many qualifiers or scopes must still keep one record per key.
@OptIn(KoinInternalApi::class)
class SameClassKeysTest {

    private class Mark(val name: String)
    private interface Plugin
    private class Contributor(val name: String) : Plugin

    @Test
    fun one_class_in_many_scopes_declared_twice_keeps_one_record_per_scope() {
        val module = module {
            repeat(40) { id -> scope(named("s$id")) { scoped { Mark("first $id") } } }
            repeat(40) { id -> scope(named("s$id")) { scoped { Mark("last $id") } } }
        }

        assertEquals(40, module.records.count)
        val koin = koinApplication { modules(module) }.koin
        assertEquals("last 7", koin.createScope("id", named("s7")).get<Mark>().name)
    }

    @Test
    fun qualifiers_with_equal_string_hashes_stay_two_keys() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val module = module {
            repeat(38) { id -> single(named("q$id")) { Mark("q$id") } }
            single(named("Aa")) { Mark("Aa first") }
            single(named("BB")) { Mark("BB") }
            single(named("Aa")) { Mark("Aa last") }
        }

        assertEquals(40, module.records.count)
        val koin = koinApplication { modules(module) }.koin
        assertEquals("Aa last", koin.get<Mark>(named("Aa")).name)
        assertEquals("BB", koin.get<Mark>(named("BB")).name)
        assertEquals(40, koin.getAll<Mark>().map { it.name }.toSet().size)
    }

    @Test
    fun records_keep_their_order_and_last_definition_across_table_growth_and_whole_keys() {
        val winners = HashMap<Int, KoinDefinition<Mark>>()
        val module = module {
            repeat(65) { id -> single(named("q$id")) { Mark("first $id") } }
            for (id in listOf(0, 32, 64)) winners[id] = single(named("q$id")) { Mark("last $id") }
            single(named("a:b")) { Mark("colon") }
            winners[33] = single(named("q33")) { Mark("last 33") }
        }

        assertEquals(66, module.records.count)
        for ((id, winner) in winners) assertSame(winner.factory, module.records.factory(id))
        assertEquals("colon", koinApplication { modules(module) }.koin.get<Mark>(named("a:b")).name)

        val mappings = module.mappings
        assertEquals(66, mappings.size)
        assertSame(winners.getValue(32).factory, mappings[indexKey(Mark::class, named("q32"), rootScopeQualifier)])

        val koin = koinApplication { modules(module) }.koin
        assertEquals("last 33", koin.get<Mark>(named("q33")).name)
        assertEquals("first 1", koin.get<Mark>(named("q1")).name)
        koin.unloadModules(listOf(module))
        assertNull(koin.getOrNull<Mark>(named("q33")))
    }

    @Test
    fun getAll_returns_each_definition_of_one_class_once() {
        val koin = koinApplication {
            modules(module {
                repeat(40) { id -> single(named("c$id")) { Contributor("c$id") } bind Plugin::class }
                single(named("Aa")) { Contributor("Aa") } bind Plugin::class
                single(named("BB")) { Contributor("BB") } bind Plugin::class
                single(named("a:b")) { Contributor("a:b") } bind Plugin::class
                // Indexed under typed keys first, then under whole keys once its qualifier holds a ':'.
                single(named("typed")) { Contributor("typed then whole") } bind Plugin::class withOptions { named("x:y") }
            })
        }.koin

        val names = koin.getAll<Plugin>().map { (it as Contributor).name }

        assertEquals(44, names.size)
        assertEquals(44, names.toSet().size)
        assertEquals(44, koin.getAll<Contributor>().size)
    }
}
