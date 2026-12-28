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

import org.koin.core.definition.IndexKey
import org.koin.core.instance.InstanceFactory
import org.koin.mp.KoinPlatformTools.safeHashMap
import org.koin.mp.Lockable
import org.koin.mp.safeHashMapOf
import org.koin.mp.withLockInline
import kotlin.concurrent.Volatile

// Past this many (qualifier, scope) variants of one class, its variants move to a hash map.
private const val MAX_VARIANT_CHAIN = 8

// A load under this many keys is left to the index as it is.
private const val MIN_SIZED_INDEX = 12

private const val KEEP_INDEX = 0
private const val UNSIZABLE_INDEX = Int.MAX_VALUE

// A sized copy pays off only for a load larger than all the entries held, and that the index cannot already take.
internal fun indexCapacityFor(capacity: Int, entryCount: Int, expectedKeys: Int): Int {
    if (expectedKeys < MIN_SIZED_INDEX || expectedKeys <= entryCount) return KEEP_INDEX
    val needed = entryCount + expectedKeys
    return if (needed <= capacity) KEEP_INDEX else needed
}

internal class IndexEntry(
    val className: String,
    val qualifierKey: String,
    val scopeKey: String,
    factory: InstanceFactory<*>,
    val wholeKey: IndexKey? = null,
) {
    @Volatile
    var factory: InstanceFactory<*> = factory

    @Volatile
    var nextVariant: IndexEntry? = null

    // Kept after removal, so an iteration standing on a removed entry still reaches the rest.
    @Volatile
    var nextInOrder: IndexEntry? = null
    var previousInOrder: IndexEntry? = null

    @Volatile
    var removed = false

    fun indexKey(): IndexKey = wholeKey ?: composeIndexKey(className, qualifierKey, scopeKey)

    fun isAt(qualifierKey: String, scopeKey: String): Boolean =
        this.scopeKey == scopeKey && this.qualifierKey == qualifierKey
}

/**
 * Definitions by class name, then by (qualifier, scope) along a short chain: neither registering nor resolving
 * builds the "<class name>:<qualifier>:<scope>" String key.
 *
 * Readers take no lock: entries are published through [classIndex] or a volatile link.
 * Writers hold [writeLock], and call no logger or callback while holding it.
 */
internal class DefinitionIndex {

    private data class VariantKey(val qualifierKey: String, val scopeKey: String)

    // [chain] still links the first entries: each must leave it too, or it would hold what it was unloaded with.
    private class Variants(var chain: IndexEntry?) {
        val entries = safeHashMap<VariantKey, IndexEntry>()
    }

    private val writeLock = Lockable()

    // Class name to its first IndexEntry, or to its Variants past MAX_VARIANT_CHAIN.
    @Volatile
    private var classIndex = safeHashMap<String, Any>()

    // Keys the index was last sized for; unloading and closing keep it.
    private var indexCapacity = KEEP_INDEX

    // Keys that cannot be split into class name, qualifier and scope with certainty.
    private val wholeKeyIndex = safeHashMap<IndexKey, IndexEntry>()

    @Volatile
    private var wholeKeyCount = 0

    // Every entry in registration order; an override keeps the place of the entry it replaces.
    @Volatile
    private var firstEntry: IndexEntry? = null
    private var lastEntry: IndexEntry? = null

    @Volatile
    var size = 0
        private set

    // region reads

    fun find(className: String, qualifierKey: String, scopeKey: String): IndexEntry? {
        val slot = classIndex[className]
        if (slot is IndexEntry) {
            var entry: IndexEntry? = slot
            while (entry != null) {
                if (entry.isAt(qualifierKey, scopeKey)) return entry
                entry = entry.nextVariant
            }
        } else if (slot != null) {
            (slot as Variants).entries[VariantKey(qualifierKey, scopeKey)]?.let { return it }
        }
        if (wholeKeyCount == 0) return null
        return wholeKeyIndex[composeIndexKey(className, qualifierKey, scopeKey)]
    }

    // A class name can hold ':', so each ':' of the key may end it.
    fun findByKey(key: IndexKey): IndexEntry? {
        if (wholeKeyCount > 0) wholeKeyIndex[key]?.let { return it }
        var separator = key.indexOf(':')
        while (separator >= 0) {
            val slot = classIndex[key.substring(0, separator)]
            if (slot is IndexEntry) {
                var entry: IndexEntry? = slot
                while (entry != null) {
                    if (isKeyAfterClassName(key, separator, entry.qualifierKey, entry.scopeKey)) return entry
                    entry = entry.nextVariant
                }
            } else if (slot != null) {
                findVariantByKey(slot as Variants, key, separator)?.let { return it }
            }
            separator = key.indexOf(':', separator + 1)
        }
        return null
    }

