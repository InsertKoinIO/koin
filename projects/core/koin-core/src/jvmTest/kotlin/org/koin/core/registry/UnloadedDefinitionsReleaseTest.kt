package org.koin.core.registry

import org.koin.Simple
import org.koin.core.Koin
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals

// What the definitions of an unloaded module captured must be collectable while Koin lives on.
class UnloadedDefinitionsReleaseTest {

    private class Screen
    private class ScreenState(val screen: Screen)

    private val screens = mutableListOf<WeakReference<Screen>>()

    private fun screenModule(id: Int, variants: Int = 1): Module {
        val screen = Screen().also { screens += WeakReference(it) }
        return module { repeat(variants) { variant -> single(named("screen$id-$variant")) { ScreenState(screen) } } }
    }

    private fun heldScreens(): Int {
        repeat(MAX_COLLECTIONS) {
            if (screens.all { it.get() == null }) return 0
            System.gc()
            Thread.sleep(10)
        }
        return screens.count { it.get() != null }
    }

    private fun koinWithOneScreenState(): Koin =
        koinApplication { modules(module { single(named("main")) { ScreenState(Screen()) } }) }.koin

    private fun loadThenUnload(koin: Koin, variants: Int) {
        val feature = screenModule(id = 0, variants = variants)
        koin.loadModules(listOf(feature))
        koin.unloadModules(listOf(feature))
    }

    // The variants go away while the first screen is shown, then each screen replaces the one before.
    private fun navigateAfterUnloading(koin: Koin, variants: Module, screenCount: Int) {
        var current = screenModule(0)
        koin.loadModules(listOf(variants, current))
        koin.unloadModules(listOf(variants))
        for (id in 1 until screenCount) {
            val next = screenModule(id)
            koin.loadModules(listOf(next))
            koin.unloadModules(listOf(current))
            current = next
        }
        koin.unloadModules(listOf(current))
    }

    @Test
    fun a_few_unloaded_variants_of_a_class_still_in_use_are_released() {
        val koin = koinWithOneScreenState()

        loadThenUnload(koin, variants = 3)

        assertEquals(0, heldScreens())
        koin.get<ScreenState>(named("main"))
    }

    @Test
    fun many_unloaded_variants_of_a_class_still_in_use_are_released() {
        val koin = koinWithOneScreenState()

        loadThenUnload(koin, variants = 20)

        assertEquals(0, heldScreens())
        koin.get<ScreenState>(named("main"))
    }

    @Test
    fun the_first_variant_of_a_class_is_released_while_many_others_stay() {
        val koin = koinApplication { }.koin
        fun loadFirstThenUnloadIt() {
            val first = screenModule(0)
            koin.loadModules(listOf(first, module { repeat(20) { id -> single(named("other$id")) { ScreenState(Screen()) } } }))
            koin.unloadModules(listOf(first))
        }

        loadFirstThenUnloadIt()

        assertEquals(0, heldScreens())
        koin.get<ScreenState>(named("other0"))
    }

    @Test
    fun screens_loaded_one_after_the_other_are_released_once_many_variants_were_unloaded() {
        val koin = koinApplication { modules(module { single(named("main")) { Simple.MySingle(-1) } }) }.koin
        val variants = module { repeat(20) { id -> single(named("v$id")) { Simple.MySingle(id) } } }

        navigateAfterUnloading(koin, variants, screenCount = 10)

        assertEquals(0, heldScreens())
        assertEquals(-1, koin.get<Simple.MySingle>(named("main")).id)
    }

    private companion object {
        const val MAX_COLLECTIONS = 30
    }
}
