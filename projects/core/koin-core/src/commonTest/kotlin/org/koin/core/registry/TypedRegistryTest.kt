package org.koin.core.registry

import org.koin.Simple
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.BeanDefinition
import org.koin.core.definition.Kind
import org.koin.core.definition.indexKey
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.logger.Level
import org.koin.dsl.override
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import org.koin.core.Koin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// The registry indexes definitions by class name, qualifier and scope, and composes the String keys of
// `instances` on demand. These pin what callers can observe: order, override, unload, and the String view.
@OptIn(KoinInternalApi::class)
class TypedRegistryTest {

    interface Plugin
    class PluginA : Plugin
    class PluginB : Plugin
    class PluginC : Plugin

    private fun pluginModules() = listOf(
        module { single { PluginA() } bind Plugin::class },
        module {
            single { PluginB() } bind Plugin::class
            single { PluginC() } bind Plugin::class
        },
    )

    @Test
    fun keys_are_in_registration_order_and_an_override_keeps_the_place_of_its_key() {
        val koin = koinApplication { modules(pluginModules()) }.koin
        val root = koin.scopeRegistry.rootScope.scopeQualifier

        val expectedKeys = listOf(PluginA::class, Plugin::class, PluginB::class, PluginC::class).map { indexKey(it, null, root) }
        assertEquals(expectedKeys, koin.instanceRegistry.instances.keys.toList())
        val owners = koin.instanceRegistry.instances.values.map { it.beanDefinition.primaryType }
        assertEquals(listOf(PluginA::class, PluginC::class, PluginB::class, PluginC::class), owners)
    }

    @Test
    fun getAll_returns_each_definition_at_the_place_of_its_first_key() {
        val koin = koinApplication { modules(pluginModules()) }.koin

        assertEquals(listOf(PluginA::class, PluginC::class, PluginB::class), koin.getAll<Plugin>().map { it::class })
    }

    @Test
    fun a_reloaded_module_goes_to_the_end() {
        val first = module { single { PluginA() } }
        val second = module { single { PluginB() } }
        val koin = koinApplication { modules(first, second) }.koin

        koin.unloadModules(listOf(first))
        koin.loadModules(listOf(first))

        val types = koin.instanceRegistry.instances.values.map { it.beanDefinition.primaryType }
        assertEquals(listOf(PluginB::class, PluginA::class), types)
    }

    @Test
    fun many_qualified_definitions_of_one_class_resolve_override_and_unload() {
        val count = 20
        val module = module { repeat(count) { id -> single(named("q$id")) { Simple.MySingle(id) } } }
        val koin = koinApplication { modules(module) }.koin

        repeat(count) { id -> assertEquals(id, koin.get<Simple.MySingle>(named("q$id")).id) }
        assertNull(koin.getOrNull<Simple.MySingle>())
        assertNull(koin.getOrNull<Simple.MySingle>(named("q$count")))
        assertEquals(count, koin.instanceRegistry.size())
        assertEquals(count, koin.getAll<Simple.MySingle>().size)

        koin.loadModules(listOf(module { single(named("q15")) { Simple.MySingle(-1) } }))
        assertEquals(-1, koin.get<Simple.MySingle>(named("q15")).id)
        assertEquals(count, koin.instanceRegistry.size())

        koin.unloadModules(listOf(module))
        repeat(count) { id -> assertNull(koin.getOrNull<Simple.MySingle>(named("q$id"))) }
        assertEquals(0, koin.instanceRegistry.size())
    }

    @Test
    fun one_class_scoped_in_many_scopes_resolves_in_each() {
        val count = 12
        val module = module { repeat(count) { id -> scope(named("s$id")) { scoped { Simple.MySingle(id) } } } }
        val koin = koinApplication { modules(module) }.koin

        repeat(count) { id -> assertEquals(id, koin.createScope("scope$id", named("s$id")).get<Simple.MySingle>().id) }
        assertNull(koin.getOrNull<Simple.MySingle>())
    }

    @Test
    fun half_of_many_variants_unloaded_leaves_the_other_half() {
        val kept = module { repeat(10) { id -> single(named("kept$id")) { Simple.MySingle(id) } } }
        val dropped = module { repeat(10) { id -> single(named("dropped$id")) { Simple.MySingle(id) } } }
        val koin = koinApplication { modules(dropped, kept) }.koin

        koin.unloadModules(listOf(dropped))

        repeat(10) { id ->
            assertEquals(id, koin.get<Simple.MySingle>(named("kept$id")).id)
            assertNull(koin.getOrNull<Simple.MySingle>(named("dropped$id")))
        }
        assertEquals(10, koin.instanceRegistry.size())
    }

