package org.koin.core.registry

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.KoinDefinition
import org.koin.core.definition.indexKey
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.qualifier.named
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.core.definition.Kind
import org.koin.core.definition._createDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

// A module holds one definition per key, the last one declared, at the place of the first: what its old LinkedHashMap did.
@OptIn(KoinInternalApi::class)
class DuplicateKeyInModuleTest {

    private class Mark(val name: String)
    private interface Plugin
    private class FirstPlugin : Plugin
    private class SecondPlugin : Plugin

    private fun qualifiersOf(records: IndexRecords): List<String> = (0 until records.count).map { records.qualifierKey(it) }

    @Test
    fun a_key_declared_twice_keeps_one_record_holding_the_last_definition() {
        lateinit var winner: KoinDefinition<Mark>
        val module = module {
            single { Mark("loser") }
            winner = single { Mark("winner") }
        }

        assertEquals(1, module.records.count)
        assertSame(winner.factory, module.records.factory(0))
        assertEquals("winner", koinApplication { modules(module) }.koin.get<Mark>().name)
    }

    @Test
    fun a_key_declared_twice_keeps_the_place_of_its_first_declaration() {
        val module = module {
            single(named("a")) { Mark("a1") }
            single(named("b")) { Mark("b") }
            single(named("a")) { Mark("a2") }
        }

        assertEquals(listOf("a", "b"), qualifiersOf(module.records))
        assertEquals("a2", koinApplication { modules(module) }.koin.get<Mark>(named("a")).name)
    }

    @Test
    fun a_type_bound_by_two_definitions_keeps_one_record_holding_the_last_one() {
        lateinit var second: KoinDefinition<SecondPlugin>
        val module = module {
            single { FirstPlugin() } bind Plugin::class
            second = single { SecondPlugin() }
            second bind Plugin::class
        }

        assertEquals(3, module.records.count)
        assertSame(second.factory, module.records.factory(1))
        assertEquals(SecondPlugin::class, koinApplication { modules(module) }.koin.get<Plugin>()::class)
    }

    @Test
    fun a_string_key_given_twice_keeps_one_record() {
        val key = indexKey(Mark::class, named("k"), rootScopeQualifier)
        val last = SingleInstanceFactory(_createDefinition(Kind.Singleton, named("k"), { Mark("last") }, scopeQualifier = rootScopeQualifier))
        val module = module { }
        module.saveMapping(key, SingleInstanceFactory(_createDefinition(Kind.Singleton, named("k"), { Mark("first") }, scopeQualifier = rootScopeQualifier)))
        module.saveMapping(key, last)

        assertEquals(1, module.records.count)
        assertSame(last, module.records.factory(0))
    }

    @Test
    fun a_string_key_naming_a_declared_definition_replaces_it_in_place() {
        val key = indexKey(Mark::class, null, rootScopeQualifier)
        val replacing = SingleInstanceFactory(_createDefinition(Kind.Singleton, null, { Mark("string key") }, scopeQualifier = rootScopeQualifier))
        val module = module {
            single { Mark("typed") }
            single(named("other")) { Mark("other") }
        }
        module.saveMapping(key, replacing)

        assertEquals(2, module.records.count)
        assertSame(replacing, module.records.factory(0))
        assertEquals("string key", koinApplication { modules(module) }.koin.get<Mark>().name)
    }

    @Test
    fun a_large_module_keeps_one_record_per_key() {
        val module = module {
            repeat(200) { id -> single(named("m$id")) { Mark("first $id") } }
            repeat(200) { id -> single(named("m$id")) { Mark("last $id") } }
        }

        assertEquals(200, module.records.count)
        val koin = koinApplication { modules(module) }.koin
        assertEquals("last 0", koin.get<Mark>(named("m0")).name)
        assertEquals("last 199", koin.get<Mark>(named("m199")).name)
    }
}
