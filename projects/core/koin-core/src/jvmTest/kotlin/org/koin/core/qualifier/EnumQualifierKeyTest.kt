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

private enum class BodyA {
    ON {
        override fun label() = "a"
    };

    abstract fun label(): String
}

private enum class BodyB {
    ON {
        override fun label() = "b"
    };

    abstract fun label(): String
}

/**
 * Literal keys: JS and Wasm only have simple class names, so these cases hold where full names exist.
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
    fun `entries with a body in two enums give two qualifiers`() {
        assertNotEquals(named(BodyA.ON), named(BodyB.ON))
    }

    @Test
    fun `enum qualifier is not the string the Compiler Plugin writes for an enum annotation argument`() {
        assertNotEquals("org.koin.core.qualifier.Names1.ENUM_NAME", named(Names1.ENUM_NAME).value)
    }
}
