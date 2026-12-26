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

import hu.oandras.buildtoolkit.gradle.util.mapToList

/**
 * Stable representation of accepted class-level cycles. Serializable to and from a small,
 * deterministic JSON format so baseline diffs stay reviewable.
 */
class CycleBaseline(
    @JvmField
    val version: Int = 1,
    @JvmField
    val mode: String = "class",
    cycles: List<List<String>> = emptyList(),
) {

    @JvmField
    val cycles: List<List<String>> = normalizeCycles(cycles)

    fun toJson(): String = buildString {
        appendLine("{")
        appendLine("  \"version\": $version,")
        appendLine("  \"mode\": ${MiniJson.quote(mode)},")
        if (cycles.isEmpty()) {
            appendLine("  \"cycles\": []")
        } else {
            appendLine("  \"cycles\": [")
            cycles.forEachIndexed { index, cycle ->
                val suffix = if (index == cycles.lastIndex) "" else ","
                append("    [")
                append(cycle.joinToString(", ") { MiniJson.quote(it) })
                appendLine("]$suffix")
            }
            appendLine("  ]")
        }
        append("}")
    }

    fun evaluate(currentCycles: List<List<String>>): BaselineEvaluation {
        val baselineSets = cycles.mapToList { it.toSet() }
        val normalizedCurrent = currentCycles.map { it.sortedIfNeeded() }.distinct()
        val currentSets = normalizedCurrent.mapToList { it.toSet() }

        val newCycles = mutableListOf<List<String>>()
        val acceptedCycles = mutableListOf<List<String>>()
        for (index in normalizedCurrent.indices) {
            val current = normalizedCurrent[index]
            val currentSet = currentSets[index]
            var covered = false
            for (baselineIndex in baselineSets.indices) {
                if (baselineSets[baselineIndex].containsAll(currentSet)) {
                    covered = true
                    break
                }
            }
            if (covered) {
                acceptedCycles.add(current)
            } else {
                newCycles.add(current)
            }
        }

        val exactCurrent = currentSets.toHashSet()
        val usedBaseline = BooleanArray(baselineSets.size)
        val staleBaseline = mutableListOf<List<String>>()
        for (index in baselineSets.indices) {
            val baselineSet = baselineSets[index]
            var coversCurrent = false
            for (currentSet in currentSets) {
                if (baselineSet.containsAll(currentSet)) {
                    coversCurrent = true
                    break
                }
            }
            if (coversCurrent) {
                usedBaseline[index] = true
                if (baselineSet !in exactCurrent) {
                    staleBaseline.add(cycles[index])
                }
            }
        }
        val removedCycles = mutableListOf<List<String>>()
        for (index in cycles.indices) {
            if (!usedBaseline[index]) {
                removedCycles.add(cycles[index])
            }
        }
        return BaselineEvaluation(
            acceptedCycles = acceptedCycles.sortedWith(::compareCyclesForReport),
            newCycles = newCycles.sortedWith(::compareCyclesForReport),
            removedCycles = removedCycles.sortedWith(::compareCyclesForReport),
            staleBaselineCycles = staleBaseline.sortedWith(::compareCyclesForReport),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CycleBaseline) return false
        return version == other.version && mode == other.mode && cycles == other.cycles
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + mode.hashCode()
        result = 31 * result + cycles.hashCode()
        return result
    }

    override fun toString(): String = "CycleBaseline(version=$version, mode=$mode, cycles=$cycles)"

    companion {
        fun parse(text: String): CycleBaseline {
            val root = MiniJson.parse(text)
            val map = root as? Map<*, *> ?: throw IllegalArgumentException("Baseline root must be a JSON object")
            val version = (map["version"] as? Number)?.toInt() ?: 1
            val mode = map["mode"] as? String ?: "class"
            val rawCycles = map["cycles"] as? List<*>
                ?: throw IllegalArgumentException("Baseline is missing the 'cycles' array")
            val cycles = rawCycles.mapIndexed { index, rawCycle ->
                val list = rawCycle as? List<*>
                    ?: throw IllegalArgumentException("Baseline cycle #${index + 1} must be an array")
                list.mapIndexed { nodeIndex, node ->
                    node as? String ?: throw IllegalArgumentException(
                        "Baseline cycle #${index + 1} node #${nodeIndex + 1} must be a string"
                    )
                }
            }
            if (mode != "class") {
                throw IllegalArgumentException("Unsupported baseline mode '$mode' (only 'class' is supported)")
            }
            if (version != 1) {
                throw IllegalArgumentException("Unsupported baseline version '$version' (only version 1 is supported)")
            }
            return CycleBaseline(version = version, mode = mode, cycles = cycles)
        }
    }
}

data class BaselineEvaluation(
    @JvmField
    val acceptedCycles: List<List<String>>,
    @JvmField
    val newCycles: List<List<String>>,
    @JvmField
    val removedCycles: List<List<String>>,
    @JvmField
    val staleBaselineCycles: List<List<String>>,
) {
    val hasNewCycles: Boolean get() = newCycles.isNotEmpty()
    val hasStaleBaseline: Boolean get() = staleBaselineCycles.isNotEmpty() || removedCycles.isNotEmpty()
}

internal fun List<List<String>>.sortedByCycle(): List<List<String>> =
    map { it.sortedIfNeeded() }.distinct().sortedWith(::compareCyclesForReport)

internal fun List<String>.sortedIfNeeded(): List<String> =
    if (isSorted()) this else sorted()

private fun normalizeCycles(cycles: List<List<String>>): List<List<String>> {
    if (cycles.isEmpty()) return emptyList()
    return cycles
        .map { it.sortedIfNeeded() }
        .filter { it.size > 1 }
        .distinct()
        .sortedWith(::compareCyclesForNormalized)
}

private fun compareCyclesForNormalized(a: List<String>, b: List<String>): Int {
    val firstCompare = (a.firstOrNull() ?: "").compareTo(b.firstOrNull() ?: "")
    if (firstCompare != 0) return firstCompare
    val sizeCompare = a.size.compareTo(b.size)
    if (sizeCompare != 0) return sizeCompare
    for (index in a.indices) {
        val compare = a[index].compareTo(b[index])
        if (compare != 0) return compare
    }
    return 0
}

private fun compareCyclesForReport(a: List<String>, b: List<String>): Int {
    val sizeCompare = b.size.compareTo(a.size)
    if (sizeCompare != 0) return sizeCompare
    val firstCompare = (a.firstOrNull() ?: "").compareTo(b.firstOrNull() ?: "")
    if (firstCompare != 0) return firstCompare
    for (index in a.indices) {
        val compare = a[index].compareTo(b[index])
        if (compare != 0) return compare
    }
    return 0
}
