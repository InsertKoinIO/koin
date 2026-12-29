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
import org.koin.mp.Lockable
import org.koin.mp.withLockInline
import kotlin.concurrent.Volatile

// Guards who closes an instance: the drop, or the creation it lands on. Held for a few field accesses only, never
// while a definition or an onClose runs, so one lock serves every single.
private val singleStateLock = Lockable()

/**
 * Single instance holder
 * @author Arnaud Giuliani
 */
class SingleInstanceFactory<T>(beanDefinition: BeanDefinition<T>) :
    InstanceFactory<T>(beanDefinition) {

    @Volatile
    private var value: T? = null

    // Written under singleStateLock.
    @Volatile
    private var creation: Creation<T>? = null

    // True while a drop closes `value`. Under singleStateLock.
    private var isClosing = false

    override fun isCreated(context: ResolutionContext?): Boolean = (value != null)

    // Never takes the creation lock: a drop would wait for the definition, which can itself wait for the thread that
    // drops (it needs the GlobalContext lock to load a module, or the UI thread). A drop that lands on a creation
    // leaves the instance to the creating thread, which closes it once it is made.
    override fun drop(scope: Scope?) {
        val closing = singleStateLock.withLockInline {
            creation?.let { running ->
                running.dropped = true
                return
            }
            if (isClosing) return
            value.also { isClosing = it != null }
        }
        if (closing == null) {
            beanDefinition.callbacks.onClose?.invoke(null)
            return
        }
        var closed = false
        try {
            beanDefinition.callbacks.onClose?.invoke(closing)
            closed = true
        } finally {
            singleStateLock.withLockInline {
                // Cleared last: onClose can still resolve the instance it closes, and leaves it in place if it fails.
                if (closed) value = null
                isClosing = false
            }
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
        // Read before waiting for the lock: once this creation is over, an unload can have closed its instance, and this
        // lookup would create a second one that nothing closes. A creation already dropped is not awaited: the lookup
        // comes after the unload, and can come from another Koin loaded with the same module.
        val awaited = creation?.takeUnless { it.dropped }
        val created = withLockInline {
            // Double-check inside lock to avoid race condition
            value?.let { return it }
            awaited?.instance?.let { return it }
            createAndStore(context)
        }
        if (created.dropped) beanDefinition.callbacks.onClose?.invoke(created.instance)
        return created.instance ?: noValue()
    }

    // Creation lock held.
    private fun createAndStore(context: ResolutionContext): Creation<T> {
        val running = Creation<T>()
        singleStateLock.withLockInline { creation = running }
        try {
            running.instance = create(context) ?: noValue()
        } finally {
            singleStateLock.withLockInline {
                creation = null
                if (!running.dropped && running.instance != null) value = running.instance
            }
        }
        return running
    }

    private fun noValue(): Nothing = error("Single instance created couldn't return value")

    private class Creation<T> {
        @Volatile
        var dropped = false
        var instance: T? = null
    }
}
