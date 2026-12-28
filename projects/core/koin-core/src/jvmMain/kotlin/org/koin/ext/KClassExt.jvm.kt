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
package org.koin.ext

import kotlin.reflect.KClass

private const val BOXED_TYPES_PACKAGE = "java.lang."

internal actual fun KClass<*>.platformFullName(): String {
    val javaClass = java
    val name = javaClass.name
    // Int::class and Integer::class are equal KClasses with two JVM names: the shared cache keeps both on the first one seen
    return if (javaClass.isPrimitive || name.startsWith(BOXED_TYPES_PACKAGE)) cachedFullName() else name
}
