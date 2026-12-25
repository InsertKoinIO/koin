package org.koin.baselineprofile.app

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

class GreetingRepository(private val context: Context) {
    fun greeting(): String = "koin:${context.packageName}"
}

class EagerConfig {
    val tag: String = "eager"
}

class ParameterFormatter(val prefix: String) {
    fun format(value: String): String = "$prefix:$value"
}

class ScopedTracker(private val repository: GreetingRepository) {
    fun label(): String = "scoped:${repository.greeting()}"
}

class MainViewModel(
    private val handle: SavedStateHandle,
    private val repository: GreetingRepository,
    val tag: String,
) : ViewModel() {
    fun summary(): String = "${repository.greeting()}:$tag:${handle.keys().size}"
}

class ComposeViewModel(
    private val repository: GreetingRepository,
) : ViewModel() {
    fun label(): String = "compose-vm:${repository.greeting()}"
}

val qualifiedTag = named("qualified_tag")

private val featureModule = module {
    factory { (prefix: String) -> ParameterFormatter(prefix) }
    single(qualifiedTag) { "qualified" }
}

val appModule = module {
    includes(featureModule)
    single(createdAtStart = true) { EagerConfig() }
    singleOf(::GreetingRepository)
    viewModel { (tag: String) -> MainViewModel(get(), get(), tag) }
    viewModelOf(::ComposeViewModel)
    scope<MainActivity> {
        scoped { ScopedTracker(get()) }
    }
}
