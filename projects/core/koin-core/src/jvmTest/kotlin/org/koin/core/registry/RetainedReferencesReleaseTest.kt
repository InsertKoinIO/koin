package org.koin.core.registry

import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals

// What a module or an iterator kept by the caller still holds once its definitions are gone.
@OptIn(KoinInternalApi::class)
class RetainedReferencesReleaseTest {

    private class Captured
    private class Holder(val captured: Captured?)

    private val captures = mutableListOf<WeakReference<Captured>>()

    private fun captured(): Captured = Captured().also { captures += WeakReference(it) }

    private fun heldCaptures(): Int {
        repeat(MAX_COLLECTIONS) {
            if (captures.all { it.get() == null }) return 0
            System.gc()
            Thread.sleep(10)
        }
        return captures.count { it.get() != null }
    }

    private fun moduleReplacingACapture(): Module {
        val replaced = captured()
        return module {
            single { Holder(replaced) }
            single { Holder(null) }
        }
    }

    private fun moduleCapturing(definitions: Int): Module {
        val held = List(definitions) { captured() }
        return module { held.forEachIndexed { id, captured -> single(named("held$id")) { Holder(captured) } } }
    }

    @Test
    fun a_definition_replaced_in_its_own_module_is_not_held_by_the_module() {
        val module = moduleReplacingACapture()
        val koin = koinApplication { modules(module) }.koin
        koin.unloadModules(listOf(module))

        assertEquals(0, heldCaptures())
        assertEquals(1, module.mappings.size)
    }

    @Test
    fun a_module_whose_mappings_were_cleared_holds_none_of_its_definitions() {
        val module = moduleCapturing(1)
        val koin = koinApplication { modules(module) }.koin
        koin.unloadModules(listOf(module))

        module.mappings.clear()

        assertEquals(0, heldCaptures())
        assertEquals(0, module.mappings.size)
    }

    // Only Koin and the iterators stay: the module goes with this frame.
    private fun exhaustedIteratorsOfUnloadedDefinitions(koin: Koin): List<Iterator<*>> {
        val module = moduleCapturing(100)
        koin.loadModules(listOf(module))
        val values = koin.instanceRegistry.instances.values.iterator()
        val entries = koin.instanceRegistry.instances.entries.iterator()
        while (values.hasNext()) values.next()
        while (entries.hasNext()) entries.next()
        koin.unloadModules(listOf(module))
        return listOf(values, entries)
    }

    @Test
    fun an_exhausted_iterator_of_the_definitions_holds_none_of_them() {
        val koin = koinApplication { }.koin

        val iterators = exhaustedIteratorsOfUnloadedDefinitions(koin)

        assertEquals(0, heldCaptures())
        assertEquals(false, iterators.any { it.hasNext() })
        assertEquals(0, koin.instanceRegistry.size())
    }

    // Only Koin stays: the scope and the value go with this frame.
    private fun declareACaptureThenCloseItsScope(koin: Koin) {
        val scope = koin.createScope("id", named("s"))
        scope.declare(captured())
        scope.close()
    }

    @Test
    fun a_value_declared_in_a_closed_scope_is_not_held_by_its_definition() {
        val koin = koinApplication { }.koin

        declareACaptureThenCloseItsScope(koin)

        assertEquals(0, heldCaptures())
        assertEquals(1, koin.instanceRegistry.size())
    }

    private companion object {
        const val MAX_COLLECTIONS = 30
    }
}
