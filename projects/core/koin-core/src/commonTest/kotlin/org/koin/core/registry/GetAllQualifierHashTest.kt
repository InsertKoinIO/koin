package org.koin.core.registry

import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.QualifierValue
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

// getAll() tells a definition seen under several keys by identity, and runs no qualifier code for it.
class GetAllQualifierHashTest {

    private class Mark

    private class CountingQualifier : Qualifier {
        override val value: QualifierValue = "counted"
        var hashCalls = 0

        override fun hashCode(): Int {
            hashCalls++
            return 7
        }

        override fun equals(other: Any?): Boolean = other === this
    }

    @Test
    fun getAll_calls_no_qualifier_hashCode() {
        val qualifier = CountingQualifier()
        val koin = koinApplication { modules(module { single(qualifier) { Mark() } bind Any::class }) }.koin
        qualifier.hashCalls = 0

        val all = koin.getAll<Any>()

        assertEquals(1, all.size)
        assertEquals(0, qualifier.hashCalls)
    }
}
