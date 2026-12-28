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
package org.koin.mp

import java.util.concurrent.ConcurrentHashMap

private const val LOAD_FACTOR = 0.75f
private const val SINGLE_WRITER = 1

// The one-argument constructor sizes for 1.5 times the entries asked for
internal actual fun <K, V> safeHashMapOf(expectedSize: Int): MutableMap<K, V>? =
    ConcurrentHashMap(expectedSize, LOAD_FACTOR, SINGLE_WRITER)
