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

import org.koin.core.instance.InstanceFactory
import org.koin.ext.getFullName

private const val INITIAL_TABLE_SIZE = 16

// Identity set that never calls a factory's own hashCode(): an identity hash stored in an object's header
// makes ART inflate that object's lock, and every singleton found here is locked right after, at creation.
internal class FactoryIdentitySet {
    private var table = arrayOfNulls<InstanceFactory<*>>(INITIAL_TABLE_SIZE)
    private var size = 0

    fun add(factory: InstanceFactory<*>): Boolean {
        if (2 * (size + 1) > table.size) table = grownTable()
        val added = insert(table, factory)
        if (added) size++
        return added
    }

    private fun insert(into: Array<InstanceFactory<*>?>, factory: InstanceFactory<*>): Boolean {
        val mask = into.size - 1
        // By class name: a definition's own hashCode() runs its qualifiers' code.
        var index = spread(factory.beanDefinition.primaryType.getFullName().hashCode()) and mask
        while (true) {
            val present = into[index]
            if (present == null) {
                into[index] = factory
                return true
            }
            if (present === factory) return false
            index = (index + 1) and mask
        }
    }

    private fun grownTable(): Array<InstanceFactory<*>?> {
        val grown = arrayOfNulls<InstanceFactory<*>>(table.size * 2)
        for (factory in table) if (factory != null) insert(grown, factory)
        return grown
    }

    private fun spread(hash: Int): Int = hash xor (hash ushr 16)
}
