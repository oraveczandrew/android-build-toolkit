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

/**
 * Iterative Tarjan strongly connected components. Self-loops are ignored, so only components with
 * more than one node are returned. The result is deterministic: each component is sorted, and
 * components are sorted by their first node.
 *
 * The traversal works on dense integer node ids and primitive arrays to avoid boxing and
 * per-node allocations.
 */
object StronglyConnectedComponents {

    fun find(adjacency: Map<String, Collection<String>>): List<List<String>> {
        val allNames = HashSet<String>(adjacency.size * 2)
        for ([source, targets] in adjacency) {
            allNames.add(source)
            for (target in targets) {
                allNames.add(target)
            }
        }
        if (allNames.isEmpty()) return emptyList()

        val nodeNames = allNames.toMutableList()
        nodeNames.sort()
        val nodeCount = nodeNames.size

        val idOf = HashMap<String, Int>(nodeCount * 2)
        for (index in 0 until nodeCount) {
            idOf[nodeNames[index]] = index
        }

        // Flatten adjacency into CSR-style primitive arrays.
        val starts = IntArray(nodeCount + 1)
        for (index in 0 until nodeCount) {
            val targets = adjacency[nodeNames[index]]
            starts[index + 1] = starts[index] + (targets?.size ?: 0)
        }
        val neighborIds = IntArray(starts[nodeCount])
        for (index in 0 until nodeCount) {
            val targets = adjacency[nodeNames[index]] ?: continue
            var position = starts[index]
            for (target in targets) {
                neighborIds[position++] = idOf.getValue(target)
            }
        }

        val indexOf = IntArray(nodeCount) { -1 }
        val lowLink = IntArray(nodeCount)
        val onStack = BooleanArray(nodeCount)

        val nodeStack = IntArray(nodeCount)
        var nodeStackSize = 0

        val callNodes = IntArray(nodeCount)
        val callNextEdge = IntArray(nodeCount)
        val poppedIds = IntArray(nodeCount)

        val result = mutableListOf<List<String>>()
        var nextIndex = 0

        for (root in 0 until nodeCount) {
            if (indexOf[root] != -1) continue

            var depth = 1
            callNodes[0] = root
            callNextEdge[0] = starts[root]
            indexOf[root] = nextIndex
            lowLink[root] = nextIndex
            nextIndex++
            nodeStack[nodeStackSize++] = root
            onStack[root] = true

            while (depth > 0) {
                val frameIndex = depth - 1
                val node = callNodes[frameIndex]
                val edgeCursor = callNextEdge[frameIndex]

                if (edgeCursor < starts[node + 1]) {
                    val neighbor = neighborIds[edgeCursor]
                    callNextEdge[frameIndex] = edgeCursor + 1
                    if (indexOf[neighbor] == -1) {
                        indexOf[neighbor] = nextIndex
                        lowLink[neighbor] = nextIndex
                        nextIndex++
                        nodeStack[nodeStackSize++] = neighbor
                        onStack[neighbor] = true
                        callNodes[depth] = neighbor
                        callNextEdge[depth] = starts[neighbor]
                        depth++
                    } else if (onStack[neighbor] && indexOf[neighbor] < lowLink[node]) {
                        lowLink[node] = indexOf[neighbor]
                    }
                } else {
                    depth--
                    if (depth > 0) {
                        val parent = callNodes[depth - 1]
                        if (lowLink[node] < lowLink[parent]) {
                            lowLink[parent] = lowLink[node]
                        }
                    }
                    if (lowLink[node] == indexOf[node]) {
                        var componentSize = 0
                        while (true) {
                            val member = nodeStack[--nodeStackSize]
                            onStack[member] = false
                            poppedIds[componentSize++] = member
                            if (member == node) break
                        }
                        if (componentSize > 1) {
                            // Node ids are assigned in sorted name order, so sorting ids also
                            // sorts the component's node names.
                            poppedIds.sort(0, componentSize)
                            val component = ArrayList<String>(componentSize)
                            for (position in 0 until componentSize) {
                                component.add(nodeNames[poppedIds[position]])
                            }
                            result.add(component)
                        }
                    }
                }
            }
        }

        result.sortWith(compareBy<List<String>> { it.first() }.thenBy { it.size })
        return result
    }
}
