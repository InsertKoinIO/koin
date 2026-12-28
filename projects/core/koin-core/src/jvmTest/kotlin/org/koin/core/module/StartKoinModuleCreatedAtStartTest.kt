package org.koin.core.module

import org.koin.KoinCoreTest
import org.koin.Simple
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.buildSingle
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The shape of https://github.com/InsertKoinIO/koin/issues/2477: the module is loaded
 * through `startKoin { }`, not through a bare `koinApplication { }`.
 */
class StartKoinModuleCreatedAtStartTest : KoinCoreTest() {

    @Test
    fun start_koin_creates_the_singletons_of_a_module_flagged_created_at_start() {
        var created = 0

        val koin = startKoin {
            modules(
                module(createdAtStart = true) {
                    buildSingle(Simple.ComponentA::class, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
        }.koin

        assertEquals(1, created)

        koin.get<Simple.ComponentA>()
        assertEquals(1, created)
    }

    @Test
    fun start_koin_leaves_the_singletons_of_a_regular_module_lazy() {
        var created = 0

        val koin = startKoin {
            modules(
                module {
                    buildSingle(Simple.ComponentA::class, definition = {
                        created++
                        Simple.ComponentA()
                    })
                },
            )
        }.koin

        assertEquals(0, created)

        koin.get<Simple.ComponentA>()
        assertEquals(1, created)
    }
}
