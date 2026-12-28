package org.koin.core.registry

import kotlin.test.Test
import kotlin.test.assertEquals

// The registry copies its index into a sized one before a load, only when that pays off. 0 keeps the index.
class IndexCapacityTest {

    private val keep = 0

    @Test
    fun a_load_under_twelve_keys_keeps_the_index() {
        assertEquals(keep, indexCapacityFor(capacity = 0, entryCount = 0, expectedKeys = 11))
        assertEquals(keep, indexCapacityFor(capacity = 0, entryCount = 1, expectedKeys = 11))
    }

    @Test
    fun a_first_load_of_twelve_keys_is_sized_for_them() {
        assertEquals(12, indexCapacityFor(capacity = 0, entryCount = 0, expectedKeys = 12))
    }

    @Test
    fun a_load_onto_a_few_entries_is_sized_for_both() {
        assertEquals(62, indexCapacityFor(capacity = 0, entryCount = 2, expectedKeys = 60))
    }

    @Test
    fun a_load_no_larger_than_the_entries_held_keeps_the_index() {
        assertEquals(keep, indexCapacityFor(capacity = 0, entryCount = 40, expectedKeys = 40))
        assertEquals(keep, indexCapacityFor(capacity = 0, entryCount = 40, expectedKeys = 20))
    }

    @Test
    fun a_load_one_key_larger_than_the_entries_held_is_sized() {
        assertEquals(81, indexCapacityFor(capacity = 0, entryCount = 40, expectedKeys = 41))
    }

    @Test
    fun a_load_the_capacity_already_takes_keeps_the_index() {
        assertEquals(keep, indexCapacityFor(capacity = 18, entryCount = 4, expectedKeys = 14))
        assertEquals(keep, indexCapacityFor(capacity = 100, entryCount = 0, expectedKeys = 100))
    }

    @Test
    fun a_load_one_key_over_the_capacity_is_sized() {
        assertEquals(18, indexCapacityFor(capacity = 17, entryCount = 4, expectedKeys = 14))
    }

    @Test
    fun an_index_that_cannot_be_sized_is_always_kept() {
        assertEquals(keep, indexCapacityFor(capacity = Int.MAX_VALUE, entryCount = 4, expectedKeys = 5_000))
    }
}
