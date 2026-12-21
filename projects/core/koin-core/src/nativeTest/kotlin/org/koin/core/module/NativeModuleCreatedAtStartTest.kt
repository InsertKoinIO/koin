package org.koin.core.module

import org.koin.Simple
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class NativeModuleCreatedAtStartTest {

    @Test
    fun moduleLevelCreatedAtStartIsHonoredByNativeSingle() {
        var created = 0

        koinApplication {
            modules(
                module(createdAtStart = true) {
                    single(Simple.ComponentA::class, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
            createEagerInstances()
        }

        assertEquals(1, created)
    }

    @Test
    fun nativeSingleInNonEagerModuleIsNotCreatedAtStart() {
        var created = 0

        koinApplication {
            modules(
                module {
                    single(Simple.ComponentA::class, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
            createEagerInstances()
        }

        assertEquals(0, created)
    }

    @Test
    fun definitionLevelCreatedAtStartStillWorksInNonEagerModule() {
        var created = 0

        koinApplication {
            modules(
                module {
                    single(Simple.ComponentA::class, createdAtStart = true, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
            createEagerInstances()
        }

        assertEquals(1, created)
    }
}
