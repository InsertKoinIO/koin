package org.koin.core.registry

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// The definitions (q, scope "x:y") and (q:x, scope "y") have the same String key, "<Mark>:q:x:y": Koin has always
// held them as one key.
@OptIn(KoinInternalApi::class)
class ColonInKeyTest {

    private class Mark(val name: String)

    private fun first() = module { scope(named("x:y")) { scoped(named("q")) { Mark("first") } } }

    private fun second() = module { scope(named("y")) { scoped(named("q:x")) { Mark("second") } } }

    private fun qualifiersHeld(registry: InstanceRegistry): List<String?> = registry.instances.values.map { it.beanDefinition.qualifier?.value }

    @Test
    fun strict_mode_refuses_a_second_definition_under_the_same_key() {
        val koin = koinApplication { modules(first()) }.koin

        assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(second()), allowOverride = false) }

        assertEquals(1, koin.instanceRegistry.size())
        assertEquals(listOf<String?>("q"), qualifiersHeld(koin.instanceRegistry))
    }

    @Test
    fun an_override_leaves_one_definition_under_the_key_the_second() {
        val koin = koinApplication { modules(first()) }.koin

        koin.loadModules(listOf(second()))

        assertEquals(1, koin.instanceRegistry.size())
        assertEquals(1, koin.instanceRegistry.instances.entries.size)
        assertEquals(listOf<String?>("q:x"), qualifiersHeld(koin.instanceRegistry))
    }

    @Test
    fun unloading_the_overriding_module_removes_the_key() {
        val koin = koinApplication { modules(first()) }.koin
        val second = second()
        koin.loadModules(listOf(second))

        koin.unloadModules(listOf(second))

        assertEquals(0, koin.instanceRegistry.size())
    }

    @Test
    fun a_definition_with_colons_in_its_key_still_resolves() {
        val koin = koinApplication { modules(first(), module { single(named("plain")) { Mark("plain") } }) }.koin

        val scope = koin.createScope("session", named("x:y"))

        assertEquals("first", scope.get<Mark>(named("q")).name)
        assertEquals("plain", koin.get<Mark>(named("plain")).name)
    }

    @Test
    fun a_module_loaded_after_a_key_with_colons_resolves_as_usual() {
        val koin = koinApplication { modules(first()) }.koin

        koin.loadModules(listOf(module { single { Mark("later") } }))
        koin.loadModules(listOf(module { single { Mark("override") } }), allowOverride = true)

        assertEquals("override", koin.get<Mark>().name)
        assertFailsWith<DefinitionOverrideException> {
            koin.loadModules(listOf(module { single { Mark("refused") } }), allowOverride = false)
        }
    }
}