    // Point lookups at each ':' that may end the qualifier: iterating the map without the lock is unsafe on native.
    private fun findVariantByKey(variants: Variants, key: IndexKey, classNameEnd: Int): IndexEntry? {
        val qualifierStart = classNameEnd + 1
        var scopeSeparator = key.indexOf(':', qualifierStart)
        while (scopeSeparator >= 0) {
            val variantKey = VariantKey(key.substring(qualifierStart, scopeSeparator), key.substring(scopeSeparator + 1))
            variants.entries[variantKey]?.let { return it }
            scopeSeparator = key.indexOf(':', scopeSeparator + 1)
        }
        return null
    }

    inline fun forEachFactory(action: (InstanceFactory<*>) -> Unit) = forEachEntry { action(it.factory) }

    private inline fun forEachEntry(action: (IndexEntry) -> Unit) {
        var entry = firstEntry
        while (entry != null) {
            if (!entry.removed) action(entry)
            entry = entry.nextInOrder
        }
    }

    fun factories(): List<InstanceFactory<*>> {
        val factories = ArrayList<InstanceFactory<*>>(size)
        forEachEntry { factories.add(it.factory) }
        return factories
    }

    fun toKeyedMap(): Map<IndexKey, InstanceFactory<*>> {
        val keyed = LinkedHashMap<IndexKey, InstanceFactory<*>>()
        forEachEntry { keyed[it.indexKey()] = it.factory }
        return keyed
    }

    // endregion

    // region writes

    // A load knows how many keys are coming: one sized index replaces many growth steps.
    // Not only the first load: an Android app loads the androidContext() definition before its own modules.
    fun reserve(expectedKeys: Int) {
        if (indexCapacityFor(indexCapacity, size, expectedKeys) == KEEP_INDEX) return
        writeLock.withLockInline {
            val capacity = indexCapacityFor(indexCapacity, size, expectedKeys)
            if (capacity != KEEP_INDEX) moveToSizedIndex(capacity)
        }
    }

    // Lock held.
    private fun moveToSizedIndex(capacity: Int) {
        val sized = safeHashMapOf<String, Any>(capacity)
        if (sized == null) {
            indexCapacity = UNSIZABLE_INDEX
            return
        }
        // Key by key from the registration list: putAll can grow the table it was just given, and iterating
        // the map loads its entry-view classes, a desugared copy on Android.
        forEachEntry { entry ->
            val slot = classIndex[entry.className]
            if (slot != null) sized[entry.className] = slot
        }
        indexCapacity = capacity
        // Readers take no lock: they hold a complete index, this one or its copy.
        classIndex = sized
    }

    // Loads [records] from the first, up to the first that must go key by key: an override a logger reports, or one the
    // override rule refuses. Returns how many it loaded; [overridden] gets the entries it overrode.
    fun load(records: IndexRecords, allowOverride: Boolean, reportOverrides: Boolean, overridden: MutableList<IndexEntry>?): Int =
        writeLock.withLockInline {
            if (records.hasWholeKeys || (wholeKeyCount > 0 && records.hasClassNameWithColon())) 0
            else loadTyped(records, allowOverride, reportOverrides, overridden)
        }

    // Lock held. A module holds one record per key, so an entry found here comes from an earlier load.
    private fun loadTyped(records: IndexRecords, allowOverride: Boolean, reportOverrides: Boolean, overridden: MutableList<IndexEntry>?): Int {
        val sizeBefore = size
        var added = 0
        var record = 0
        while (record < records.count) {
            val factory = records.factory(record)
            val existing = findOrAdd(records.className(record), records.qualifierKey(record), records.scopeKey(record), factory)
            if (existing == null) {
                added++
            } else {
                if (reportOverrides || (!allowOverride && factory.beanDefinition.allowOverride != true)) break
                existing.factory = factory
                overridden?.add(existing)
            }
            record++
        }
        size = sizeBefore + added
        return record
    }

    fun put(key: IndexKey, factory: InstanceFactory<*>) {
        val parts = keyPartsOf(key)
        writeLock.withLockInline {
            val existing = findByKey(key)
            if (existing != null) {
                existing.factory = factory
            } else if (parts != null) {
                val sameParts = findOrAdd(parts.className, parts.qualifierKey, parts.scopeKey, factory)
                if (sameParts == null) size++ else sameParts.factory = factory
            } else {
                addWholeKey(key, factory)
            }
        }
    }

    // Lock held.
    private fun addWholeKey(key: IndexKey, factory: InstanceFactory<*>) {
        val entry = IndexEntry(key, "", "", factory, wholeKey = key)
        wholeKeyIndex[key] = entry
        wholeKeyCount++
        linkLast(entry)
        size++
    }

    // Lock held. Returns the entry already at these coordinates, untouched, or null once a new entry holds the factory.
    private fun findOrAdd(
        className: String,
        qualifierKey: String,
        scopeKey: String,
        factory: InstanceFactory<*>,
    ): IndexEntry? {
        val slot = classIndex[className]
        if (slot == null) {
            val entry = IndexEntry(className, qualifierKey, scopeKey, factory)
            classIndex[className] = entry
            linkLast(entry)
            return null
        }
        if (slot is IndexEntry) {
            var tail: IndexEntry = slot
            var length = 1
            while (true) {
                if (tail.isAt(qualifierKey, scopeKey)) return tail
                tail = tail.nextVariant ?: break
                length++
            }
            val entry = IndexEntry(className, qualifierKey, scopeKey, factory)
            if (length < MAX_VARIANT_CHAIN) tail.nextVariant = entry else classIndex[className] = variantsOf(slot, entry)
            linkLast(entry)
            return null
        }
        val variants = (slot as Variants).entries
        val variantKey = VariantKey(qualifierKey, scopeKey)
        variants[variantKey]?.let { return it }
        val entry = IndexEntry(className, qualifierKey, scopeKey, factory)
        variants[variantKey] = entry
        linkLast(entry)
        return null
    }

