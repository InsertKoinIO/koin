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

import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.IndexKey
import org.koin.core.instance.InstanceFactory
import org.koin.core.module.Module
import org.koin.ext.getFullName
import kotlin.reflect.KClass

// A String key is "<class name>:<qualifier>:<scope>". Class names (Kotlin/JS escaped names, generated JVM classes),
// qualifiers and scope names can all hold ':' themselves, so a key is split only where a single reading is possible.

internal class KeyParts(val className: String, val qualifierKey: String, val scopeKey: String)

internal fun composeIndexKey(className: String, qualifierKey: String, scopeKey: String): IndexKey =
    buildString(className.length + qualifierKey.length + scopeKey.length + 2) {
        append(className)
        append(':')
        append(qualifierKey)
        append(':')
        append(scopeKey)
    }

// A key with exactly two ':' reads one way only. With more, several definitions can make it: it stays whole, as one key.
internal fun keyPartsOf(key: IndexKey): KeyParts? {
    val firstSeparator = key.indexOf(':')
    if (firstSeparator < 0) return null
    val secondSeparator = key.indexOf(':', firstSeparator + 1)
    if (secondSeparator < 0 || key.indexOf(':', secondSeparator + 1) >= 0) return null
    return KeyParts(key.substring(0, firstSeparator), key.substring(firstSeparator + 1, secondSeparator), key.substring(secondSeparator + 1))
}

// The module's records, typed where a String key says the same as a typed record: one built from its own definition's
// type, qualifier and scope (what compiled code and readers of Module.mappings hold). A key with ':' in its qualifier or
// scope stays whole. Null as soon as a String key matches none of its definition's types.
@OptIn(KoinInternalApi::class)
internal fun typedRecordsOf(module: Module): IndexRecords? {
    // Records first: a module publishes its mappings before it drops its records.
    val records = module.records
    val keyed = module.mappingsOrNull
    if (keyed != null) {
        val typed = IndexRecords(keyed.size)
        for ((key, factory) in keyed) {
            if (!typed.addTyped(key, factory)) return null
        }
        return typed
    }
    val typed = IndexRecords(records.count)
    for (record in 0 until records.count) {
        val factory = records.factory(record)
        if (!records.isWholeKey(record)) {
            typed.add(records.className(record), records.qualifierKey(record), records.scopeKey(record), factory)
        } else if (!typed.addTyped(records.key(record), factory)) {
            return null
        }
    }
    return typed
}

private fun IndexRecords.addTyped(key: IndexKey, factory: InstanceFactory<*>): Boolean {
    val definition = factory.beanDefinition
    val qualifierKey = definition.qualifier?.value ?: ""
    val scopeKey = definition.scopeQualifier.toString()
    val type = if (isKeyOf(key, definition.primaryType, qualifierKey, scopeKey)) {
        definition.primaryType
    } else {
        definition.secondaryTypes.firstOrNull { isKeyOf(key, it, qualifierKey, scopeKey) } ?: return false
    }
    add(type.getFullName(), qualifierKey, scopeKey, factory)
    return true
}

// true when [key] is exactly "<type name>:<qualifierKey>:<scopeKey>". Allocates nothing.
private fun isKeyOf(key: IndexKey, type: KClass<*>, qualifierKey: String, scopeKey: String): Boolean {
    val className = type.getFullName()
    return key.startsWith(className) && isKeyAfterClassName(key, className.length, qualifierKey, scopeKey)
}

// true when [key] goes on with ":<qualifierKey>:<scopeKey>" after its class name, which ends at [classNameEnd]
internal fun isKeyAfterClassName(key: IndexKey, classNameEnd: Int, qualifierKey: String, scopeKey: String): Boolean {
    val qualifierStart = classNameEnd + 1
    val scopeStart = qualifierStart + qualifierKey.length + 1
    return key.length == scopeStart + scopeKey.length &&
        key[classNameEnd] == ':' &&
        key[scopeStart - 1] == ':' &&
        key.startsWith(qualifierKey, qualifierStart) &&
        key.startsWith(scopeKey, scopeStart)
}
