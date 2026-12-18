package org.koin.core.module

import org.koin.Simple
import org.koin.core.annotation.KoinInternalApi
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(KoinInternalApi::class)
class ModuleIdentityTest {

    @Test
    fun id_is_stable_across_reads() {
        val module = module { }

        assertEquals(module.id, module.id)
        assertTrue(module.id.isNotEmpty())
    }

    @Test
    fun two_modules_have_distinct_ids_and_are_not_equal() {
        val first = module { }
        val second = module { }

        assertNotEquals(first.id, second.id)
        assertNotEquals(first, second)
    }

    @Test
    fun hash_code_is_stable_before_and_after_the_id_is_read() {
        val module = module { }
        val before = module.hashCode()

        module.id

        assertEquals(before, module.hashCode())
    }

    @Test
    fun a_module_included_twice_is_loaded_once() {
        val shared = module { single { Simple.ComponentA() } }
        val first = module { includes(shared) }
        val second = module { includes(shared) }

        val flattened = flatten(listOf(first, second, shared))

        assertEquals(listOf(first, shared, second), flattened.toList())
        assertEquals(1, koinApplication { modules(first, second, shared) }.koin.instanceRegistry.size())
    }
}
