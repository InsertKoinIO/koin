package org.koin.core.registry

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.BeanDefinition
import org.koin.core.definition.Kind
import org.koin.core.definition.indexKey
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.instance.InstanceFactory
import org.koin.core.instance.ScopedInstanceFactory
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

// Modules registered with ready-made String keys (Module.saveMapping), as compiled code and old inline
// bodies do, must load, override and unload exactly like the same definitions declared with the DSL.
@OptIn(KoinInternalApi::class)
class StringKeyedModuleTest {

    interface Plugin
    class PluginA : Plugin
    class PluginB : Plugin
    class PluginC : Plugin
    class Session

    private val sessionScope = named("session")

    private fun Module.keyed(type: KClass<*>, qualifier: Qualifier?, scope: Qualifier, factory: InstanceFactory<*>) =
        saveMapping(indexKey(type, qualifier, scope), factory)

    private fun keyedModule() = module {
        val a = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginA::class, null, { PluginA() }, Kind.Singleton, listOf(Plugin::class)))
        keyed(PluginA::class, null, rootScopeQualifier, a)
        keyed(Plugin::class, null, rootScopeQualifier, a)
        val b = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginB::class, named("q"), { PluginB() }, Kind.Singleton, listOf(Plugin::class)))
        keyed(PluginB::class, named("q"), rootScopeQualifier, b)
        keyed(Plugin::class, named("q"), rootScopeQualifier, b)
        val c = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginC::class, null, { PluginC() }, Kind.Singleton, listOf(Plugin::class)))
        keyed(PluginC::class, null, rootScopeQualifier, c)
        keyed(Plugin::class, null, rootScopeQualifier, c)
        val session = ScopedInstanceFactory(BeanDefinition(sessionScope, Session::class, null, { Session() }, Kind.Scoped))
        keyed(Session::class, null, sessionScope, session)
    }

    private fun dslModule() = module {
        single { PluginA() } bind Plugin::class
        single(named("q")) { PluginB() } bind Plugin::class
        single { PluginC() } bind Plugin::class
        scope(sessionScope) { scoped { Session() } }
    }

    @Test
    fun a_module_registered_by_string_keys_loads_like_its_dsl_twin() {
        val keyed = koinApplication { modules(keyedModule()) }.koin
        val dsl = koinApplication { modules(dslModule()) }.koin

        assertEquals(dsl.instanceRegistry.instances.keys.toList(), keyed.instanceRegistry.instances.keys.toList())
        assertEquals(dsl.instanceRegistry.size(), keyed.instanceRegistry.size())
        assertEquals(dsl.getAll<Plugin>().map { it::class }, keyed.getAll<Plugin>().map { it::class })
        assertIs<PluginC>(keyed.get<Plugin>())
        assertIs<PluginB>(keyed.get<Plugin>(named("q")))
        assertSame(keyed.get<PluginA>(), keyed.getAll<Plugin>().first())
        val scope = keyed.createScope("s1", sessionScope)
        assertSame(scope.get<Session>(), scope.get<Session>())
    }

    @Test
    fun a_module_registered_by_string_keys_unloads_every_key() {
        val module = keyedModule()
        val koin = koinApplication { modules(module) }.koin

        koin.unloadModules(listOf(module))

        assertEquals(0, koin.instanceRegistry.size())
        assertNull(koin.getOrNull<Plugin>())
        assertNull(koin.getOrNull<PluginA>())
    }

    @Test
    fun a_refused_string_key_keeps_the_previous_definition_and_the_keys_loaded_before_it() {
        val koin = koinApplication {
            allowOverride(false)
            modules(module { single { PluginA() } })
        }.koin
        val previous = koin.get<PluginA>()
        val late = module {
            val c = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginC::class, null, { PluginC() }, Kind.Singleton))
            keyed(PluginC::class, null, rootScopeQualifier, c)
            val a = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginA::class, null, { PluginA() }, Kind.Singleton))
            keyed(PluginA::class, null, rootScopeQualifier, a)
            val b = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginB::class, null, { PluginB() }, Kind.Singleton))
            keyed(PluginB::class, null, rootScopeQualifier, b)
        }

        assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(late), allowOverride = false) }

        assertSame(previous, koin.get<PluginA>())
        assertIs<PluginC>(koin.get<PluginC>())
        assertNull(koin.getOrNull<PluginB>())
    }

    @Test
    fun a_key_built_for_another_type_still_loads_and_resolves_by_that_key() {
        val koin = koinApplication {
            modules(
                module {
                    val a = SingleInstanceFactory(BeanDefinition(rootScopeQualifier, PluginA::class, null, { PluginA() }, Kind.Singleton))
                    keyed(PluginA::class, null, rootScopeQualifier, a)
                    keyed(PluginB::class, null, rootScopeQualifier, a)
                },
            )
        }.koin

        assertIs<PluginA>(koin.get<PluginA>())
        val byOtherKey = koin.instanceRegistry.instances[indexKey(PluginB::class, null, rootScopeQualifier)]
        assertSame(koin.instanceRegistry.instances[indexKey(PluginA::class, null, rootScopeQualifier)], byOtherKey)
        assertEquals(2, koin.instanceRegistry.size())
    }

    // Read without its definition, "<class>:a:b:_root_" splits in two ways: the registry keeps it whole.
    private val ambiguousQualifier = named("a:b")
    private val ambiguousKey = indexKey(PluginA::class, ambiguousQualifier, rootScopeQualifier)

    private fun foreignFactory() =
        ScopedInstanceFactory(BeanDefinition(sessionScope, Session::class, null, { Session() }, Kind.Scoped))

    @Test
    fun an_ambiguous_key_is_found_by_type_qualifier_and_scope() {
        val koin = koinApplication { }.koin
        val factory = foreignFactory()

        koin.instanceRegistry.saveMapping(true, ambiguousKey, factory)

        assertSame<Any?>(factory, koin.instanceRegistry.resolveDefinition(PluginA::class, ambiguousQualifier, rootScopeQualifier))
        assertSame<Any?>(factory, koin.instanceRegistry.instances[ambiguousKey])
    }

    @Test
    fun a_module_overrides_the_ambiguous_key_it_declares_too() {
        val koin = koinApplication { }.koin
        koin.instanceRegistry.saveMapping(true, ambiguousKey, foreignFactory())

        assertFailsWith<DefinitionOverrideException> {
            koin.loadModules(listOf(module { single(ambiguousQualifier) { PluginA() } }), allowOverride = false)
        }
        koin.loadModules(listOf(module { single(ambiguousQualifier) { PluginA() } }))

        assertIs<PluginA>(koin.get<PluginA>(ambiguousQualifier))
        assertEquals(1, koin.instanceRegistry.size())
        assertEquals(listOf(ambiguousKey), koin.instanceRegistry.instances.keys.toList())
    }

    @Test
    fun closing_koin_removes_the_keys_written_by_hand() {
        val koin = koinApplication { }.koin
        koin.instanceRegistry.saveMapping(true, "custom-key", foreignFactory())
        koin.instanceRegistry.saveMapping(true, ambiguousKey, foreignFactory())

        koin.close()

        assertEquals(0, koin.instanceRegistry.size())
        assertNull(koin.instanceRegistry.instances["custom-key"])
        assertNull(koin.instanceRegistry.resolveDefinition(PluginA::class, ambiguousQualifier, rootScopeQualifier))
    }
}
