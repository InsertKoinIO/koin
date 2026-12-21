package org.koin.core.instance

import org.koin.Simple
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// get() holds the factory lock while the definition runs, and drop() takes the same lock. A definition
// that unloads its own module drops its factory from the thread that holds the lock: it only returns if
// the lock is reentrant. Unlike a callback resolving the single it closes (that read finds the value
// still set and never takes the lock), this one takes the lock twice.
class SingleInstanceReentrancyTest {

    @Test
    fun a_definition_can_unload_its_own_module_while_it_is_created() {
        lateinit var loaded: Module
        loaded = module {
            single {
                getKoin().unloadModules(listOf(loaded))
                Simple.ComponentA()
            }
        }
        val koin = koinApplication { modules(loaded) }.koin

        val created = koin.getOrNull<Simple.ComponentA>()

        assertNotNull(created, "the creation that unloaded its own module still returns its instance")
        assertNull(koin.getOrNull<Simple.ComponentA>(), "the unload must have completed and unlinked the definition")
    }
}
