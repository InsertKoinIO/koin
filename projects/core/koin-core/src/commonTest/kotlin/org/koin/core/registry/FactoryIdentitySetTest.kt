package org.koin.core.registry

import org.koin.Simple
import org.koin.core.definition.BeanDefinition
import org.koin.core.definition.Kind
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.qualifier.named
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FactoryIdentitySetTest {

    private fun factoryOf(qualifier: String? = null) = SingleInstanceFactory(
        BeanDefinition(rootScopeQualifier, Simple.ComponentA::class, qualifier?.let { named(it) }, { Simple.ComponentA() }, Kind.Singleton),
    )

    @Test
    fun a_factory_is_added_once() {
        val set = FactoryIdentitySet()
        val factory = factoryOf()

        assertTrue(set.add(factory))
        assertFalse(set.add(factory))
    }

    @Test
    fun factories_with_equal_definitions_are_distinct() {
        val set = FactoryIdentitySet()
        val first = factoryOf()
        val second = factoryOf()
        assertEquals(first.beanDefinition, second.beanDefinition)

        assertTrue(set.add(first))
        assertTrue(set.add(second))
        assertFalse(set.add(first))
        assertFalse(set.add(second))
    }

    @Test
    fun every_factory_stays_found_as_the_set_grows() {
        val set = FactoryIdentitySet()
        val factories = List(500) { id -> factoryOf(if (id % 3 == 0) null else "q${id % 7}") }

        factories.forEach { assertTrue(set.add(it)) }
        factories.forEach { assertFalse(set.add(it)) }
    }
}
