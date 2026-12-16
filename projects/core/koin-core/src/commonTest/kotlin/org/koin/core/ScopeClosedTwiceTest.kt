package org.koin.core

import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScopeClosedTwiceTest {

    private class UserData

    private val session = named("session")
    private val released = mutableListOf<UserData?>()
    private val koin = koinApplication {
        modules(module { scope(session) { scoped { UserData() } onClose { released += it } } })
    }.koin

    @Test
    fun closing_the_previous_session_again_keeps_the_new_session_registered() {
        val previous = koin.createScope("user-42", session)
        previous.close()
        val current = koin.createScope("user-42", session)

        previous.close()

        assertSame(current, koin.getScopeOrNull("user-42"))
    }

    @Test
    fun closing_the_previous_session_again_keeps_the_instances_of_the_new_session() {
        val previous = koin.createScope("user-42", session)
        previous.close()
        val current = koin.createScope("user-42", session)
        val currentData = current.get<UserData>()
        released.clear()

        previous.close()

        assertTrue(released.isEmpty(), "released: $released")
        assertSame(currentData, current.get())
    }

    @Test
    fun use_block_that_closes_and_reopens_a_session_keeps_the_new_session() {
        val previous = koin.createScope("user-42", session)

        val current = previous.use {
            it.close()
            koin.createScope("user-42", session)
        }

        assertSame(current, koin.getScopeOrNull("user-42"))
    }

    @Test
    fun closing_a_scope_already_deleted_by_id_still_releases_its_instances() {
        val scope = koin.createScope("user-42", session)
        koin.deleteScope("user-42")
        val data = scope.get<UserData>()
        released.clear()

        scope.close()

        assertEquals(listOf<UserData?>(data), released)
    }
}
