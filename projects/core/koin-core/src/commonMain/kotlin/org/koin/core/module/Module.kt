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
package org.koin.core.module

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.*
import org.koin.core.error.DefinitionOverrideException
import org.koin.core.instance.FactoryInstanceFactory
import org.koin.core.instance.InstanceFactory
import org.koin.core.instance.ScopedInstanceFactory
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.TypeQualifier
import org.koin.core.registry.IndexRecords
import org.koin.core.registry.ScopeRegistry.Companion.rootScopeQualifier
import org.koin.dsl.ScopeDSL
import org.koin.ext.getFullName
import org.koin.mp.KoinPlatformTools
import org.koin.mp.Lockable
import org.koin.mp.withLockInline
import org.koin.mp.generateId
import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

// Guards the first read of a module's lazy members: two first readers must get the same value.
private val moduleStateLock = Lockable()

/**
 * Koin Module
 * Gather/help compose Koin definitions
 *
 * @author Arnaud Giuliani
 */
@OptIn(KoinInternalApi::class)
@KoinDslMarker
class Module(

    @PublishedApi
    internal val _createdAtStart: Boolean = false,
) {
    @Volatile
    private var generatedId: String? = null

    // Generated on first read: nothing at startup reads it, and a random id per module is not free
    val id: String
        get() = generatedId ?: moduleStateLock.withLockInline { generatedId ?: KoinPlatformTools.generateId().also { generatedId = it } }

    // Created on first use: most modules declare no eager definition, scope or include. Volatile: a module built
    // on one thread is often loaded on another.
    @Volatile
    private var _eagerInstances: LinkedHashSet<SingleInstanceFactory<*>>? = null

    var eagerInstances: LinkedHashSet<SingleInstanceFactory<*>>
        get() = _eagerInstances ?: moduleStateLock.withLockInline {
            _eagerInstances ?: LinkedHashSet<SingleInstanceFactory<*>>().also { _eagerInstances = it }
        }
        internal set(value) {
            _eagerInstances = value
        }

    internal val eagerInstancesOrNull: Set<SingleInstanceFactory<*>>?
        get() = _eagerInstances

    // The registry loads from these, so no String key is built unless [mappings] is read. Once it is, the map is the
    // module's index and the records are dropped: they would keep what a caller removes from the map.
    @Volatile
    internal var records = IndexRecords()
        private set

    @Volatile
    private var materializedMappings: LinkedHashMap<IndexKey, InstanceFactory<*>>? = null

    // Once read, the returned map is the module's index: callers can keep it and change it.
    @KoinInternalApi
    val mappings: LinkedHashMap<IndexKey, InstanceFactory<*>>
        get() = materializedMappings ?: moduleStateLock.withLockInline { materializedMappings ?: materializeMappings() }

    internal val mappingsOrNull: LinkedHashMap<IndexKey, InstanceFactory<*>>?
        get() = materializedMappings

    val isLoaded: Boolean
        get() {
            val held = records
            return materializedMappings?.isNotEmpty() ?: (held.count > 0)
        }

    private fun materializeMappings(): LinkedHashMap<IndexKey, InstanceFactory<*>> {
        val held = records
        val keyed = LinkedHashMap<IndexKey, InstanceFactory<*>>()
        for (record in 0 until held.count) keyed[held.key(record)] = held.factory(record)
        // Published before the records go: a reader still holding them has every key.
        materializedMappings = keyed
        records = IndexRecords()
        return keyed
    }

    @Volatile
    private var _scopes: LinkedHashSet<Qualifier>? = null

    @KoinInternalApi
    val scopes: LinkedHashSet<Qualifier>
        get() = _scopes ?: moduleStateLock.withLockInline { _scopes ?: LinkedHashSet<Qualifier>().also { _scopes = it } }

    internal val scopesOrNull: Set<Qualifier>?
        get() = _scopes

    @Volatile
    private var _includedModules: MutableList<Module>? = null

    @KoinInternalApi
    val includedModules: MutableList<Module>
        get() = _includedModules ?: moduleStateLock.withLockInline { _includedModules ?: ArrayList<Module>().also { _includedModules = it } }

    internal val includedModulesOrNull: List<Module>?
        get() = _includedModules

    /**
     * A collection of [Module] from which the current [Module] is compose.
     * Duplicated modules are ignored.
     */
    fun includes(vararg module: Module) {
        includedModules.addAll(module)
    }

    /**
     * A collection of [Module] from which the current [Module] is compose.
     * Duplicated modules are ignored.
     */
    fun includes(module: Collection<Module>) {
        includedModules.addAll(module)
    }

    /**
     * Declare a group a scoped definition with a given scope qualifier
     * @param qualifier
     */
    @KoinDslMarker
    fun scope(qualifier: Qualifier, scopeSet: ScopeDSL.() -> Unit) {
        ScopeDSL(qualifier, this).apply(scopeSet)
        scopes.add(qualifier)
    }

    /**
     * Class Typed Scope
     */
    @KoinDslMarker
    inline fun <reified T> scope(scopeSet: ScopeDSL.() -> Unit) {
        val qualifier = TypeQualifier(T::class)
        ScopeDSL(qualifier, this).apply(scopeSet)
        scopes.add(qualifier)
    }

    /**
     * Declare a Single definition
     * @param qualifier
     * @param createdAtStart
     * @param definition - definition function
     */
    inline fun <reified T> single(
        qualifier: Qualifier? = null,
        createdAtStart: Boolean = false,
        noinline definition: Definition<T>,
    ): KoinDefinition<T> {
        val factory = _singleInstanceFactory(qualifier, definition)
        indexPrimaryType(factory)
        if (createdAtStart || this._createdAtStart) {
            prepareForCreationAtStart(factory)
        }
        return KoinDefinition(this, factory)
    }

    @KoinInternalApi
    fun indexPrimaryType(instanceFactory: InstanceFactory<*>) {
        indexType(instanceFactory.beanDefinition.primaryType, instanceFactory)
    }

    @KoinInternalApi
    fun indexSecondaryTypes(instanceFactory: InstanceFactory<*>) {
        // By index: one iterator per bind() adds up on large graphs.
        val types = instanceFactory.beanDefinition.secondaryTypes
        for (i in types.indices) indexType(types[i], instanceFactory)
    }

    // Qualifier and scope are read now: a later change of the definition's qualifier leaves this record as it is.
    internal fun indexType(clazz: KClass<*>, instanceFactory: InstanceFactory<*>) {
        val def = instanceFactory.beanDefinition
        val keyed = materializedMappings
        if (keyed != null) {
            keyed[indexKey(clazz, def.qualifier, def.scopeQualifier)] = instanceFactory
            return
        }
        records.add(clazz.getFullName(), def.qualifier?.value ?: "", def.scopeQualifier.toString(), instanceFactory)
    }

    @KoinInternalApi
    fun prepareForCreationAtStart(instanceFactory: SingleInstanceFactory<*>) {
        eagerInstances.add(instanceFactory)
    }

    @PublishedApi
    internal fun saveMapping(mapping: IndexKey, factory: InstanceFactory<*>) {
        val keyed = materializedMappings
        if (keyed != null) {
            keyed[mapping] = factory
            return
        }
        records.addWholeKey(mapping, factory)
    }

    /**
     * Declare a Factory definition
     * @param qualifier
     * @param definition - definition function
     */
    inline fun <reified T> factory(
        qualifier: Qualifier? = null,
        noinline definition: Definition<T>,
    ): KoinDefinition<T> {
        return factory(qualifier, definition, rootScopeQualifier)
    }

    @PublishedApi
    internal inline fun <reified T> factory(
        qualifier: Qualifier? = null,
        noinline definition: Definition<T>,
        scopeQualifier: Qualifier,
    ): KoinDefinition<T> {
        val factory = _factoryInstanceFactory(qualifier, definition, scopeQualifier)
        indexPrimaryType(factory)
        return KoinDefinition(this, factory)
    }

    /**
     * Help write list of Modules
     */
    operator fun plus(module: Module) = listOf(this, module)

    /**
     * Help write list of Modules
     */
    operator fun plus(modules: List<Module>) = listOf(this) + modules

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Module) return false
        return id == other.id
    }

    // Two modules are equal only when they are the same instance (ids are unique), so the identity hash is consistent with equals
    override fun hashCode(): Int {
        return super.hashCode()
    }
}