    @Test
    fun a_refused_override_keeps_the_previous_definition_and_what_the_module_loaded_before_it() {
        val first = module { single { Simple.MySingle(1) } }
        val second = module {
            single { Simple.ComponentA() }
            single { Simple.MySingle(2) }
            single { Simple.ComponentB(get()) }
        }
        val koin = koinApplication { modules(first) }.koin

        val error = assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(second), allowOverride = false) }

        val key = indexKey(Simple.MySingle::class, null, koin.scopeRegistry.rootScope.scopeQualifier)
        assertTrue(error.message!!.endsWith(" at $key"), "unexpected message: ${error.message}")
        assertEquals(1, koin.get<Simple.MySingle>().id)
        assertNotNull(koin.getOrNull<Simple.ComponentA>())
        assertNull(koin.getOrNull<Simple.ComponentB>())
        assertEquals(2, koin.instanceRegistry.size())
    }

    @Test
    fun a_refused_override_restores_the_keys_the_module_had_already_overridden_after_it() {
        val first = module {
            single { Simple.MySingle(1) }
            single(named("other")) { Simple.MySingle(10) }
        }
        val second = module {
            single { Simple.MySingle(2) }
            single(named("other")) { Simple.MySingle(20) }.override()
        }
        val koin = koinApplication { modules(first) }.koin

        assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(second), allowOverride = false) }

        assertEquals(1, koin.get<Simple.MySingle>().id)
        assertEquals(10, koin.get<Simple.MySingle>(named("other")).id)
    }

    @Test
    fun the_last_definition_of_a_key_in_a_module_decides_the_override_rule() {
        val existing = module { single { Simple.MySingle(1) } }
        val allowedByLast = module {
            single { Simple.MySingle(2) }
            single { Simple.MySingle(3) }.override()
        }
        val refusedByLast = module {
            single { Simple.MySingle(4) }.override()
            single { Simple.MySingle(5) }
        }

        val koin = koinApplication { modules(existing) }.koin
        koin.loadModules(listOf(allowedByLast), allowOverride = false)
        assertEquals(3, koin.get<Simple.MySingle>().id)

        assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(refusedByLast), allowOverride = false) }
        assertEquals(3, koin.get<Simple.MySingle>().id)
    }

    @Test
    fun unloading_a_module_removes_its_keys_even_when_another_module_overrode_them() {
        val first = module { single { Simple.MySingle(1) } }
        val koin = koinApplication { modules(first, module { single { Simple.MySingle(2) } }) }.koin
        assertEquals(2, koin.get<Simple.MySingle>().id)

        koin.unloadModules(listOf(first))

        assertNull(koin.getOrNull<Simple.MySingle>())
    }

    @Test
    fun qualifier_and_scope_names_holding_colons_resolve_declare_and_unload() {
        val qualifier = named("feature:login")
        val scopeName = named(":app:session")
        val module = module {
            single(qualifier) { Simple.MySingle(1) }
            scope(scopeName) { scoped(qualifier) { Simple.ComponentA() } }
        }
        val koin = koinApplication { modules(module) }.koin
        val scope = koin.createScope("id", scopeName)

        assertEquals(1, koin.get<Simple.MySingle>(qualifier).id)
        assertNull(koin.getOrNull<Simple.MySingle>(named("feature")))
        assertNotNull(scope.getOrNull<Simple.ComponentA>(qualifier))
        assertNull(koin.getOrNull<Simple.ComponentA>(qualifier))

        koin.declare(Simple.MySingle(7), named("a:b"))
        scope.declare(Simple.MySingle(9), named("c:d"))
        assertEquals(7, koin.get<Simple.MySingle>(named("a:b")).id)
        assertEquals(9, scope.get<Simple.MySingle>(named("c:d")).id)

        val registry = koin.instanceRegistry
        registry.instances.forEach { (key, factory) -> assertSame(factory, registry.instances[key], "key '$key'") }
        assertEquals(registry.size(), registry.instances.keys.size)

        koin.unloadModules(listOf(module))
        assertNull(koin.getOrNull<Simple.MySingle>(qualifier))
        assertEquals(7, koin.get<Simple.MySingle>(named("a:b")).id)
    }

    @Test
    fun declare_replaces_a_module_definition_under_the_same_key() {
        val koin = koinApplication { modules(module { single { Simple.MySingle(1) } }) }.koin

        koin.declare(Simple.MySingle(5))

        assertEquals(5, koin.get<Simple.MySingle>().id)
        assertEquals(1, koin.instanceRegistry.size())
    }

    @Test
    fun the_instances_view_agrees_with_the_registry() {
        val koin = koinApplication {
            modules(
                module {
                    single { Simple.ComponentA() }
                    single(named("q")) { PluginA() } bind Plugin::class
                    scope(named("s")) { scoped { Simple.ComponentB(get()) } }
                },
            )
        }.koin
        val registry = koin.instanceRegistry
        val view = registry.instances

        assertEquals(4, view.size)
        assertEquals(registry.size(), view.size)
        assertFalse(view.isEmpty())
        assertEquals(view.size, view.keys.size)
        assertEquals(view.size, view.values.size)
        assertEquals(view.keys.toList(), view.entries.map { it.key })
        assertEquals(view.values.toList(), view.entries.map { it.value })
        view.keys.forEach { key ->
            assertTrue(view.containsKey(key))
            assertNotNull(view[key])
        }
        assertFalse(view.containsKey("missing"))
        assertNull(view["missing"])
        assertNull(view[indexKey(Simple.ComponentC::class, null, koin.scopeRegistry.rootScope.scopeQualifier)])
        assertNull(view[indexKey(Simple.ComponentA::class, named("q"), koin.scopeRegistry.rootScope.scopeQualifier)])
    }

    @Test
    fun a_string_key_finds_a_variant_held_past_the_chain_limit() {
        val count = 12
        val koin = koinApplication { modules(module { repeat(count) { id -> single(named("q:$id")) { Simple.MySingle(id) } } }) }.koin
        val root = koin.scopeRegistry.rootScope.scopeQualifier

        repeat(count) { id ->
            val factory = koin.instanceRegistry.instances[indexKey(Simple.MySingle::class, named("q:$id"), root)]
            assertEquals(named("q:$id"), factory?.beanDefinition?.qualifier)
        }
        assertNull(koin.instanceRegistry.instances[indexKey(Simple.MySingle::class, named("q:$count"), root)])
        assertNull(koin.instanceRegistry.instances[indexKey(Simple.MySingle::class, named("q"), root)])

        koin.declare(Simple.MySingle(-1), named("q:3"))
        assertEquals(-1, koin.get<Simple.MySingle>(named("q:3")).id)
        assertEquals(count, koin.instanceRegistry.size())
    }

    @Test
    fun closing_koin_while_a_module_unloads_leaves_an_empty_registry() {
        lateinit var koin: Koin
        var closed = false
        val closing = module {
            single { Simple.ComponentA() } onClose {
                if (!closed) {
                    closed = true
                    koin.close()
                }
            }
            single { Simple.ComponentB(get()) }
        }
        koin = koinApplication { modules(closing) }.koin
        koin.get<Simple.ComponentB>()

        koin.unloadModules(listOf(closing))

        assertTrue(closed)
        assertEquals(0, koin.instanceRegistry.size())
        assertTrue(koin.instanceRegistry.instances.isEmpty())
        assertTrue(koin.instanceRegistry.instances.values.isEmpty())
    }

    @Test
    fun the_instances_view_is_empty_on_an_empty_and_on_a_closed_registry() {
        val koin = koinApplication { modules(module { single { Simple.ComponentA() } }) }.koin
        val view = koin.instanceRegistry.instances

        assertTrue(koinApplication { }.koin.instanceRegistry.instances.isEmpty())
        koin.close()
        assertTrue(view.isEmpty())
        assertTrue(view.keys.isEmpty())
        assertTrue(view.values.isEmpty())
    }

    @Test
    fun a_module_loaded_after_a_hand_built_key_overrides_and_unloads_by_key() {
        val koin = koinApplication { }.koin
        val root = koin.scopeRegistry.rootScope.scopeQualifier
        fun componentAFactory() = SingleInstanceFactory(BeanDefinition(root, Simple.ComponentA::class, null, { Simple.ComponentA() }, Kind.Singleton))
        val handBuilt = componentAFactory()
        val typedKey = indexKey(Simple.ComponentA::class, null, root)
        koin.instanceRegistry.saveMapping(true, "custom-key", handBuilt)
        koin.instanceRegistry.saveMapping(true, typedKey, componentAFactory())

        val module = module { single { Simple.ComponentA() } }
        koin.loadModules(listOf(module))

        assertEquals(2, koin.instanceRegistry.size())
        assertSame(handBuilt, koin.instanceRegistry.instances["custom-key"])
        assertSame(module.mappings[typedKey], koin.instanceRegistry.instances[typedKey])
        assertSame(module.mappings[typedKey], koin.instanceRegistry.resolveDefinition(Simple.ComponentA::class, null, root))

        koin.unloadModules(listOf(module))
        assertNull(koin.getOrNull<Simple.ComponentA>())
        assertEquals(1, koin.instanceRegistry.size())
    }

    @Test
    fun loading_with_debug_logs_registers_the_same_keys() {
        fun newModule() = module {
            single { Simple.ComponentA() }
            single(named("q")) { PluginA() } bind Plugin::class
        }
        val quiet = koinApplication { modules(newModule()) }.koin
        val verbose = koinApplication {
            printLogger(Level.DEBUG)
            modules(newModule())
        }.koin

        assertEquals(quiet.instanceRegistry.instances.keys.toList(), verbose.instanceRegistry.instances.keys.toList())
    }

    @Test
    fun a_module_loaded_after_unloads_in_any_order_is_still_listed() {
        val modules = List(3) { id -> module { single(named("m$id")) { Simple.MySingle(id) } } }
        val koin = koinApplication { modules(modules) }.koin

        koin.unloadModules(listOf(modules[1]))
        koin.unloadModules(listOf(modules[2]))
        koin.loadModules(listOf(module { single(named("late")) { Simple.MySingle(9) } }))

        assertEquals(listOf(0, 9), koin.getAll<Simple.MySingle>().map { it.id })
        assertEquals(2, koin.instanceRegistry.instances.values.size)
    }

    @Test
    fun closing_a_scope_calls_onClose_for_each_key_of_a_scoped_definition() {
        val closed = mutableListOf<Plugin?>()
        val koin = koinApplication {
            modules(module { scope(named("s")) { scoped { PluginA() } bind Plugin::class onClose { closed.add(it) } } })
        }.koin
        val scope = koin.createScope("id", named("s"))
        val instance = scope.get<PluginA>()

        scope.close()

        assertEquals(listOf<Plugin?>(instance, null), closed)
    }

    @Test
    fun the_scopes_a_module_declares_are_known_to_the_scope_registry() {
        val koin = koinApplication { modules(module { scope(named("s")) { scoped { PluginA() } } }, module { single { PluginB() } }) }.koin

        assertTrue(named("s") in koin.scopeRegistry.scopeDefinitions)
    }

    @Test
    fun an_unloaded_definition_is_still_registered_while_onClose_runs() {
        val registeredOnClose = mutableListOf<Int>()
        val koin = koinApplication { }.koin
        val module = module { single { PluginA() } onClose { registeredOnClose += koin.instanceRegistry.size() } }
        koin.loadModules(listOf(module))
        koin.get<PluginA>()

        koin.unloadModules(listOf(module))

        assertEquals(listOf(1), registeredOnClose)
        assertEquals(0, koin.instanceRegistry.size())
    }

    @Test
    fun getAll_leaves_out_what_a_definition_declares_while_it_is_created() {
        val koin = koinApplication {
            modules(module { single<Plugin> { getKoin().declare<Plugin>(PluginB(), named("late")); PluginA() } })
        }.koin

        assertEquals(1, koin.getAll<Plugin>().size)
        assertEquals(2, koin.getAll<Plugin>().size)
    }

    @Test
    fun closing_a_scope_leaves_out_what_an_onClose_callback_registers() {
        val closed = mutableListOf<String>()
        val koin = koinApplication { }.koin
        val late = module { scope(named("s")) { scoped { PluginB() } onClose { closed += "late" } } }
        koin.loadModules(listOf(module { scope(named("s")) { scoped { PluginA() } onClose { closed += "first"; koin.loadModules(listOf(late)) } } }))
        val scope = koin.createScope("id", named("s"))
        scope.get<PluginA>()

        scope.close()

        assertEquals(listOf("first"), closed)
    }
}
