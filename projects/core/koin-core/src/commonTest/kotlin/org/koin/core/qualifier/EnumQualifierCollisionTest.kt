package org.koin.core.qualifier

import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.mp.KoinPlatformTools
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

enum class Names1 {
    ENUM_NAME,
}

enum class Names2 {
    ENUM_NAME,
}

@Suppress("EnumEntryName")
private enum class CaseOnly {
    Default,
    default,
}

private enum class WithBody {
    ENTRY {
        override fun toString() = "custom"
    },
}

// Used in jvmTest too, for the literal keys
internal enum class BodyA {
    ON {
        override fun toString() = "a"
    },
}

internal enum class BodyB {
    ON {
        override fun toString() = "b"
    },
}

class EnumQualifierCollisionTest {

    @Test
    fun enum_qualifiers_with_the_same_constant_name_are_not_equal() {
        val qualifier1 = named(Names1.ENUM_NAME)
        val qualifier2 = named(Names2.ENUM_NAME)

        assertNotEquals(qualifier1, qualifier2)
        assertEquals("${KoinPlatformTools.getClassFullNameOrNull(Names1::class)}#ENUM_NAME", qualifier1.value)
        assertEquals("${KoinPlatformTools.getClassFullNameOrNull(Names2::class)}#ENUM_NAME", qualifier2.value)
    }

    @Test
    fun resolves_the_instance_for_the_matching_enum_qualifier() {
        val koin = koinApplication {
            modules(
                module {
                    single(named(Names1.ENUM_NAME)) { "from-names1" }
                    single(named(Names2.ENUM_NAME)) { "from-names2" }
                },
            )
        }.koin

        assertEquals("from-names1", koin.get<String>(named(Names1.ENUM_NAME)))
        assertEquals("from-names2", koin.get<String>(named(Names2.ENUM_NAME)))
    }

    @Test
    fun entries_that_differ_only_by_case_are_not_equal() {
        assertNotEquals(named(CaseOnly.Default), named(CaseOnly.default))
    }

    @Test
    fun an_entry_with_a_body_and_its_own_to_string_resolves() {
        val koin = koinApplication {
            modules(
                module {
                    single(named(WithBody.ENTRY)) { "with-body" }
                },
            )
        }.koin

        assertEquals("with-body", koin.get<String>(named(WithBody.ENTRY)))
        assertEquals("ENTRY", named(WithBody.ENTRY).value.substringAfter('#'))
    }

    @Test
    fun entries_with_a_body_in_two_enums_resolve_their_own_instance() {
        val koin = koinApplication {
            modules(
                module {
                    single(named(BodyA.ON)) { "from-a" }
                    single(named(BodyB.ON)) { "from-b" }
                },
            )
        }.koin

        assertEquals("from-a", koin.get<String>(named(BodyA.ON)))
        assertEquals("from-b", koin.get<String>(named(BodyB.ON)))
    }

    @Test
    fun a_string_qualifier_does_not_match_an_enum_qualifier() {
        val enumQualifier: Qualifier = named(Names1.ENUM_NAME)

        assertNotEquals(named("enum_name"), enumQualifier)
        assertNotEquals(named("ENUM_NAME"), enumQualifier)
    }
}
