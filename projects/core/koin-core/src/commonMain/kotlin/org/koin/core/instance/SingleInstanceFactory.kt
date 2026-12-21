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
package org.koin.core.instance

import org.koin.core.definition.BeanDefinition
import org.koin.core.scope.Scope
import org.koin.mp.withLockInline
import kotlin.concurrent.Volatile

/**
 * Single instance holder
 * @author Arnaud Giuliani
 */
class SingleInstanceFactory<T>(beanDefinition: BeanDefinition<T>) :
    InstanceFactory<T>(beanDefinition) {

    @Volatile
    private var value: T? = null

    // True while get() runs the definition, under the lock. Read by a drop that is about to wait for it.
    @Volatile
    internal var isBeingCreated: Boolean = false
        private set

    private fun noValue(): Nothing = error("Single instance created couldn't return value")

    override fun isCreated(context: ResolutionContext?): Boolean = (value != null)

    // Under the same lock as the creation: a drop never lands between a creation and the read of its
    // result, and an instance being created is closed once it is stored, not left behind.
    override fun drop(scope: Scope?) {
        withLockInline {
            beanDefinition.callbacks.onClose?.invoke(value)
            value = null
        }
    }

    override fun dropAll() {
        drop()
    }

    override fun create(context: ResolutionContext): T {
        return value ?: super.create(context)
    }

    override fun get(context: ResolutionContext): T {
        // Fast path: already created, no locking. `value` is read once: a concurrent drop can't
        // clear it between the check and the use.
        value?.let { return it }
        return withLockInline {
            // Double-check inside lock to avoid race condition
            val existing = value
            if (existing != null) {
                existing
            } else {
                isBeingCreated = true
                try {
                    val created = create(context)
                    value = created
                    created ?: noValue()
                } finally {
                    isBeingCreated = false
                }
            }
        }
    }
}