/**
 * Deprecated function for binary compatibility with Koin 4.1.x
 * This ensures that inlined code compiled against Koin 4.1.x can still run with Koin 4.2.0
 */
@Deprecated(
    message = "Renamed to throwOverrideError for clarity",
    replaceWith = ReplaceWith("throwOverrideError(factory, mapping)"),
    level = DeprecationLevel.HIDDEN
)
@PublishedApi
internal fun overrideError(
    factory: InstanceFactory<*>,
    mapping: IndexKey,
) {
    throwOverrideError(factory, mapping)
}

@PublishedApi
internal fun throwOverrideError(
    factory: InstanceFactory<*>,
    mapping: IndexKey,
) {
    throw DefinitionOverrideException("Already existing definition for ${factory.beanDefinition} at $mapping")
}

@KoinInternalApi
inline fun <reified T> _singleInstanceFactory(
    qualifier: Qualifier? = null,
    noinline definition: Definition<T>,
    scopeQualifier: Qualifier = rootScopeQualifier,
): SingleInstanceFactory<T> {
    val def = _createDefinition(Kind.Singleton, qualifier, definition, scopeQualifier = scopeQualifier)
    return SingleInstanceFactory(def)
}

@KoinInternalApi
inline fun <reified T> _factoryInstanceFactory(
    qualifier: Qualifier? = null,
    noinline definition: Definition<T>,
    scopeQualifier: Qualifier = rootScopeQualifier,
): FactoryInstanceFactory<T> {
    val def = _createDefinition(Kind.Factory, qualifier, definition, scopeQualifier = scopeQualifier)
    return FactoryInstanceFactory(def)
}