    private fun variantsOf(chain: IndexEntry, added: IndexEntry): Variants {
        val variants = Variants(chain)
        var entry: IndexEntry? = chain
        while (entry != null) {
            variants.entries[VariantKey(entry.qualifierKey, entry.scopeKey)] = entry
            entry = entry.nextVariant
        }
        variants.entries[VariantKey(added.qualifierKey, added.scopeKey)] = added
        return variants
    }

    // Lock held.
    private fun linkLast(entry: IndexEntry) {
        val last = lastEntry
        if (last == null) {
            firstEntry = entry
        } else {
            entry.previousInOrder = last
            last.nextInOrder = entry
        }
        lastEntry = entry
    }

    fun remove(entry: IndexEntry) {
        writeLock.withLockInline { unlink(entry) }
    }

    // Lock held.
    private fun unlink(entry: IndexEntry) {
        if (entry.removed) return
        if (entry.wholeKey != null) {
            wholeKeyIndex.remove(entry.wholeKey)
            wholeKeyCount--
        } else {
            unlinkVariant(entry)
        }
        val previous = entry.previousInOrder
        val next = entry.nextInOrder
        if (previous == null) firstEntry = next else previous.nextInOrder = next
        if (next == null) lastEntry = previous else next.previousInOrder = previous
        entry.removed = true
        size--
    }

    private fun unlinkVariant(entry: IndexEntry) {
        val className = entry.className
        val slot = classIndex[className] ?: return
        if (slot is Variants) {
            slot.entries.remove(VariantKey(entry.qualifierKey, entry.scopeKey))
            slot.chain = chainWithout(entry, slot.chain)
            if (slot.entries.isEmpty()) classIndex.remove(className)
            return
        }
        val chain = chainWithout(entry, slot as IndexEntry)
        if (chain == null) classIndex.remove(className) else if (chain !== slot) classIndex[className] = chain
    }

    // The entry keeps its own link, so a reader standing on it still reaches the rest.
    private fun chainWithout(entry: IndexEntry, first: IndexEntry?): IndexEntry? {
        if (first === entry) return entry.nextVariant
        var previous = first
        while (previous != null) {
            val next = previous.nextVariant
            if (next === entry) {
                previous.nextVariant = entry.nextVariant
                break
            }
            previous = next
        }
        return first
    }

    fun clear() {
        writeLock.withLockInline {
            // An unload still dropping instances must not unlink its entries from the cleared list afterwards.
            forEachEntry { entry -> entry.removed = true }
            classIndex.clear()
            wholeKeyIndex.clear()
            wholeKeyCount = 0
            firstEntry = null
            lastEntry = null
            size = 0
        }
    }

    // endregion
}

// The index as the Map Koin exposes: String keys are built only for a reader that asks for them.
internal class KeyedIndexView(private val index: DefinitionIndex) : AbstractMap<IndexKey, InstanceFactory<*>>() {
    override val size: Int get() = index.size
    override fun isEmpty(): Boolean = index.size == 0
    override fun containsKey(key: IndexKey): Boolean = index.findByKey(key) != null
    override operator fun get(key: IndexKey): InstanceFactory<*>? = index.findByKey(key)?.factory
    override val values: Collection<InstanceFactory<*>> get() = Factories(index)
    override val entries: Set<Map.Entry<IndexKey, InstanceFactory<*>>> get() = Entries(index)

    private class Factories(private val index: DefinitionIndex) : AbstractCollection<InstanceFactory<*>>() {
        override val size: Int get() = index.size
        override fun iterator(): Iterator<InstanceFactory<*>> = ReleasingIterator(index.factories().iterator())
    }

    private class Entries(private val index: DefinitionIndex) : AbstractSet<Map.Entry<IndexKey, InstanceFactory<*>>>() {
        override val size: Int get() = index.size
        override fun iterator(): Iterator<Map.Entry<IndexKey, InstanceFactory<*>>> = ReleasingIterator(index.toKeyedMap().entries.iterator())
    }

    // Iterates a snapshot and lets go of it once done: a caller can keep the iterator long after the definitions are gone.
    private class ReleasingIterator<T>(private var snapshot: Iterator<T>?) : Iterator<T> {
        override fun hasNext(): Boolean {
            if (snapshot?.hasNext() == true) return true
            snapshot = null
            return false
        }

        override fun next(): T {
            val current = snapshot ?: throw NoSuchElementException()
            val element = current.next()
            if (!current.hasNext()) snapshot = null
            return element
        }
    }
}
