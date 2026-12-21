package org.koin.core.instance

import org.koin.Simple
import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

// Unloading or closing says it waits for a creation only when one is in progress. The case where it
// does is in SingleInstanceUnloadRaceTest, which needs a second thread.
class DropWithoutWaitingLogTest {

    @Test
    fun unloading_a_created_single_says_nothing_about_waiting() {
        val logger = CollectingLogger()
        val loaded = module { single { Simple.ComponentA() } }
        val koin = koinApplication { logger(logger); modules(loaded) }.koin
        koin.get<Simple.ComponentA>()

        koin.unloadModules(listOf(loaded))

        assertEquals(emptyList(), logger.waiting())
    }

    @Test
    fun closing_with_a_single_never_created_says_nothing_about_waiting() {
        val logger = CollectingLogger()
        val koin = koinApplication { logger(logger); modules(module { single { Simple.ComponentA() } }) }.koin

        koin.close()

        assertEquals(emptyList(), logger.waiting())
    }

    private class CollectingLogger : Logger(Level.DEBUG) {
        private val messages = mutableListOf<String>()

        fun waiting() = messages.filter { "waiting" in it }

        override fun display(level: Level, msg: MESSAGE) {
            messages += msg
        }
    }
}