@KoinInternalApi
inline fun <reified T> _scopedInstanceFactory(
    qualifier: Qualifier? = null,
    noinline definition: Definition<T>,
    scopeQualifier: Qualifier,
): ScopedInstanceFactory<T> {
    val def = _createDefinition(Kind.Scoped, qualifier, definition, scopeQualifier = scopeQualifier)
    return ScopedInstanceFactory(def)
}

/**
 * Help write list of Modules
 */
operator fun List<Module>.plus(module: Module): List<Module> = this + listOf(module)

/**
 * Run through the module list to flatten all modules & submodules
 */
@KoinInternalApi
fun flatten(modules: List<Module>): Set<Module> {
    // This is actually a DFS traversal of the module graph,
    // but we're using a stack instead of recursion to avoid stack overflows and performance overhead.

    // A plain list as the stack: no ArrayDeque or reversed view to load while Koin starts.
    val flatten = linkedSetOf<Module>()
    val stack = ArrayList(modules)
    stack.reverse()

    while (stack.isNotEmpty()) {
        val current = stack.removeAt(stack.lastIndex)

        // If the module is already in the set, that means we've already visited it, so we can skip it.
        if (!flatten.add(current)) {
            continue
        }

        // Add all the included modules to the stack if they haven't been visited yet.
        val included = current.includedModulesOrNull ?: continue
        var index = included.size - 1
        while (index >= 0) {
            val module = included[index]
            if (module !in flatten) {
                stack.add(module)
            }
            index--
        }
    }

    return flatten
}
