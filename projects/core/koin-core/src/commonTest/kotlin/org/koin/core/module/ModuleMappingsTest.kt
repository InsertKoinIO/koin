package org.koin.core.module

import org.koin.Simple
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.BeanDefinition
import org.koin.core.definition.Kind
import org.koin.core.definition.indexKey
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.module.dsl.named
import org.koin.core.module.dsl.withOptions
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// Module.mappings is built from the module's index records on first read. It must hold the keys and
// order it always held, and stay the module's index for whoever keeps or changes it afterwards.
@OptIn(KoinInternalApi::class)
class ModuleMappingsTest {

    interface Service
    class ServiceImpl : Service

    private val root = koinApplication { }.koin.scopeRegistry.rootScope.scopeQualifier

    private fun componentAFactory() =
        SingleInstanceFactory(BeanDefinition(root, Simple.ComponentA::class, null, { Simple.ComponentA() }, Kind.Singleton))

    @Test
    fun mappings_hold_one_key_per_declared_type_in_declaration_order() {
        val module = module {
            single { Simple.ComponentA() }
            single(named("q")) { ServiceImpl() } bind Service::class
            scope(named("s")) { scoped { Simple.ComponentB(get()) } }
        }

        val expected = listOf(
            indexKey(Simple.ComponentA::class, null, root),
            indexKey(ServiceImpl::class, named("q"), root),
            indexKey(Service::class, named("q"), root),
            indexKey(Simple.ComponentB::class, null, named("s")),
        )
        assertEquals(expected, module.mappings.keys.toList())
    }

    @Test
    fun mappings_is_the_same_map_on_every_read() {
        val module = module { single { Simple.ComponentA() } }

        assertSame(module.mappings, module.mappings)
    }

    @Test
    fun is_loaded_follows_the_declared_definitions() {
        assertFalse(module { }.isLoaded)
        assertTrue(module { single { Simple.ComponentA() } }.isLoaded)
    }

    @Test
    fun a_key_declared_twice_keeps_its_first_place_and_its_last_definition() {
        val module = module {
            single { Simple.MySingle(1) }
            single { Simple.ComponentA() }
            single { Simple.MySingle(2) }
        }

        val expected = listOf(indexKey(Simple.MySingle::class, null, root), indexKey(Simple.ComponentA::class, null, root))
        assertEquals(expected, module.mappings.keys.toList())
        val koin = koinApplication { modules(module) }.koin
        assertEquals(2, koin.get<Simple.MySingle>().id)
        assertEquals(2, koin.instanceRegistry.size())
    }

    @Test
    fun a_key_declared_twice_loads_its_last_definition_without_reading_mappings() {
        val module = module {
            single { Simple.MySingle(1) }
            single { Simple.MySingle(2) }
        }

        val koin = koinApplication { modules(module) }.koin

        assertEquals(2, koin.get<Simple.MySingle>().id)
        assertEquals(1, koin.instanceRegistry.size())
    }

    @Test
    fun a_qualifier_set_in_options_keeps_the_key_of_the_first_indexing() {
        val module = module { single { Simple.ComponentA() } withOptions { named("late") } }

        val expected = listOf(
            indexKey(Simple.ComponentA::class, null, root),
            indexKey(Simple.ComponentA::class, named("late"), root),
        )
        assertEquals(expected, module.mappings.keys.toList())
    }

    @Test
    fun a_qualifier_set_in_options_resolves_with_and_without_it() {
        val koin = koinApplication {
            modules(module { single { Simple.ComponentA() } withOptions { named("late") } })
        }.koin

        assertSame(koin.get<Simple.ComponentA>(), koin.get<Simple.ComponentA>(named("late")))
        assertEquals(2, koin.instanceRegistry.size())
    }

    @Test
    fun a_definition_declared_after_mappings_was_read_is_in_the_same_map_and_loads() {
        val module = module { single { Simple.ComponentA() } }
        val mappings = module.mappings

        module.single { ServiceImpl() } bind Service::class

        assertEquals(3, mappings.size)
        assertSame(mappings, module.mappings)
        val koin = koinApplication { modules(module) }.koin
        assertNotNull(koin.getOrNull<Service>())
        assertNotNull(koin.getOrNull<Simple.ComponentA>())
    }

    @Test
    fun a_key_written_into_mappings_is_loaded_and_unloaded() {
        val module = module { }
        module.mappings[indexKey(Simple.ComponentA::class, null, root)] = componentAFactory()

        val koin = koinApplication { modules(module) }.koin
        assertNotNull(koin.getOrNull<Simple.ComponentA>())

        koin.unloadModules(listOf(module))
        assertNull(koin.getOrNull<Simple.ComponentA>())
        assertEquals(0, koin.instanceRegistry.size())
    }

    @Test
    fun a_key_removed_from_mappings_is_not_loaded() {
        val module = module {
            single { Simple.ComponentA() }
            single { ServiceImpl() }
        }
        module.mappings.remove(indexKey(Simple.ComponentA::class, null, root))

        val koin = koinApplication { modules(module) }.koin

        assertNull(koin.getOrNull<Simple.ComponentA>())
        assertNotNull(koin.getOrNull<ServiceImpl>())
    }

    @Test
    fun mappings_read_between_load_and_unload_still_unloads_every_definition() {
        val module = module { single { ServiceImpl() } bind Service::class }
        val koin = koinApplication { modules(module) }.koin

        assertEquals(2, module.mappings.size)
        koin.unloadModules(listOf(module))

        assertNull(koin.getOrNull<ServiceImpl>())
        assertNull(koin.getOrNull<Service>())
        assertEquals(0, koin.instanceRegistry.size())
    }

    @Test
    fun a_module_loads_the_same_keys_before_and_after_mappings_was_read() {
        val module = module {
            single(named("q")) { ServiceImpl() } bind Service::class
            scope(named("s")) { scoped { Simple.ComponentA() } }
        }
        val before = koinApplication { modules(module) }.koin
        val keys = module.mappings.keys.toList()
        val after = koinApplication { modules(module) }.koin

        assertEquals(keys, before.instanceRegistry.instances.keys.toList())
        assertEquals(keys, after.instanceRegistry.instances.keys.toList())
        assertSame(before.instanceRegistry.instances[keys[1]], after.instanceRegistry.instances[keys[1]])
    }

    @Test
    fun a_string_key_saved_after_mappings_was_read_is_in_the_same_map_and_loads() {
        val module = module { single { ServiceImpl() } }
        val mappings = module.mappings
        val key = indexKey(Simple.ComponentA::class, null, root)

        module.saveMapping(key, componentAFactory())

        assertTrue(key in mappings)
        assertNotNull(koinApplication { modules(module) }.koin.getOrNull<Simple.ComponentA>())
    }

    @Test
    fun is_loaded_follows_the_mappings_once_they_were_read() {
        val module = module { }
        val key = indexKey(Simple.ComponentA::class, null, root)

        module.mappings[key] = componentAFactory()
        assertTrue(module.isLoaded)

        module.mappings.remove(key)
        assertFalse(module.isLoaded)
    }
}
