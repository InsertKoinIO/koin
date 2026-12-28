package org.koin.core.module

import org.koin.Simple
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class NativeModuleCreatedAtStartTest {

    @Test
    fun module_level_created_at_start_is_honored_by_native_single() {
        var created = 0

        val app = koinApplication(createEagerInstances = false) {
            modules(
                module(createdAtStart = true) {
                    single(Simple.ComponentA::class, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
        }
        assertEquals(0, created)

        app.createEagerInstances()
        assertEquals(1, created)
    }

    @Test
    fun native_single_in_non_eager_module_is_not_created_at_start() {
        var created = 0

        val app = koinApplication(createEagerInstances = false) {
            modules(
                module {
                    single(Simple.ComponentA::class, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
        }

        app.createEagerInstances()
        assertEquals(0, created)

        app.koin.get<Simple.ComponentA>()
        assertEquals(1, created)
    }

    @Test
    fun definition_level_created_at_start_still_works_in_non_eager_module() {
        var created = 0

        val app = koinApplication(createEagerInstances = false) {
            modules(
                module {
                    single(Simple.ComponentA::class, createdAtStart = true, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
        }
        assertEquals(0, created)

        app.createEagerInstances()
        assertEquals(1, created)
    }
}
