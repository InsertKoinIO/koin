package org.koin.core.registry

import org.koin.core.Koin
import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

// A logger is called while a module loads, key by key: what it sees, and what it does, happen in that order.
class LoggerDuringLoadTest {

    private class Mark(val name: String)

    private class ThrowingLogger(level: Level, private val line: String) : Logger(level) {
        var armed = false

        override fun display(level: Level, msg: MESSAGE) {
            if (armed && line in msg) throw IllegalStateException(msg)
        }
    }

    private class DeclaringLogger : Logger(Level.WARNING) {
        lateinit var koin: Koin
        var armed = false

        override fun display(level: Level, msg: MESSAGE) {
            if (!armed || "override" !in msg) return
            armed = false
            koin.declare(Mark("logger"), named("b"))
        }
    }

    private fun koinHoldingB(logger: Logger): Koin =
        koinApplication {
            logger(logger)
            modules(module { single(named("b")) { Mark("initial") } })
        }.koin

    private fun aReplacingBThenC(): Module = module {
        single(named("a")) { Mark("a") }
        single(named("b")) { Mark("replaced") }
        single(named("c")) { Mark("c") }
    }

    @Test
    fun a_debug_logger_that_throws_stops_the_load_before_the_key_it_logs() {
        val logger = ThrowingLogger(Level.DEBUG, "(+) index")
        val koin = koinHoldingB(logger)
        logger.armed = true

        assertFailsWith<IllegalStateException> { koin.loadModules(listOf(aReplacingBThenC())) }

        logger.armed = false
        assertNull(koin.getOrNull<Mark>(named("a")))
        assertEquals("initial", koin.get<Mark>(named("b")).name)
        assertNull(koin.getOrNull<Mark>(named("c")))
    }

    @Test
    fun a_warning_logger_that_throws_stops_the_load_at_the_override() {
        val logger = ThrowingLogger(Level.WARNING, "override")
        val koin = koinHoldingB(logger)
        logger.armed = true

        assertFailsWith<IllegalStateException> { koin.loadModules(listOf(aReplacingBThenC())) }

        logger.armed = false
        assertEquals("a", koin.get<Mark>(named("a")).name)
        assertEquals("initial", koin.get<Mark>(named("b")).name)
        assertNull(koin.getOrNull<Mark>(named("c")))
    }

    @Test
    fun the_module_definition_wins_over_one_declared_by_the_warning_logger() {
        val logger = DeclaringLogger()
        val koin = koinHoldingB(logger)
        logger.koin = koin
        logger.armed = true

        koin.loadModules(listOf(module { single(named("b")) { Mark("module") } }))

        assertEquals("module", koin.get<Mark>(named("b")).name)
    }

    @Test
    fun a_load_without_override_calls_no_warning_logger() {
        val logger = ThrowingLogger(Level.WARNING, "")
        val koin = koinHoldingB(logger)
        logger.armed = true

        koin.loadModules(listOf(module { single(named("a")) { Mark("a") }; single(named("c")) { Mark("c") } }))

        logger.armed = false
        assertEquals("c", koin.get<Mark>(named("c")).name)
    }
}
