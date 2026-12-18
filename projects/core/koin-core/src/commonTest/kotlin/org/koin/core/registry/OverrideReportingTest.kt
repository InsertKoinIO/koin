package org.koin.core.registry

import org.koin.Simple
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.indexKey
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.logger.MESSAGE
import org.koin.core.module.Module
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.override
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// What a load reports: one line per key, its overrides, and the definition an override rule refused.
@OptIn(KoinInternalApi::class)
class OverrideReportingTest {

    private class RecordingLogger(level: Level) : Logger(level) {
        val lines = mutableListOf<String>()

        override fun display(level: Level, msg: MESSAGE) {
            if ("index '" in msg) lines += "$level $msg"
        }

        fun reported(): List<String> = lines.map { line -> "${line.substringBefore(' ')} ${line.substringAfter("index '").substringBefore("' -> ")}" }
    }

    private fun key(type: KClass<*>) = indexKey(type, null, rootScopeQualifier)

    private val keyA = key(Simple.ComponentA::class)
    private val keyB = key(Simple.ComponentB::class)
    private val keySingle = key(Simple.MySingle::class)

    private fun koinHolding(module: Module, logger: RecordingLogger) =
        koinApplication {
            logger(logger)
            modules(module)
        }.koin.also { logger.lines.clear() }

    @Test
    fun an_override_is_reported_to_a_warning_logger() {
        val logger = RecordingLogger(Level.WARNING)
        val koin = koinHolding(module { single { Simple.ComponentA() } }, logger)

        koin.loadModules(listOf(module { single { Simple.MySingle(1) }; single { Simple.ComponentA() } }))

        assertEquals(listOf("WARNING $keyA"), logger.reported())
    }

    @Test
    fun a_debug_logger_gets_each_override_just_before_its_key() {
        val logger = RecordingLogger(Level.DEBUG)
        val koin = koinHolding(module { single { Simple.ComponentA() }; single { Simple.MySingle(1) } }, logger)

        koin.loadModules(listOf(module { single { Simple.ComponentA() }; single { Simple.ComponentB(get()) }; single { Simple.MySingle(2) } }))

        val expected = listOf("WARNING $keyA", "DEBUG $keyA", "DEBUG $keyB", "WARNING $keySingle", "DEBUG $keySingle")
        assertEquals(expected, logger.reported())
    }

    @Test
    fun a_key_declared_twice_in_a_module_is_not_an_override() {
        val logger = RecordingLogger(Level.WARNING)
        val koin = koinHolding(module { }, logger)

        koin.loadModules(listOf(module { single { Simple.MySingle(1) }; single { Simple.MySingle(2) } }), allowOverride = false)

        assertEquals(emptyList(), logger.reported())
        assertEquals(2, koin.get<Simple.MySingle>().id)
    }

    @Test
    fun a_key_declared_twice_in_a_module_is_reported_once_with_its_last_definition() {
        val logger = RecordingLogger(Level.DEBUG)
        val koin = koinHolding(module { }, logger)

        koin.loadModules(listOf(module { single { Simple.MySingle(1) }; single { Simple.ComponentA() }; factory { Simple.MySingle(2) } }))

        assertEquals(listOf("DEBUG $keySingle", "DEBUG $keyA"), logger.reported())
        assertTrue("[Factory" in logger.lines.first(), logger.lines.first())
    }

    @Test
    fun a_refused_module_reports_the_keys_loaded_before_the_refusal() {
        val logger = RecordingLogger(Level.DEBUG)
        val koin = koinHolding(module { single { Simple.MySingle(1) } }, logger)
        val refused = module { single { Simple.ComponentA() }; single { Simple.MySingle(2) }; single { Simple.ComponentB(get()) } }

        assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(refused), allowOverride = false) }

        assertEquals(listOf("DEBUG $keyA"), logger.reported())
    }

    @Test
    fun an_override_accepted_before_a_refusal_is_reported_and_stays() {
        val logger = RecordingLogger(Level.WARNING)
        val koin = koinHolding(module { single { Simple.MySingle(1) }; single { Simple.ComponentA() } }, logger)
        val refused = module { single { Simple.MySingle(2) }.override(); single { Simple.ComponentA() } }

        assertFailsWith<DefinitionOverrideException> { koin.loadModules(listOf(refused), allowOverride = false) }

        assertEquals(listOf("WARNING $keySingle"), logger.reported())
        assertEquals(2, koin.get<Simple.MySingle>().id)
    }

    @Test
    fun the_refusal_names_the_refused_definition() {
        val koin = koinApplication { modules(module { single { Simple.ComponentA() } }) }.koin

        val error = assertFailsWith<DefinitionOverrideException> {
            koin.loadModules(listOf(module { factory { Simple.ComponentA() } }), allowOverride = false)
        }

        assertTrue("[Factory" in error.message!!, error.message)
    }

    @Test
    fun an_overridden_eager_definition_is_not_created_without_a_logger() {
        val created = mutableListOf<String>()
        val app = koinApplication(createEagerInstances = false) {
            modules(module { single(createdAtStart = true) { Simple.MySingle(1).also { created += "eager" } } })
            modules(module { single { Simple.MySingle(2).also { created += "override" } } })
        }

        app.createEagerInstances()

        assertEquals(emptyList(), created)
    }
}
