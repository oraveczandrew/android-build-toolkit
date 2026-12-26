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

package hu.oandras.buildtoolkit.gradle.dependencycycles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StronglyConnectedComponentsTest {

    @Test
    fun `acyclic graph has no components`() {
        val graph = DependencyGraph.of("a" to "b", "b" to "c", "a" to "c")
        assertTrue(StronglyConnectedComponents.find(graph.adjacency).isEmpty())
    }

    @Test
    fun `single cycle is detected`() {
        val graph = DependencyGraph.of("a" to "b", "b" to "c", "c" to "a")
        assertEquals(
            listOf(listOf("a", "b", "c")),
            StronglyConnectedComponents.find(graph.adjacency),
        )
    }

    @Test
    fun `multiple disjoint cycles are sorted deterministically`() {
        val graph = DependencyGraph.of(
            "x" to "y",
            "y" to "x",
            "a" to "b",
            "b" to "c",
            "c" to "a",
        )
        assertEquals(
            listOf(
                listOf("a", "b", "c"),
                listOf("x", "y"),
            ),
            StronglyConnectedComponents.find(graph.adjacency),
        )
    }

    @Test
    fun `self loops are ignored`() {
        val graph = DependencyGraph.fromNodeList(listOf("a"), mapOf("a" to listOf("a")))
        assertTrue(StronglyConnectedComponents.find(graph.adjacency).isEmpty())
    }

    @Test
    fun `two cycles sharing a one-way edge stay separate`() {
        val graph = DependencyGraph.of(
            "a" to "b",
            "b" to "a",
            "b" to "c",
            "c" to "d",
            "d" to "c",
        )
        assertEquals(
            listOf(
                listOf("a", "b"),
                listOf("c", "d"),
            ),
            StronglyConnectedComponents.find(graph.adjacency),
        )
    }

    @Test
    fun `large chain does not overflow the stack`() {
        val edges = mutableMapOf<String, MutableSet<String>>()
        val count = 20_000
        for (index in 0 until count) {
            val next = if (index == count - 1) 0 else index + 1
            edges["n%05d".format(index)] = mutableSetOf("n%05d".format(next))
        }
        val components = StronglyConnectedComponents.find(edges)
        assertEquals(1, components.size)
        assertEquals(count, components.single().size)
    }

    @Test
    fun `package graph aggregates class edges and drops intra-package edges`() {
        val graph = DependencyGraph.of(
            "p.a.A" to "p.a.B",
            "p.a.B" to "q.b.C",
            "q.b.C" to "p.a.A",
        )
        val packageGraph = graph.toPackageGraph()
        assertEquals(listOf("p.a", "q.b"), packageGraph.nodes)
        assertEquals(2, packageGraph.edgeCount)
        assertTrue("p.a" in packageGraph.adjacency.getValue("q.b"))
    }
}
