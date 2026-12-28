package org.koin.core.registry

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.binds
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Definitions of one class told apart by their qualifier or scope must spread over a hash table, not pile up at one place.
@OptIn(KoinInternalApi::class)
class SameClassPlacementTest {

    private interface Plugin
    private class Mark : Plugin

    private interface Plugin0
    private interface Plugin1
    private interface Plugin2
    private interface Plugin3
    private interface Plugin4
    private interface Plugin5
    private interface Plugin6
    private interface Plugin7
    private interface Plugin8
    private interface Plugin9
    private class Contributor : Plugin0, Plugin1, Plugin2, Plugin3, Plugin4, Plugin5, Plugin6, Plugin7, Plugin8, Plugin9

    private val count = 4_000

    // Linear probing at half load or less: under one place on average when hashes spread, half the group when they pile up.
    private fun assertSpread(totalDistance: Long, entries: Int) {
        assertTrue(totalDistance < 2L * entries, "$entries entries, average distance ${totalDistance.toDouble() / entries}")
    }

    @Test
    fun qualifiers_of_one_class_spread_over_the_module_table() {
        val records = module { repeat(count) { single(named("c$it")) { Mark() } bind Plugin::class } }.records

        assertEquals(2 * count, records.count)
        assertSpread(assertNotNull(records.typedProbeDistance()), records.count)
    }

    @Test
    fun scopes_of_one_class_spread_over_the_module_table() {
        val records = module { repeat(count) { scope(named("s$it")) { scoped { Mark() } } } }.records

        assertEquals(count, records.count)
        assertSpread(assertNotNull(records.typedProbeDistance()), records.count)
    }

    // Numbered qualifiers in numbered scopes: the two numbers must not cancel out in the key hash.
    @Test
    fun qualifiers_in_scopes_of_one_class_spread_over_the_module_table() {
        val records = module {
            for (scopeId in 10..99) scope(named("s$scopeId")) { for (id in 10..99) scoped(named("c$id")) { Mark() } }
        }.records

        assertEquals(90 * 90, records.count)
        assertSpread(assertNotNull(records.typedProbeDistance()), records.count)
    }

    // Numbered types bound under numbered qualifiers: the type's number and the qualifier's must not cancel out either.
    @Test
    fun numbered_types_under_numbered_qualifiers_spread_over_the_module_table() {
        val records = module {
            for (id in 10..99) {
                single(named("c$id")) { Contributor() } binds arrayOf(
                    Plugin0::class, Plugin1::class, Plugin2::class, Plugin3::class, Plugin4::class,
                    Plugin5::class, Plugin6::class, Plugin7::class, Plugin8::class, Plugin9::class,
                )
            }
        }.records

        assertEquals(90 * 11, records.count)
        assertSpread(assertNotNull(records.typedProbeDistance()), records.count)
    }

    @Test
    fun definitions_of_one_class_spread_over_the_getAll_set() {
        val records = module { repeat(count) { single(named("c$it")) { Mark() } } }.records
        val seen = FactoryIdentitySet()
        repeat(records.count) { assertTrue(seen.add(records.factory(it))) }
        repeat(records.count) { assertFalse(seen.add(records.factory(it))) }

        assertSpread(seen.probeDistance(), records.count)
    }
}
