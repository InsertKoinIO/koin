package org.koin.core

import org.koin.core.error.InstanceCreationException
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

/**
 * A [CancellationException] thrown while creating an instance must reach the caller as is.
 * Wrapping it in [InstanceCreationException] turns a cancellation (for example a `withTimeout`
 * inside a definition) into a failure, which coroutine machinery then treats as a crash.
 */
class CancellationExceptionTest {

    private class Dependency
    private class Dependent(val dependency: Dependency)

    @Test
    fun cancellation_from_single_is_not_wrapped() {
        val cancellation = CancellationException("cancelled")
        val koin = koinApplication {
            modules(module { single<Dependency> { throw cancellation } })
        }.koin

        val thrown = assertFailsWith<CancellationException> { koin.get<Dependency>() }
        assertSame(cancellation, thrown)
    }

    @Test
    fun cancellation_from_factory_is_not_wrapped() {
        val cancellation = CancellationException("cancelled")
        val koin = koinApplication {
            modules(module { factory<Dependency> { throw cancellation } })
        }.koin

        assertSame(cancellation, assertFailsWith<CancellationException> { koin.get<Dependency>() })
    }

    @Test
    fun cancellation_from_scoped_is_not_wrapped() {
        val cancellation = CancellationException("cancelled")
        val scopeName = named("request")
        val koin = koinApplication {
            modules(module { scope(scopeName) { scoped<Dependency> { throw cancellation } } })
        }.koin
        val scope = koin.createScope("request-1", scopeName)

        assertSame(cancellation, assertFailsWith<CancellationException> { scope.get<Dependency>() })
    }

    @Test
    fun cancellation_from_dependency_propagates_through_dependents() {
        val cancellation = CancellationException("cancelled")
        val koin = koinApplication {
            modules(
                module {
                    single<Dependency> { throw cancellation }
                    single { Dependent(get()) }
                },
            )
        }.koin

        assertSame(cancellation, assertFailsWith<CancellationException> { koin.get<Dependent>() })
    }

    @Test
    fun other_exceptions_are_still_wrapped() {
        val failure = IllegalStateException("failed")
        val koin = koinApplication {
            modules(module { single<Dependency> { throw failure } })
        }.koin

        val thrown = assertFailsWith<InstanceCreationException> { koin.get<Dependency>() }
        assertSame(failure, thrown.cause)
    }

    @Test
    fun single_is_created_on_next_request_after_cancellation() {
        var attempts = 0
        val koin = koinApplication {
            modules(
                module {
                    single {
                        attempts++
                        if (attempts == 1) throw CancellationException("cancelled")
                        Dependency()
                    }
                },
            )
        }.koin

        assertFailsWith<CancellationException> { koin.get<Dependency>() }
        assertIs<Dependency>(koin.get<Dependency>())
        assertEquals(2, attempts)
    }
}
