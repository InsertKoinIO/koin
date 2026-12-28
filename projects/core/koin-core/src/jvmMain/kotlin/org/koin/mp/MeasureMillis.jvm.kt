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

// System.nanoTime rather than kotlin.time, whose classes would load during a cold Android start.
internal actual inline fun measureMillis(block: () -> Unit): Double {
    val start = System.nanoTime()
    block()
    return ((System.nanoTime() - start) / 1_000) / 1000.0
}
