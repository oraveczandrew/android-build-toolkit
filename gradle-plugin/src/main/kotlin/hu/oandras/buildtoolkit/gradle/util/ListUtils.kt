/*
 * Copyright (c) 2026 András Oravecz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:Suppress("ReplaceManualRangeWithIndicesCalls")

package hu.oandras.buildtoolkit.gradle.util

internal inline fun <T> List<T>.forEachElement(action: (T) -> Unit) {
    for (index in 0 until size) {
        action(get(index))
    }
}

internal inline fun <T> List<T>.forEachElementReversed(action: (T) -> Unit) {
    for (index in size - 1 downTo 0) {
        action(get(index))
    }
}

internal inline fun <T> MutableList<T>.removeAllMatch(predicate: (T) -> Boolean): Boolean {
    var removed = false
    var index = size - 1
    while (index >= 0) {
        if (predicate(get(index))) {
            removeAt(index)
            removed = true
        }
        index--
    }
    return removed
}

internal inline fun <T> List<T>.filterToList(predicate: (T) -> Boolean): MutableList<T> =
    filterToList(ArrayList(size), predicate)

internal inline fun <T, L : MutableList<T>> List<T>.filterToList(
    target: L,
    predicate: (T) -> Boolean,
): L {
    for (index in 0 until size) {
        val item = get(index)
        if (predicate(item)) {
            target.add(item)
        }
    }
    return target
}

internal inline fun <T, R> List<T>.mapToList(transform: (T) -> R): List<R> =
    mapToList(ArrayList(size), transform)

internal inline fun <T, R, L : MutableList<R>> List<T>.mapToList(
    target: L,
    transform: (T) -> R,
): L {
    val size = size
    if (size != 0) {
        target.ensureCapacityImpl(target.size + size)
        for (index in 0 until size) {
            target.add(transform(get(index)))
        }
    }
    return target
}

internal inline fun <T, R> List<T>.mapToListIndexed(transform: (Int, T) -> R): List<R> =
    mapToListIndexed(ArrayList(size), transform)

internal inline fun <T, R, L : MutableList<R>> List<T>.mapToListIndexed(
    target: L,
    transform: (Int, T) -> R,
): L {
    val size = size
    if (size != 0) {
        target.ensureCapacityImpl(target.size + size)
        for (index in 0 until size) {
            target.add(transform(index, get(index)))
        }
    }
    return target
}

internal inline fun <T, R> List<T>.mapNotNullToList(transform: (T) -> R?): List<R> =
    if (isEmpty()) emptyList() else mapNotNullToList(ArrayList(size), transform)

internal inline fun <T, R, L : MutableList<R>> List<T>.mapNotNullToList(
    target: L,
    transform: (T) -> R?,
): L {
    val size = size
    if (size != 0) {
        target.ensureCapacityImpl(target.size + size)
        for (index in 0 until size) {
            val transformed = transform(get(index))
            if (transformed != null) {
                target.add(transformed)
            }
        }
    }
    return target
}

@PublishedApi
internal fun MutableList<*>.ensureCapacityImpl(size: Int) {
    if (this is ArrayList) {
        ensureCapacity(size)
    }
}
