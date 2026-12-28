/*
 * Copyright 2017-Present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.koin.core.definition

import org.koin.core.module.KoinDslMarker
import org.koin.core.parameter.ParametersHolder
import org.koin.core.qualifier.Qualifier
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import org.koin.core.scope.Scope
import org.koin.ext.getFullName
import kotlin.reflect.KClass

/**
 * Koin bean definition
 * main structure to make definition in Koin
 *
 * @author Arnaud Giuliani
 */
@KoinDslMarker
class BeanDefinition<T>(
    val scopeQualifier: Qualifier,
    val primaryType: KClass<*>,
    var qualifier: Qualifier? = null,
    val definition: Definition<T>,
    val kind: Kind,
    secondaryTypes: List<KClass<*>> = emptyList(),
    var allowOverride : Boolean? = null
) {
    /**
     * Deprecated constructor for binary compatibility with Koin 4.1.x
     * This ensures that code compiled against Koin 4.1.x can still run with Koin 4.2.0
     */
    @Deprecated("Binary compatibility constructor - use primary constructor", level = DeprecationLevel.HIDDEN)
    constructor(
        scopeQualifier: Qualifier,
        primaryType: KClass<*>,
        qualifier: Qualifier?,
        definition: Definition<T>,
        kind: Kind,
        secondaryTypes: List<KClass<*>>
    ) : this(scopeQualifier, primaryType, qualifier, definition, kind, secondaryTypes, null)

    // Mutable backing for [secondaryTypes] so DSL functions like `bind()` / `binds()` can
    // append in O(1) instead of allocating a fresh List per call. Initialized from the
    // constructor parameter; assignment via the public setter clears + refills in place.
    //
    // Not lazily allocated, even though most definitions declare no secondary type: the getter
    // must return the same instance across addSecondaryType(), which
    // BeanDefinitionSecondaryTypesTest.getter_is_stable_across_binds pins as a 4.2.2 contract.
    // Handing back a shared emptyList() until the first bind() would break that identity.
    private val _secondaryTypes: MutableList<KClass<*>> =
        if (secondaryTypes.isEmpty()) ArrayList(0) else ArrayList(secondaryTypes)

    var secondaryTypes: List<KClass<*>>
        get() = _secondaryTypes
        set(value) {
            if (value === _secondaryTypes) return
            // Snapshot before clear(): value may be a view (e.g. subList) backed by
            // _secondaryTypes — clearing first would invalidate it mid-copy.
            val snapshot = value.toList()
            _secondaryTypes.clear()
            _secondaryTypes.addAll(snapshot)
        }

    internal fun addSecondaryType(clazz: KClass<*>) {
        _secondaryTypes.add(clazz)
    }

    var callbacks: Callbacks<T> = emptyCallbacks()

    @PublishedApi
    internal var _createdAtStart = false

    override fun toString(): String {
        return buildString {
            append('[')
            append(kind)
            append(": '")
            append(primaryType.getFullName())
            append('\'')
            if (qualifier != null) {
                append(",qualifier:")
                append(qualifier)
            }
            if (scopeQualifier != rootScopeQualifier) {
                append(",scope:")
                append(scopeQualifier)
            }
            if (secondaryTypes.isNotEmpty()) {
                append(",binds:")
                secondaryTypes.joinTo(this, ",") { it.getFullName() }
            }
            append(']')
        }
    }


    override fun equals(other: Any?): Boolean {
        if (this === other) return true

        other as BeanDefinition<*>

        if (primaryType != other.primaryType) return false
        if (qualifier != other.qualifier) return false
        if (scopeQualifier != other.scopeQualifier) return false

        return true
    }

    inline fun hasType(clazz: KClass<*>): Boolean {
        return primaryType == clazz || secondaryTypes.contains(clazz)
    }

    inline fun `is`(clazz: KClass<*>, qualifier: Qualifier?, scopeDefinition: Qualifier): Boolean {
        return hasType(clazz) && this.qualifier == qualifier && this.scopeQualifier == scopeDefinition
    }

    // Identity hash for identity sets: never runs the qualifiers' code.
    internal fun identityHash(): Int = super.hashCode()

    override fun hashCode(): Int {
        var result = qualifier?.hashCode() ?: 0
        result = 31 * result + primaryType.hashCode()
        result = 31 * result + scopeQualifier.hashCode()
        return result
    }
}

// Callbacks is an immutable data class whose only field defaults to null, so one instance can
// back every definition that declares no onClose. One allocation per definition otherwise.
private val EMPTY_CALLBACKS = Callbacks<Any?>()

@Suppress("UNCHECKED_CAST")
private fun <T> emptyCallbacks(): Callbacks<T> = EMPTY_CALLBACKS as Callbacks<T>

inline fun indexKey(clazz: KClass<*>, typeQualifier: Qualifier?, scopeQualifier: Qualifier): String {
    val className = clazz.getFullName()
    val qualifierValue = typeQualifier?.value ?: ""
    // Presized: keys run 80-120 chars, and the default 16-char StringBuilder grows and copies
    // three times before it fits. scopeQualifier is still appended as an object so a custom
    // Qualifier whose toString() differs from its value keeps producing the same key as before.
    return buildString(className.length + qualifierValue.length + scopeQualifier.value.length + 2) {
        append(className)
        append(':')
        append(qualifierValue)
        append(':')
        append(scopeQualifier)
    }
}

enum class Kind {
    Singleton, Factory, Scoped
}

typealias IndexKey = String
typealias Definition<T> = Scope.(ParametersHolder) -> T

inline fun <reified T> _createDefinition(
    kind: Kind = Kind.Singleton,
    qualifier: Qualifier? = null,
    noinline definition: Definition<T>,
    secondaryTypes: List<KClass<*>> = emptyList(),
    scopeQualifier: Qualifier,
): BeanDefinition<T> {
    return BeanDefinition(
        scopeQualifier,
        T::class,
        qualifier,
        definition,
        kind,
        secondaryTypes = secondaryTypes,
    )
}

inline fun <reified T> _createDeclaredDefinition(
    kind: Kind = Kind.Singleton,
    qualifier: Qualifier? = null,
    secondaryTypes: List<KClass<*>> = emptyList(),
    scopeQualifier: Qualifier,
): BeanDefinition<T> {
    return BeanDefinition(
        scopeQualifier,
        T::class,
        qualifier,
        { error("declared instance error ") },
        kind,
        secondaryTypes = secondaryTypes,
    )
}
