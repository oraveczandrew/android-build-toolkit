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

package hu.oandras.buildtoolkit.gradle.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListUtilsTest {

    @Test
    fun `forEachElement visits items in order and reversed`() {
        val source = listOf("a", "b", "c")
        val forward = mutableListOf<String>()
        source.forEachElement { forward.add(it) }
        assertEquals(listOf("a", "b", "c"), forward)

        val reversed = mutableListOf<String>()
        source.forEachElementReversed { reversed.add(it) }
        assertEquals(listOf("c", "b", "a"), reversed)
    }

    @Test
    fun `removeAllMatch removes matching elements and reports changes`() {
        val values = mutableListOf(1, 2, 3, 4)
        assertTrue(values.removeAllMatch { it % 2 == 0 })
        assertEquals(listOf(1, 3), values)
        assertFalse(values.removeAllMatch { it % 2 == 0 })
    }

    @Test
    fun `filterToList preserves order and appends to target`() {
        val target = mutableListOf(0)
        val result = listOf(1, 2, 3, 4).filterToList(target) { it > 2 }
        assertTrue(result === target)
        assertEquals(listOf(0, 3, 4), target)
        assertEquals(listOf(2, 4), listOf(1, 2, 3, 4).filterToList { it % 2 == 0 })
    }

    @Test
    fun `mapToList variants transform values`() {
        assertEquals(listOf("1", "2"), listOf(1, 2).mapToList { it.toString() })
        assertEquals(listOf("0:1", "1:2"), listOf(1, 2).mapToListIndexed { index, value -> "$index:$value" })

        val target = mutableListOf("pre")
        assertTrue(target === listOf(1, 2).mapToList(target) { it.toString() })
        assertEquals(listOf("pre", "1", "2"), target)
    }

    @Test
    fun `mapNotNullToList skips null results and optimizes empty input`() {
        assertTrue(listOf<Int>().mapNotNullToList { it.toString() }.isEmpty())
        assertEquals(listOf("2", "4"), listOf(1, 2, 3, 4).mapNotNullToList { if (it % 2 == 0) it.toString() else null })
    }
}
