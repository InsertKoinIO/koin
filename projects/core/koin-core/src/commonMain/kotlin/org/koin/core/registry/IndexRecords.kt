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

private const val SLOTS_PER_RECORD = 4
private const val INITIAL_SLOTS = 8 * SLOTS_PER_RECORD

// Up to this many records, an earlier record of a key is searched along the records.
private const val MAX_SCANNED_RECORDS = 32

private val NO_SLOTS = arrayOfNulls<Any?>(0)

// Most definitions sit in the root scope: its key is known to hold no ':', and is one shared String on the JVM.
private const val ROOT_SCOPE_KEY = "_root_"

private fun hasColon(key: String): Boolean = key.isNotEmpty() && key.indexOf(':') >= 0

// What a module asks the registry to index, in declaration order: one record per key, as its LinkedHashMap held them.
// A key declared again keeps its place and takes the new factory: no reader of the registry ever gets the one it replaced.
// Records lie side by side in one array, so declaring a definition allocates nothing per record.
internal class IndexRecords(expectedRecords: Int = 0) {
    private var slots: Array<Any?> = if (expectedRecords == 0) NO_SLOTS else arrayOfNulls(expectedRecords * SLOTS_PER_RECORD)

    var count = 0
        private set

    // true once a record was added with a ready-made String key
    var hasWholeKeys = false
        private set

    // One bit per class name hash: a class not seen yet in this module needs no search.
    private var classNameBits = 0L

    // Past MAX_SCANNED_RECORDS: record number + 1, by whole key hash, open addressing.
    private var typedPositions: IntArray? = null

    // From the first String key on: every record by its String key, the only way to compare the two kinds.
    private var keyPositions: HashMap<IndexKey, Int>? = null

    fun add(className: String, qualifierKey: String, scopeKey: String, factory: InstanceFactory<*>) {
        // A ':' in the qualifier or the scope lets two definitions make the same String key: kept whole, it stays one key.
        if (hasColon(qualifierKey) || (scopeKey !== ROOT_SCOPE_KEY && hasColon(scopeKey))) {
            addWholeKey(composeIndexKey(className, qualifierKey, scopeKey), factory)
            return
        }
        val keyed = keyPositions
        if (keyed != null) {
            val key = composeIndexKey(className, qualifierKey, scopeKey)
            val existing = keyed[key]
            if (existing != null) setFactory(existing, factory) else keyed[key] = append(className, qualifierKey, scopeKey, factory)
            return
        }
        val hash = className.hashCode()
        val table = typedPositions
        if (table == null) {
            val existing = scannedRecordOf(hash, className, qualifierKey, scopeKey)
            if (existing >= 0) setFactory(existing, factory) else indexScanned(append(className, qualifierKey, scopeKey, factory), hash)
        } else {
            val home = homeOf(hash, qualifierKey, scopeKey)
            val existing = tableRecordOf(table, home, hash, className, qualifierKey, scopeKey)
            if (existing >= 0) setFactory(existing, factory) else indexInTable(table, append(className, qualifierKey, scopeKey, factory), home)
        }
    }

    fun addWholeKey(key: IndexKey, factory: InstanceFactory<*>) {
        val keyed = keyPositions ?: keyedRecords().also { keyPositions = it }
        val existing = keyed[key]
        if (existing != null) {
            setFactory(existing, factory)
            return
        }
        keyed[key] = append(key, null, null, factory)
        hasWholeKeys = true
    }

    private fun keyedRecords(): HashMap<IndexKey, Int> {
        val keyed = HashMap<IndexKey, Int>()
        for (record in 0 until count) keyed[key(record)] = record
        typedPositions = null
        return keyed
    }

    private fun append(classNameOrKey: String, qualifierKey: String?, scopeKey: String?, factory: InstanceFactory<*>): Int {
        val slot = count * SLOTS_PER_RECORD
        if (slot == slots.size) slots = if (slot == 0) arrayOfNulls(INITIAL_SLOTS) else slots.copyOf(slot * 2)
        slots[slot] = classNameOrKey
        slots[slot + 1] = qualifierKey
        slots[slot + 2] = scopeKey
        slots[slot + 3] = factory
        return count++
    }

