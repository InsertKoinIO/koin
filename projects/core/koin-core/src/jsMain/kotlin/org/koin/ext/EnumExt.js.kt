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

internal actual fun <E : Enum<E>> Enum<E>.enumClassName(): String {
    val entryClass = this::class.js
    val parentClass = js("Object").getPrototypeOf(entryClass.asDynamic().prototype).constructor
    // The class of an entry with a body extends the enum. Without a body, it is the enum, and extends Enum.
    val enumClass = if (parentClass === Enum::class.js) entryClass else parentClass.unsafeCast<JsClass<E>>()
    return enumClass.kotlin.getFullName()
}
