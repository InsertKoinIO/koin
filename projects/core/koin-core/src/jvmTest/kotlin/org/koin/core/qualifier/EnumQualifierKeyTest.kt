package org.koin.core.qualifier

import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.koin.dsl.MyNames as DslMyNames

// Same simple name and same entry as org.koin.dsl.MyNames
private enum class MyNames {
    MY_STRING,
}

/**
 * Literal keys, and enums with the same name in two packages: they share a key on JS, which only has simple class names.
 */
class EnumQualifierKeyTest {

    @Test
    fun `key is the full class name and the entry name`() {
        assertEquals("org.koin.core.qualifier.Names1#ENUM_NAME", named(Names1.ENUM_NAME).value)
        assertEquals("org.koin.core.qualifier.Names1#ENUM_NAME", qualifier(Names1.ENUM_NAME).value)
        assertEquals("org.koin.dsl.MyNames#MY_STRING", named(DslMyNames.MY_STRING).value)
    }

    @Test
    fun `enums with the same name in two packages resolve their own instance`() {
        val koin = koinApplication {
            modules(
                module {
                    single(named(MyNames.MY_STRING)) { "qualifier-package" }
                    single(named(DslMyNames.MY_STRING)) { "dsl-package" }
                },
            )
        }.koin

        assertEquals("qualifier-package", koin.get<String>(named(MyNames.MY_STRING)))
        assertEquals("dsl-package", koin.get<String>(named(DslMyNames.MY_STRING)))
    }

    @Test
    fun `key of an entry with a body is built from the enum, not from the class of the entry`() {
        assertEquals("org.koin.core.qualifier.BodyA#ON", named(BodyA.ON).value)
        assertEquals("org.koin.core.qualifier.BodyB#ON", named(BodyB.ON).value)
    }

    @Test
    fun `enum qualifier is not the string the Compiler Plugin writes for an enum annotation argument`() {
        assertNotEquals("org.koin.core.qualifier.Names1.ENUM_NAME", named(Names1.ENUM_NAME).value)
    }
}