    private fun setFactory(record: Int, factory: InstanceFactory<*>) {
        slots[record * SLOTS_PER_RECORD + 3] = factory
    }

    private fun scannedRecordOf(hash: Int, className: String, qualifierKey: String, scopeKey: String): Int {
        if ((classNameBits and bitOf(hash)) == 0L) return -1
        for (record in 0 until count) {
            if (isTypedRecord(record, hash, className, qualifierKey, scopeKey)) return record
        }
        return -1
    }

    private fun tableRecordOf(table: IntArray, home: Int, hash: Int, className: String, qualifierKey: String, scopeKey: String): Int {
        val mask = table.size - 1
        var position = home and mask
        while (true) {
            val stored = table[position]
            if (stored == 0) return -1
            if (isTypedRecord(stored - 1, hash, className, qualifierKey, scopeKey)) return stored - 1
            position = (position + 1) and mask
        }
    }

    private fun isTypedRecord(record: Int, hash: Int, className: String, qualifierKey: String, scopeKey: String): Boolean {
        val slot = record * SLOTS_PER_RECORD
        val recordClassName = slots[slot] as String
        return recordClassName.hashCode() == hash && recordClassName == className &&
            slots[slot + 1] == qualifierKey && slots[slot + 2] == scopeKey
    }

    private fun indexScanned(record: Int, hash: Int) {
        classNameBits = classNameBits or bitOf(hash)
        if (count > MAX_SCANNED_RECORDS) typedPositions = typedTable()
    }

    private fun indexInTable(table: IntArray, record: Int, home: Int) {
        if (2 * count > table.size) typedPositions = typedTable() else insert(table, record, home)
    }

    private fun typedTable(): IntArray {
        val table = IntArray((4 * count).takeHighestOneBit())
        for (record in 0 until count) insert(table, record, homeOf(record))
        return table
    }

    private fun insert(table: IntArray, record: Int, home: Int) {
        val mask = table.size - 1
        var position = home and mask
        while (table[position] != 0) position = (position + 1) and mask
        table[position] = record + 1
    }

    // For tests: how far probing walks, which a hash piling one class at one place makes quadratic; null without a table.
    fun typedProbeDistance(): Long? {
        val table = typedPositions ?: return null
        val mask = table.size - 1
        var total = 0L
        for (position in table.indices) {
            val stored = table[position]
            if (stored != 0) total += (position - (homeOf(stored - 1) and mask)) and mask
        }
        return total
    }

    private fun bitOf(hash: Int): Long = 1L shl (hash and 63)

    private fun homeOf(record: Int): Int = homeOf(className(record).hashCode(), qualifierKey(record), scopeKey(record))

    // Where a key starts its search: by its whole key, so one class under many qualifiers or scopes does not pile up at one place.
    private fun homeOf(classNameHash: Int, qualifierKey: String, scopeKey: String): Int {
        val keyHash = if (qualifierKey.isEmpty() && scopeKey == ROOT_SCOPE_KEY) classNameHash
        else combineHashes(combineHashes(classNameHash, qualifierKey.hashCode()), scopeKey.hashCode())
        return spreadHash(keyHash)
    }

    // Only for a registry already holding String keys: a ':' in a class name could make one of them.
    fun hasClassNameWithColon(): Boolean {
        for (record in 0 until count) {
            if (!isWholeKey(record) && className(record).indexOf(':') >= 0) return true
        }
        return false
    }

    fun isWholeKey(record: Int): Boolean = slots[record * SLOTS_PER_RECORD + 1] == null

    fun className(record: Int): String = slots[record * SLOTS_PER_RECORD] as String

    fun qualifierKey(record: Int): String = slots[record * SLOTS_PER_RECORD + 1] as String

    fun scopeKey(record: Int): String = slots[record * SLOTS_PER_RECORD + 2] as String

    fun factory(record: Int): InstanceFactory<*> = slots[record * SLOTS_PER_RECORD + 3] as InstanceFactory<*>

    fun key(record: Int): IndexKey =
        if (isWholeKey(record)) slots[record * SLOTS_PER_RECORD] as String else composeIndexKey(className(record), qualifierKey(record), scopeKey(record))
}
