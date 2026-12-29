package org.koin.core.instance

import org.koin.Simple
import org.koin.core.Koin
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

// A single dropped, or resolved, by its own definition or its own onClose: one thread, no race.
class SingleInstanceReentrancyTest {

    @Test
    fun a_definition_that_unloads_its_own_module_has_its_instance_closed() {
        val closed = mutableListOf<Simple.ComponentA?>()
        var unloadItself = true
        lateinit var loaded: Module
        loaded = module {
            single {
                if (unloadItself) getKoin().unloadModules(listOf(loaded))
                Simple.ComponentA()
            } onClose { closed += it }
        }
        val koin = koinApplication { modules(loaded) }.koin

        val created = koin.get<Simple.ComponentA>()

        assertEquals(listOf<Simple.ComponentA?>(created), closed)
        assertNull(koin.getOrNull<Simple.ComponentA>(), "the unload must have unlinked the definition")

        unloadItself = false
        koin.loadModules(listOf(loaded))
        assertNotSame(created, koin.get<Simple.ComponentA>(), "a closed instance must not come back with its module")
    }

    @Test
    fun an_onClose_that_resolves_its_own_single_gets_the_instance_being_closed() {
        lateinit var koin: Koin
        var resolved: Simple.ComponentA? = null
        val loaded = module { single { Simple.ComponentA() } onClose { resolved = koin.get<Simple.ComponentA>() } }
        koin = koinApplication { modules(loaded) }.koin
        val instance = koin.get<Simple.ComponentA>()

        koin.unloadModules(listOf(loaded))

        assertSame(instance, resolved)
    }
}
