package org.koin.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

// #2470: only the first declare of a type can race, as it creates the factory all the scopes share. Hence a new Koin per
// round. ScopeDeclareRaceTest forces that race on the JVM, this one also runs on native.
class ScopeDeclareConcurrencyTest {

    class DynamicInjectable(val value: String)
    class ScopeTestClass(val injected: DynamicInjectable)

    @Test
    fun each_scope_resolves_the_value_it_declared_in_parallel(): TestResult {
        val scopeQualifier = named("MyScope")

        return runTest {
            repeat(ROUNDS) {
                val koin = koinApplication {
                    modules(module { scope(scopeQualifier) { scoped { ScopeTestClass(get()) } } })
                }.koin
                val scopes = List(SCOPES) { x -> koin.createScope("scope-$x", scopeQualifier) }
                val start = CompletableDeferred<Unit>()

                // Undispatched: every task is already waiting when they are all let go
                val tasks = scopes.mapIndexed { x, scope ->
                    async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                        start.await()
                        scope.declare(DynamicInjectable("value-$x"))

                        assertEquals("value-$x", scope.get<ScopeTestClass>().injected.value)
                    }
                }
                start.complete(Unit)
                tasks.awaitAll()
            }
        }
    }

    private companion object {
        const val ROUNDS = 200
        const val SCOPES = 20
    }
}
