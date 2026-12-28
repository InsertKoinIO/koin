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

private const val GOLDEN_RATIO = -0x61c88647

// Every bit of a hash reaches the low bits a power-of-two table reads: hashes that differ by little land far apart.
internal fun spreadHash(hash: Int): Int {
    val mixed = (hash xor (hash ushr 16)) * GOLDEN_RATIO
    return mixed xor (mixed ushr 16)
}

// The first hash scaled by a large odd constant: numbered names in both parts cannot cancel out, as they do with 31.
internal fun combineHashes(first: Int, second: Int): Int = first * GOLDEN_RATIO + second
