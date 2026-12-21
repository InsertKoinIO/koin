package org.koin.core.registry

import org.koin.Simple
import org.koin.core.annotation.KoinInternalApi
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

// `instances` and its keys, values and entries follow the registry: a caller can hold them across loads.
@OptIn(KoinInternalApi::class)
class InstancesViewTest {

    @Test
    fun keys_values_and_entries_held_before_a_load_show_what_it_adds_and_removes() {
        val koin = koinApplication { modules(module { single { Simple.ComponentA() } }) }.koin
        val keys = koin.instanceRegistry.instances.keys
        val values = koin.instanceRegistry.instances.values
        val entries = koin.instanceRegistry.instances.entries
        val later = module { single { Simple.MySingle(1) } }

        koin.loadModules(listOf(later))
        assertEquals(listOf(2, 2, 2), listOf(keys.size, values.size, entries.size))
        assertEquals(listOf(2, 2, 2), listOf(keys.count(), values.count(), entries.count()))

        koin.unloadModules(listOf(later))
        assertEquals(listOf(1, 1, 1), listOf(keys.count(), values.count(), entries.count()))
        assertEquals(Simple.ComponentA::class, values.single().beanDefinition.primaryType)
    }
}
