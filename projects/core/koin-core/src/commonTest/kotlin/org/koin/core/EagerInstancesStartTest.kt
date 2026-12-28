package org.koin.core

import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// createEagerInstances times the creation only for a logger that prints it: what is created, and what is logged,
// must not depend on that.
class EagerInstancesStartTest {

    private class Eager(created: MutableList<String>) {
        init {
            created += "eager"
        }
    }

    private class CollectingLogger(level: Level) : Logger(level) {
        val messages = mutableListOf<String>()

        override fun display(level: Level, msg: MESSAGE) {
            messages += msg
        }
    }

    private fun startWith(logger: Logger?, created: MutableList<String>): KoinApplication = koinApplication(createEagerInstances = false) {
        if (logger != null) logger(logger)
        modules(module { single(createdAtStart = true) { Eager(created) } })
    }

    @Test
    fun eager_instances_are_created_once_without_a_logger() {
        val created = mutableListOf<String>()
        val application = startWith(logger = null, created)
        assertEquals(emptyList(), created, "created before createEagerInstances()")

        application.createEagerInstances()
        application.createEagerInstances()

        assertEquals(listOf("eager"), created)
    }

    @Test
    fun a_debug_logger_gets_both_messages_and_the_instances() {
        val created = mutableListOf<String>()
        val logger = CollectingLogger(Level.DEBUG)

        startWith(logger, created).createEagerInstances()

        assertEquals(listOf("eager"), created)
        val start = logger.messages.indexOf("Create eager instances ...")
        val end = logger.messages.indexOfFirst { it.startsWith("Created eager instances in ") && it.endsWith(" ms") }
        assertTrue(start >= 0, "no start message in ${logger.messages}")
        assertTrue(end > start, "no timing message after the start message in ${logger.messages}")
    }

    @Test
    fun an_info_logger_gets_no_eager_instances_message() {
        val created = mutableListOf<String>()
        val logger = CollectingLogger(Level.INFO)

        startWith(logger, created).createEagerInstances()

        assertEquals(listOf("eager"), created)
        assertEquals(emptyList(), logger.messages.filter { "eager instances" in it })
    }

    @Test
    fun a_debug_logger_gets_both_messages_without_any_eager_definition() {
        val logger = CollectingLogger(Level.DEBUG)
        val application = koinApplication(createEagerInstances = false) {
            logger(logger)
            modules(module { single { "lazy" } })
        }

        application.createEagerInstances()

        val start = logger.messages.indexOf("Create eager instances ...")
        val end = logger.messages.indexOfFirst { it.startsWith("Created eager instances in ") && it.endsWith(" ms") }
        assertTrue(start >= 0, "no start message in ${logger.messages}")
        assertTrue(end > start, "no timing message after the start message in ${logger.messages}")
    }

    @Test
    fun an_application_without_eager_definitions_starts_and_resolves() {
        val application = koinApplication(createEagerInstances = false) { modules(module { single { "lazy" } }) }

        application.createEagerInstances()

        assertEquals("lazy", application.koin.get<String>())
    }
}
