package org.koin.core

import org.koin.Simple
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

// The types a value declared in a scope is registered under.
class ScopeDeclareTypesTest {

    private val session = named("session")

    @Test
    fun a_declared_value_is_listed_under_the_type_it_was_declared_with() {
        val scope = koinApplication { }.koin.createScope("id", session)
        val declared = Simple.Component1()

        scope.declare<Simple.ComponentInterface1>(declared)

        assertSame(declared, scope.getAll<Simple.ComponentInterface1>().single())
        assertEquals(emptyList(), scope.getAll<Simple.Component1>())
    }

    @Test
    fun a_secondary_type_resolves_in_each_scope_that_declares_it() {
        val koin = koinApplication { }.koin
        val scopes = List(3) { id -> koin.createScope("scope$id", session) }
        val declared = scopes.map { Simple.Component1() }

        scopes.forEachIndexed { id, scope ->
            scope.declare(declared[id], secondaryTypes = listOf(Simple.ComponentInterface1::class))
        }

        scopes.forEachIndexed { id, scope -> assertSame(declared[id], scope.getOrNull<Simple.ComponentInterface1>()) }
    }
}
