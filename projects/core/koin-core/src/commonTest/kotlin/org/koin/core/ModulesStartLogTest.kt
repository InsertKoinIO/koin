package org.koin.core

import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// modules() times the load only for a logger at INFO: the message keeps its text and its millisecond format.
class ModulesStartLogTest {

    class First
    class Second

    private class CollectingLogger(level: Level) : Logger(level) {
        val messages = mutableListOf<Pair<Level, String>>()

        override fun display(level: Level, msg: MESSAGE) {
            messages += level to msg
        }
    }

    private fun startWith(logger: CollectingLogger) = koinApplication {
        logger(logger)
        modules(module { single { First() }; single { Second() } })
    }

    @Test
    fun a_logger_at_info_gets_the_definition_count_and_the_duration_in_milliseconds() {
        val logger = CollectingLogger(Level.INFO)
        startWith(logger)

        val started = logger.messages.filter { it.second.startsWith("Started ") }
        assertEquals(1, started.size)
        assertEquals(Level.INFO, started.single().first)
        assertTrue(Regex("Started 2 definitions in [0-9]+(\\.[0-9]+)? ms").matches(started.single().second), started.single().second)
    }

    @Test
    fun a_logger_above_info_gets_no_start_message_and_the_definitions_are_loaded() {
        val logger = CollectingLogger(Level.WARNING)
        val koin = startWith(logger).koin

        assertTrue(logger.messages.none { it.second.startsWith("Started ") })
        assertNotNull(koin.getOrNull<First>())
        assertNotNull(koin.getOrNull<Second>())
    }
}
