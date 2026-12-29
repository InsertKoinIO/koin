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
package org.koin.core.registry

import org.koin.core.Koin
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.BeanDefinition
import org.koin.core.definition.IndexKey
import org.koin.core.definition.Kind
import org.koin.core.definition._createDefinition
import org.koin.core.definition.indexKey
import org.koin.core.instance.ResolutionContext
import org.koin.core.instance.InstanceFactory
import org.koin.core.instance.NoClass
import org.koin.core.instance.ScopedInstanceFactory
import org.koin.core.instance.SingleInstanceFactory
import org.koin.core.logger.Level
import org.koin.core.module.Module
import org.koin.core.module.throwOverrideError
import org.koin.core.parameter.ParametersHolder
import org.koin.core.qualifier.Qualifier
import org.koin.core.scope.Scope
import org.koin.core.scope.ScopeID
import org.koin.ext.getFullName
import org.koin.mp.KoinPlatformTools.safeHashMap
import org.koin.mp.Lockable
import org.koin.mp.withLockInline
import kotlin.collections.set
import kotlin.collections.toTypedArray
import kotlin.reflect.KClass

@Suppress("UNCHECKED_CAST")
@OptIn(KoinInternalApi::class)
class InstanceRegistry(val _koin: Koin) {

    private val index = DefinitionIndex()

    val instances: Map<IndexKey, InstanceFactory<*>> = KeyedIndexView(index)

    private val eagerInstances = safeHashMap<Int, SingleInstanceFactory<*>>()

    // Held by a declare that does not find its factory under all its keys: two scopes must not each create it.
    // Taken after the lock of the scope, before the one of the index. Only the logger and the qualifiers are user code called
    // under it. Never a definition, an onClose or a factory lock: they could wait for a scope that waits for this lock.
    private val declarationLock = Lockable()

    internal fun loadModules(modules: Set<Module>, allowOverride: Boolean) {
        var expectedKeys = 0
        for (module in modules) expectedKeys += module.mappingsOrNull?.size ?: module.records.count
        index.reserve(expectedKeys)
        modules.forEach { module ->
            loadModule(module, allowOverride)
            addAllEagerInstances(module)
        }
    }

    private fun addAllEagerInstances(module: Module) {
        val eager = module.eagerInstancesOrNull ?: return
        if (eager.isEmpty()) return
        eager.forEach { factory ->
            eagerInstances[factory.beanDefinition.hashCode()] = factory
        }
    }

    internal fun createAllEagerInstances() {
        if (eagerInstances.isEmpty()) return
        val instances = arrayListOf(*eagerInstances.values.toTypedArray())
        eagerInstances.clear()
        createEagerInstances(instances)
    }

    // Typed records load under one lock, up to the first key that must go key by key, as every key once did: a logger
    // then sees each key just before it is written, and an override rule stops the load at the key it refuses.
    private fun loadModule(module: Module, allowOverride: Boolean) {
        val records = recordsToLoad(module)
        if (records == null) {
            module.mappings.forEach { (mapping, factory) -> saveModuleMapping(allowOverride, mapping, factory) }
            return
        }
        val loaded = if (_koin.logger.isAt(Level.DEBUG)) 0 else loadTyped(records, allowOverride)
        for (record in loaded until records.count) saveModuleMapping(allowOverride, records.key(record), records.factory(record))
    }

    // Records first: a module publishes its mappings before it drops its records.
    private fun recordsToLoad(module: Module): IndexRecords? {
        val records = module.records
        return if (module.mappingsOrNull == null && !records.hasWholeKeys) records else typedRecordsOf(module)
    }

    private fun loadTyped(records: IndexRecords, allowOverride: Boolean): Int {
        val overridden = if (eagerInstances.isEmpty()) null else ArrayList<IndexEntry>()
        val loaded = index.load(records, allowOverride, reportOverrides = _koin.logger.isAt(Level.WARNING), overridden)
        overridden?.forEach { dropOverriddenEagerInstance(it.factory) }
        return loaded
    }

    private fun saveModuleMapping(allowOverride: Boolean, mapping: IndexKey, factory: InstanceFactory<*>) {
        saveMapping(allowOverride || factory.beanDefinition.allowOverride == true, mapping, factory)
    }

    private fun logOverride(mapping: IndexKey, factory: InstanceFactory<*>) {
        _koin.logger.log(Level.WARNING) { "(+) override index '$mapping' -> '${factory.beanDefinition}'" }
    }

