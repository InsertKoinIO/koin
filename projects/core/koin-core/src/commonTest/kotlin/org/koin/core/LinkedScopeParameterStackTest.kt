package org.koin.core

import org.koin.core.error.InstanceCreationException
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Parameters passed to a definition that is resolved through a linked scope are only
 * stacked on that scope for the time of the creation, whether it succeeds or throws.
 *
 * @author Romain Boisselle
 */
class LinkedScopeParameterStackTest {

    private class Label(val value: String)
    private class Outer(val label: Label)
    private class Component(val injected: Label, val lookedUp: Label)
    private class FailingComponent(val label: Label) {
        init {
            error("creation failure")
        }
    }

    private val childScope = named("child")
    private val parentScope = named("parent")

    @Test
    fun parameters_are_removed_when_a_root_single_fails_through_a_child_scope() {
        val koin = koinApplication {
            modules(
                module {
                    single { Label("definition") }
                    single { (label: Label) -> FailingComponent(label) }
                    scope(childScope) {}
                },
            )
        }.koin
        val child = koin.createScope("child", childScope)

        assertFailsWith<InstanceCreationException> {
            child.get<FailingComponent> { parametersOf(Label("parameter")) }
        }

        assertEquals("definition", koin.get<Label>().value)
    }

    @Test
    fun parameters_are_removed_when_a_factory_fails_in_a_linked_parent_scope() {
        var readBeforeFailure: Label? = null
        val koin = koinApplication {
            modules(
                module {
                    single { Label("definition") }
                    scope(parentScope) {
                        factory<Component> {
                            readBeforeFailure = get<Label>()
                            throw Error("creation failure")
                        }
                    }
                    scope(childScope) {}
                },
            )
        }.koin
        val parent = koin.createScope("parent", parentScope)
        val child = koin.createScope("child", childScope)
        child.linkTo(parent)

        assertFailsWith<Error> {
            child.get<Component> { parametersOf(Label("parameter")) }
        }

        assertEquals("parameter", readBeforeFailure?.value)
        assertEquals("definition", parent.get<Label>().value)
    }

    @Test
    fun parameters_are_visible_during_creation_through_a_linked_scope_then_removed() {
        val koin = koinApplication {
            modules(
                module {
                    single { Label("definition") }
                    single { (label: Label) -> Component(label, get()) }
                    scope(childScope) {}
                },
            )
        }.koin
        val child = koin.createScope("child", childScope)

        val component = child.get<Component> { parametersOf(Label("parameter")) }

        assertEquals("parameter", component.injected.value)
        assertEquals("parameter", component.lookedUp.value)
        assertEquals("definition", koin.get<Label>().value)
    }

    @Test
    fun outer_definition_reads_its_own_parameter_after_catching_a_nested_failure() {
        val koin = koinApplication {
            modules(
                module {
                    single { Label("definition") }
                    single { (label: Label) -> FailingComponent(label) }
                    single<Outer> {
                        assertFailsWith<InstanceCreationException> {
                            getScope("child").get<FailingComponent> { parametersOf(Label("inner")) }
                        }
                        Outer(get())
                    }
                    scope(childScope) {}
                },
            )
        }.koin
        koin.createScope("child", childScope)

        val outer = koin.get<Outer> { parametersOf(Label("outer")) }

        assertEquals("outer", outer.label.value)
        assertEquals("definition", koin.get<Label>().value)
    }
}
