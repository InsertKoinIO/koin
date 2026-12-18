package org.koin.ext

import org.koin.Simple
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class ClassFullNameTest {

    class Nested

    @Test
    fun full_name_is_the_jvm_binary_name() {
        assertEquals("org.koin.Simple\$ComponentA", Simple.ComponentA::class.getFullName())
        assertEquals("org.koin.ext.ClassFullNameTest\$Nested", Nested::class.getFullName())
    }

    @Test
    fun primitive_and_boxed_class_share_one_name() {
        val primitive = Int::class.java.kotlin
        val boxed = Int::class.javaObjectType.kotlin

        assertEquals(primitive.getFullName(), boxed.getFullName())
    }

    @Test
    fun a_definition_declared_on_the_boxed_type_resolves_from_the_primitive_class() {
        val koin = koinApplication { modules(module { single { 42 } }) }.koin

        assertEquals(42, koin.get<Int>(Int::class.java.kotlin))
        assertEquals(42, koin.get<Int>(Int::class.javaObjectType.kotlin))
    }
}