    private fun logIndexed(mapping: IndexKey, factory: InstanceFactory<*>) {
        _koin.logger.log(Level.DEBUG) { "(+) index '$mapping' -> '${factory.beanDefinition}'" }
    }

    private fun dropOverriddenEagerInstance(factory: InstanceFactory<*>) {
        val definition = factory.beanDefinition
        if (eagerInstances.values.any { it.beanDefinition == definition }) {
            eagerInstances.remove(definition.hashCode())
        }
    }

    @KoinInternalApi
    fun saveMapping(
        allowOverride: Boolean,
        mapping: IndexKey,
        factory: InstanceFactory<*>,
        logWarning: Boolean = true,
    ) {
        if (index.findByKey(mapping) != null) {
            if (!allowOverride) {
                throwOverrideError(factory, mapping)
            } else if (logWarning) {
                logOverride(mapping, factory)
                dropOverriddenEagerInstance(factory)
            }
        }
        logIndexed(mapping, factory)
        index.put(mapping, factory)
    }

    private fun createEagerInstances(instances: Collection<SingleInstanceFactory<*>>) {
        val defaultContext = ResolutionContext(_koin.logger, _koin.scopeRegistry.rootScope, clazz = NoClass::class)
        instances.forEach { factory -> factory.get(defaultContext) }
    }

    internal fun resolveDefinition(
        clazz: KClass<*>,
        qualifier: Qualifier?,
        scopeQualifier: Qualifier,
    ): InstanceFactory<*>? {
        return index.find(clazz.getFullName(), qualifier?.value ?: "", scopeQualifier.toString())?.factory
    }

    @KoinExperimentalAPI
    internal fun <T> resolveScopeArchetypeInstance(
        qualifier: Qualifier?,
        klass: KClass<*>,
        context: ResolutionContext
    ) :T? {
        return context.scope.scopeArchetype?.let {
            context.scopeArchetype = it
            resolveInstance(qualifier,klass,it,context)
        }
    }

    internal fun <T> resolveInstance(
        qualifier: Qualifier?,
        clazz: KClass<*>,
        scopeQualifier: Qualifier,
        instanceContext: ResolutionContext,
    ): T? {
        val factory = resolveDefinition(clazz, qualifier, scopeQualifier) ?: return null
        return try {
            factory.get(instanceContext) as? T
        } catch (e: org.koin.core.error.MissingScopeValueException) {
            null
        }
    }

    @PublishedApi
    internal inline fun <reified T> scopeDeclaredInstance(
        instance: T,
        scopeQualifier: Qualifier,
        scopeID: ScopeID,
        qualifier: Qualifier? = null,
        secondaryTypes: List<KClass<*>> = emptyList(),
        allowOverride: Boolean = true,
        holdInstance : Boolean
    ) {
        declareInScope(T::class, instance, scopeQualifier, scopeID, qualifier, secondaryTypes, allowOverride, holdInstance)
    }

    // Not inlined: a body copied into the callers can only be fixed by recompiling them.
    @PublishedApi
    internal fun <T> declareInScope(
        primaryType: KClass<*>,
        instance: T,
        scopeQualifier: Qualifier,
        scopeID: ScopeID,
        qualifier: Qualifier?,
        secondaryTypes: List<KClass<*>>,
        allowOverride: Boolean,
        holdInstance: Boolean,
    ) {
        val published = declaredFactory<T>(primaryType, qualifier, scopeQualifier)
        // The primary key is published first: found there, a factory may still be missing under the secondary ones.
        val factory = if (published != null && secondaryTypes.all { resolveDefinition(it, qualifier, scopeQualifier) === published }) {
            published
        } else {
            declarationLock.withLockInline {
                declaredFactory<T>(primaryType, qualifier, scopeQualifier)
                    ?: registerDeclaredFactory(primaryType, instance, scopeQualifier, qualifier, secondaryTypes, allowOverride, holdInstance)
            }
        }
        factory.saveValue(scopeID, instance)
    }

    private fun <T> declaredFactory(
        primaryType: KClass<*>,
        qualifier: Qualifier?,
        scopeQualifier: Qualifier,
    ): ScopedInstanceFactory<T>? =
        resolveDefinition(primaryType, qualifier, scopeQualifier) as? ScopedInstanceFactory<T>

