package org.koin.core.registry

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * An Android app loads the one-definition androidContext() module before its own: on the JVM the registry sizes
 * its index for the larger load that follows. Whatever was registered first must come through that untouched.
 */
@OptIn(KoinInternalApi::class)
class IndexSizingTest {

    interface Early
    class EarlyImpl : Early
    class Kept
    class K01; class K02; class K03; class K04; class K05; class K06; class K07; class K08
    class K09; class K10; class K11; class K12; class K13; class K14; class K15; class K16

    private val earlyInstance = EarlyImpl()

    private fun earlyModule() = module { single { earlyInstance } bind Early::class }

    private fun largeModule(extra: Module.() -> Unit = {}) = module {
        single { K01() }; single { K02() }; single { K03() }; single { K04() }
        single { K05() }; single { K06() }; single { K07() }; single { K08() }
        single { K09() }; single { K10() }; single { K11() }; single { K12() }
        single { K13() }; single { K14() }; single { K15() }; single { K16() }
        extra()
    }

    @Test
    fun definitions_loaded_before_a_larger_load_stay_resolvable() {
        val koin = koinApplication { modules(earlyModule()) }.koin
        koin.loadModules(listOf(largeModule()))

        assertSame(earlyInstance, koin.get<EarlyImpl>())
        assertSame(earlyInstance, koin.get<Early>())
        assertNotNull(koin.getOrNull<K01>())
        assertNotNull(koin.getOrNull<K16>())
        assertEquals(18, koin.instanceRegistry.size())
    }

    @Test
    fun registration_order_is_kept_across_a_larger_load() {
        val koin = koinApplication { modules(earlyModule()) }.koin
        koin.loadModules(listOf(largeModule()))

        val types = koin.instanceRegistry.instances.values.map { it.beanDefinition.primaryType }
        assertEquals(listOf(EarlyImpl::class, EarlyImpl::class, K01::class, K02::class), types.take(4))
        assertEquals(K16::class, types.last())
    }

    @Test
    fun a_larger_load_overrides_an_earlier_definition() {
        val koin = koinApplication { modules(earlyModule()) }.koin
        val replacement = EarlyImpl()
        koin.loadModules(listOf(largeModule { single { replacement } }))

        assertSame(replacement, koin.get<EarlyImpl>())
        assertSame(earlyInstance, koin.get<Early>(), "the binding the larger load did not declare was replaced")
        assertEquals(18, koin.instanceRegistry.size())
    }

    @Test
    fun a_strict_override_refused_in_a_larger_load_leaves_the_earlier_definition() {
        val application = koinApplication {
            allowOverride(false)
            modules(earlyModule())
        }
        val replacement = EarlyImpl()
        assertFailsWith<DefinitionOverrideException> {
            application.modules(largeModule { single { replacement } })
        }

        assertSame(earlyInstance, application.koin.get<EarlyImpl>())
        assertSame(earlyInstance, application.koin.get<Early>())
    }

    @Test
    fun qualified_variants_of_one_class_span_the_two_loads() {
        val first = EarlyImpl()
        val second = EarlyImpl()
        val koin = koinApplication { modules(module { single(named("first")) { first } }) }.koin
        koin.loadModules(listOf(largeModule { single(named("second")) { second } }))

        assertSame(first, koin.get<EarlyImpl>(named("first")))
        assertSame(second, koin.get<EarlyImpl>(named("second")))
        assertNull(koin.getOrNull<EarlyImpl>())
    }

    @Test
    fun more_variants_than_a_chain_holds_stay_resolvable_across_a_larger_load() {
        val variants = List(10) { EarlyImpl() }
        val koin = koinApplication {
            modules(module { variants.forEachIndexed { index, instance -> single(named("v$index")) { instance } } })
        }.koin
        koin.loadModules(listOf(largeModule()))

        variants.forEachIndexed { index, instance -> assertSame(instance, koin.get<EarlyImpl>(named("v$index"))) }
        assertEquals(26, koin.instanceRegistry.size())
    }

    @Test
    fun a_module_unloaded_before_a_larger_load_stays_unloaded() {
        val early = earlyModule()
        val kept = Kept()
        val koin = koinApplication { modules(early, module { single { kept } }) }.koin
        koin.unloadModules(listOf(early))
        koin.loadModules(listOf(largeModule()))

        assertNull(koin.getOrNull<EarlyImpl>())
        assertNull(koin.getOrNull<Early>())
        assertSame(kept, koin.get<Kept>())
        assertNotNull(koin.getOrNull<K16>())
        assertEquals(17, koin.instanceRegistry.size())
    }

    @Test
    fun unloading_the_larger_load_keeps_the_earlier_definitions() {
        val large = largeModule()
        val koin = koinApplication { modules(earlyModule()) }.koin
        koin.loadModules(listOf(large))
        koin.unloadModules(listOf(large))

        assertSame(earlyInstance, koin.get<EarlyImpl>())
        assertSame(earlyInstance, koin.get<Early>())
        assertNull(koin.getOrNull<K01>())
        assertEquals(2, koin.instanceRegistry.size())
    }

    @Test
    fun unloading_the_earlier_module_after_a_larger_load_removes_it() {
        val early = earlyModule()
        val koin = koinApplication { modules(early) }.koin
        koin.loadModules(listOf(largeModule()))
        koin.unloadModules(listOf(early))

        assertNull(koin.getOrNull<EarlyImpl>())
        assertNull(koin.getOrNull<Early>())
        assertNotNull(koin.getOrNull<K08>())
        assertEquals(16, koin.instanceRegistry.size())
    }

    @Test
    fun a_registry_closed_after_a_larger_load_is_empty() {
        val application = koinApplication { modules(earlyModule()) }
        application.koin.loadModules(listOf(largeModule()))
        application.close()

        val registry = application.koin.instanceRegistry
        assertEquals(0, registry.size())
        assertEquals(emptyList(), registry.instances.values.toList())
        assertNull(registry.resolveDefinition(EarlyImpl::class, null, ScopeRegistry.rootScopeQualifier))
        assertNull(registry.resolveDefinition(K16::class, null, ScopeRegistry.rootScopeQualifier))
    }
}
