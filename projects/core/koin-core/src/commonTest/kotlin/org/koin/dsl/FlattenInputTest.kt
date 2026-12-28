package org.koin.dsl

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.module.Module
import org.koin.core.module.flatten
import kotlin.test.Test
import kotlin.test.assertEquals

// flatten walks the module graph from a copy of the list it is given.
@OptIn(KoinInternalApi::class)
class FlattenInputTest {

    @Test
    fun the_given_list_is_left_as_it_was() {
        val m1 = module { }
        val m2 = module { includes(m1) }
        val m3 = module { }
        val given = mutableListOf(m3, m2)

        flatten(given)

        assertEquals(listOf(m3, m2), given)
    }

    @Test
    fun a_list_that_is_not_an_array_list_is_walked_in_its_order() {
        val m1 = module { }
        val m2 = module { includes(m1) }
        val m3 = module { }
        val m4 = module { }
        val given: List<Module> = ArrayDeque(listOf(m3, m2, m4, m3))

        assertEquals(listOf(m3, m2, m1, m4), flatten(given).toList())
    }

    @Test
    fun an_empty_list_flattens_to_nothing() {
        assertEquals(emptyList(), flatten(emptyList()).toList())
    }

    @Test
    fun includes_are_walked_depth_first_in_declaration_order() {
        val leafA = module { }
        val leafB = module { }
        val branch = module { includes(leafA, leafB) }
        val other = module { includes(leafB) }
        val top = module { includes(branch, other) }

        assertEquals(listOf(top, branch, leafA, leafB, other), flatten(listOf(top)).toList())
    }
}