    // Lock held.
    private fun <T> registerDeclaredFactory(
        primaryType: KClass<*>,
        instance: T,
        scopeQualifier: Qualifier,
        qualifier: Qualifier?,
        secondaryTypes: List<KClass<*>>,
        allowOverride: Boolean,
        holdInstance: Boolean,
    ): ScopedInstanceFactory<T> {
        // Two lambdas: the definition outlives the scope, and must capture the instance only when it holds it.
        val definition: Scope.(ParametersHolder) -> T =
            if (holdInstance) ({ instance }) else ({ error("Declared definition of type '$primaryType' shouldn't be executed") })
        val def = BeanDefinition<T>(scopeQualifier, primaryType, qualifier, definition, Kind.Scoped, secondaryTypes = secondaryTypes)
        val factory = ScopedInstanceFactory(def, holdInstance = holdInstance)
        saveMapping(allowOverride, indexKey(primaryType, qualifier, scopeQualifier), factory)
        def.secondaryTypes.forEach { clazz ->
            saveMapping(allowOverride, indexKey(clazz, qualifier, scopeQualifier), factory)
        }
        return factory
    }

    @PublishedApi
    internal inline fun <reified T> declareRootInstance(
        instance: T,
        qualifier: Qualifier? = null,
        secondaryTypes: List<KClass<*>> = emptyList(),
        allowOverride: Boolean = true,
    ) {
        val rootQualifier = _koin.scopeRegistry.rootScope.scopeQualifier
        val def = _createDefinition(Kind.Scoped, qualifier, { instance }, secondaryTypes, rootQualifier)
        val factory = SingleInstanceFactory(def)
        val indexKey = indexKey(def.primaryType, def.qualifier, def.scopeQualifier)
        saveMapping(allowOverride, indexKey, factory)
        def.secondaryTypes.forEach { clazz ->
            val index = indexKey(clazz, def.qualifier, def.scopeQualifier)
            saveMapping(allowOverride, index, factory)
        }
    }

    // A scoped factory comes once per key it is registered under: drop() calls onClose each time.
    internal fun dropScopeInstances(scope: Scope) {
        val scopedFactories = ArrayList<ScopedInstanceFactory<*>>()
        index.forEachFactory { factory ->
            if (factory is ScopedInstanceFactory<*>) scopedFactories.add(factory)
        }
        scopedFactories.forEach { factory -> factory.drop(scope) }
    }

    internal fun close() {
        index.factories().forEach { factory -> factory.dropAll() }
        index.clear()
    }

    internal fun <T> getAll(clazz: KClass<*>, instanceContext: ResolutionContext): List<T> {
        val scopeQualifier = instanceContext.scope.scopeQualifier
        val scopeArchetype = instanceContext.scope.scopeArchetype

        // A factory is registered under one key per type it declares, hence the identity dedup.
        val matched = ArrayList<InstanceFactory<*>>()
        val seen = FactoryIdentitySet()
        index.forEachFactory { factory ->
            val definition = factory.beanDefinition
            val inScope = definition.scopeQualifier == scopeQualifier || definition.scopeQualifier == scopeArchetype
            if (inScope && (definition.primaryType == clazz || definition.secondaryTypes.contains(clazz)) && seen.add(factory)) {
                matched.add(factory)
            }
        }

        // Resolution stays a second phase on purpose: a definition can call declare() while it is being created.
        val instances = ArrayList<T>(matched.size)
        for (factory in matched) {
            val instance = factory.get(instanceContext)
            if (instance != null) {
                @Suppress("UNCHECKED_CAST")
                instances.add(instance as T)
            }
        }
        return instances
    }

    internal fun unloadModules(modules: Set<Module>) {
        modules.forEach { unloadModule(it) }
    }

    private fun unloadModule(module: Module) {
        // Records first: a module publishes its mappings before it drops its records.
        val records = module.records
        val keyed = module.mappingsOrNull
        if (keyed != null) {
            keyed.keys.forEach { key -> dropAndRemove(index.findByKey(key)) }
            return
        }
        for (record in 0 until records.count) {
            val entry = if (records.isWholeKey(record)) {
                index.findByKey(records.key(record))
            } else {
                index.find(records.className(record), records.qualifierKey(record), records.scopeKey(record))
            }
            dropAndRemove(entry)
        }
    }

    private fun dropAndRemove(entry: IndexEntry?) {
        if (entry == null) return
        entry.factory.dropAll()
        index.remove(entry)
    }

    fun size(): Int {
        return index.size
    }
}
