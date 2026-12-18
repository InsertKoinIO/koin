package org.koin.core.registry

import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

// A reader resolving while a module loads gets nothing yet, or the definition the module keeps: never one it replaced.
class DuplicateKeyConcurrentReadTest {

    private class Mark(val name: String)

    @Test
    fun a_reader_never_gets_a_definition_replaced_in_the_same_module() {
        repeat(ROUNDS) {
            val koin = koinApplication { }.koin
            val module = module {
                single { Mark("replaced") }
                repeat(SPACING_DEFINITIONS) { id -> single(named("spacing$id")) { Mark("spacing") } }
                single { Mark("kept") }
            }
            val seen = mutableSetOf<String>()
            val loading = AtomicBoolean(true)
            val started = CountDownLatch(1)
            val reader = thread {
                started.countDown()
                while (loading.get()) koin.getOrNull<Mark>()?.let { seen += it.name }
            }
            started.await()

            koin.loadModules(listOf(module))
            loading.set(false)
            reader.join()

            assertEquals(emptySet(), seen - "kept")
        }
    }

    private companion object {
        const val ROUNDS = 5
        const val SPACING_DEFINITIONS = 30_000
    }
}
