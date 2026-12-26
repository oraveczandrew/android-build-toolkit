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

import java.util.SortedSet
import java.util.TreeMap
import java.util.TreeSet

/**
 * Deterministic directed graph. Every node has a sorted adjacency set, including nodes without
 * outgoing edges.
 */
class DependencyGraph private constructor(
    @JvmField
    val adjacency: Map<String, SortedSet<String>>,
    @Suppress("UNUSED_PARAMETER") sortedMarker: Unit,
) {

    constructor(edges: Map<String, Collection<String>>) : this(toSortedAdjacency(edges), Unit)

    @JvmField
    val nodes: List<String> = adjacency.keys.toList()
    @JvmField
    val edgeCount: Int = adjacency.values.sumOf { it.size }

    /**
     * Iterates edges inside [component] in lexicographic order. [component] is expected to be
     * sorted (SCC components and cycles are sorted).
     */
    inline fun forEachEdgeInside(component: Collection<String>, action: (String, String) -> Unit): Int {
        val members = component.toHashSet()
        var count = 0
        for (source in component) {
            val targets = adjacency[source] ?: continue
            for (target in targets) {
                if (target in members) {
                    count++
                    action(source, target)
                }
            }
        }
        return count
    }

    fun toPackageGraph(): DependencyGraph {
        val packageOf = HashMap<String, String>(adjacency.size * 2)
        val packages = HashSet<String>()
        for (node in adjacency.keys) {
            val pkg = node.packageName()
            packageOf[node] = pkg
            packages.add(pkg)
        }
        val packageEdges = TreeMap<String, TreeSet<String>>()
        for (pkg in packages) {
            packageEdges[pkg] = TreeSet()
        }
        for ([source, targets] in adjacency) {
            if (targets.isEmpty()) continue
            val sourcePackage = packageOf.getValue(source)
            val sourceTargets = packageEdges.getValue(sourcePackage)
            for (target in targets) {
                val targetPackage = packageOf.getValue(target)
                if (targetPackage != sourcePackage) {
                    sourceTargets.add(targetPackage)
                }
            }
        }
        return fromSortedAdjacency(packageEdges)
    }

    companion {
        internal fun fromSortedAdjacency(adjacency: TreeMap<String, TreeSet<String>>): DependencyGraph =
            DependencyGraph(adjacency, Unit)

        private fun toSortedAdjacency(edges: Map<String, Collection<String>>): TreeMap<String, TreeSet<String>> {
            val result = TreeMap<String, TreeSet<String>>()
            for ([source, targets] in edges) {
                val sourceTargets = result.getOrPut(source) { TreeSet() }
                for (target in targets) {
                    sourceTargets.add(target)
                    if (target !in result) {
                        result[target] = TreeSet()
                    }
                }
            }
            return result
        }

        fun of(vararg edges: Pair<String, String>): DependencyGraph {
            val map = mutableMapOf<String, MutableSet<String>>()
            for ([source, target] in edges) {
                map.getOrPut(source) { mutableSetOf() }.add(target)
                if (target !in map) {
                    map[target] = mutableSetOf()
                }
            }
            return DependencyGraph(map)
        }

        fun fromNodeList(nodes: Collection<String>, edges: Map<String, Collection<String>>): DependencyGraph {
            val result = TreeMap<String, TreeSet<String>>()
            for (node in nodes) {
                result[node] = TreeSet()
            }
            for ([source, targets] in edges) {
                val sourceTargets = result.getOrPut(source) { TreeSet() }
                sourceTargets.addAll(targets)
                for (target in targets) {
                    if (target !in result) {
                        result[target] = TreeSet()
                    }
                }
            }
            return fromSortedAdjacency(result)
        }
    }
}

internal fun String.packageName(): String {
    val index = lastIndexOf('.')
    return if (index < 0) "" else substring(0, index)
}
