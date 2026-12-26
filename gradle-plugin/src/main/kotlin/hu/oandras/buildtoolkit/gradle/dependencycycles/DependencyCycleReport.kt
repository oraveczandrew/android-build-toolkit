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

enum class DependencyCycleMode {
    BOTH,
    PACKAGE,
    CLASS;

    val id: String get() = name.lowercase()
    val includesPackages: Boolean get() = this != CLASS
    val includesClasses: Boolean get() = this != PACKAGE
}

data class ReportedCycle(
    @JvmField
    val granularity: String,
    @JvmField
    val id: Int,
    @JvmField
    val nodes: List<String>,
    @JvmField
    val status: String,
)

class DependencyCycleReport(
    private val variantName: String,
    private val mode: DependencyCycleMode,
    private val packageGraph: DependencyGraph,
    private val classGraph: DependencyGraph,
    private val packageCycles: List<List<String>>,
    private val classCycles: List<List<String>>,
    private val evaluation: BaselineEvaluation,
    private val baselinePresent: Boolean,
    private val maxEdgesPerCycle: Int,
    private val explicitIntentReferences: Map<String, Set<String>> = emptyMap(),
    private val reportExplicitIntentReferences: Boolean = true,
) {

    private val sortedPackageCycles: List<List<String>> = packageCycles.sortedByCycle()
    private val sortedClassCycles: List<List<String>> = classCycles.sortedByCycle()

    private val sortedIntentReferences: List<Pair<String, String>> =
        if (!reportExplicitIntentReferences) {
            emptyList()
        } else {
            val references = ArrayList<Pair<String, String>>()
            for ([source, targets] in explicitIntentReferences) {
                for (target in targets) {
                    references.add(source to target)
                }
            }
            references.sortWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
            references
        }

    private val crossPackageIntentReferenceCount: Int =
        sortedIntentReferences.count { [source, target] -> source.packageName() != target.packageName() }

    private val packageCyclesReported: List<ReportedCycle> =
        sortedPackageCycles.mapIndexed { index, cycle ->
            ReportedCycle(
                granularity = "package",
                id = index + 1,
                nodes = cycle,
                status = "reported",
            )
        }

    private val classCyclesReported: List<ReportedCycle> =
        sortedClassCycles.mapIndexed { index, cycle ->
            ReportedCycle(
                granularity = "class",
                id = index + 1,
                nodes = cycle,
                status = classStatus(cycle),
            )
        }

    private fun classStatus(cycle: List<String>): String {
        if (!baselinePresent) return "new"
        return if (evaluation.acceptedCycles.any { it == cycle }) "accepted" else "new"
    }

    fun renderText(): String = buildString {
        val baselineState = when {
            !baselinePresent -> "none"
            evaluation.hasNewCycles -> "unmatched"
            else -> "matched"
        }
        appendLine("# dependency-cycles report")
        append("mode=").append(mode.id).appendLine()
        append("variant=").append(variantName).appendLine()
        append("packages=").append(packageGraph.nodes.size).appendLine()
        append("package_edges=").append(packageGraph.edgeCount).appendLine()
        append("classes=").append(classGraph.nodes.size).appendLine()
        append("edges=").append(classGraph.edgeCount).appendLine()
        if (reportExplicitIntentReferences) {
            append("explicit_intent_references=").append(sortedIntentReferences.size).appendLine()
            append("cross_package_intent_references=").append(crossPackageIntentReferenceCount)
                .appendLine()
        }
        append("baseline=").append(baselineState).appendLine()
        append("new_cycles=").append(evaluation.newCycles.size).appendLine()
        append("removed_cycles=").append(evaluation.removedCycles.size).appendLine()
        if (evaluation.staleBaselineCycles.isNotEmpty()) {
            append("stale_baseline_cycles=").append(evaluation.staleBaselineCycles.size).appendLine()
        }

        if (evaluation.removedCycles.isNotEmpty() || evaluation.staleBaselineCycles.isNotEmpty()) {
            appendLine()
            appendLine("# baseline diff")
            appendBaselineDiff("removed", evaluation.removedCycles)
            appendBaselineDiff("stale", evaluation.staleBaselineCycles)
        }

        if (mode.includesPackages) {
            appendLine()
            appendLine("# package cycles")
            for (cycle in packageCyclesReported) {
                appendCycle(cycle, packageGraph)
            }
        }

        if (mode.includesClasses) {
            appendLine()
            appendLine("# class cycles")
            for (cycle in classCyclesReported) {
                appendCycle(cycle, classGraph)
            }
        }

        if (reportExplicitIntentReferences && sortedIntentReferences.isNotEmpty()) {
            appendLine()
            appendLine("# explicit intent references")
            for ([source, target] in sortedIntentReferences) {
                val crossPackage = source.packageName() != target.packageName()
                append(source).append(" -> ").append(target)
                    .append(" cross_package=").append(crossPackage)
                    .appendLine()
            }
        }

        appendLine()
        appendLine("summary:")
        if (mode.includesPackages) {
            append("  package_cycles=").append(packageCycles.size).appendLine()
        }
        if (mode.includesClasses) {
            append("  class_cycles=").append(classCycles.size).appendLine()
        }
        append("  new=").append(evaluation.newCycles.size).appendLine()
        append("  removed=").append(evaluation.removedCycles.size).appendLine()
        if (evaluation.staleBaselineCycles.isNotEmpty()) {
            append("  stale_baseline=").append(evaluation.staleBaselineCycles.size).appendLine()
        }
        if (mode.includesPackages) {
            append("  largest_package_cycle=").append(packageCycles.maxOfOrNull { it.size } ?: 0).appendLine()
        }
        if (mode.includesClasses) {
            append("  largest_class_cycle=").append(classCycles.maxOfOrNull { it.size } ?: 0).appendLine()
        }
        if (reportExplicitIntentReferences) {
            append("  explicit_intent_references=").append(sortedIntentReferences.size).appendLine()
            append("  cross_package_intent_references=").append(crossPackageIntentReferenceCount).appendLine()
        }
    }

    private fun StringBuilder.appendBaselineDiff(status: String, cycles: List<List<String>>) {
        for (cycle in cycles) {
            append("baseline cycle status=").append(status)
                .append(" size=").append(cycle.size)
                .appendLine()
            appendLine("nodes:")
            for (node in cycle) {
                append("  ").append(node).appendLine()
            }
            appendLine()
        }
    }

    private fun StringBuilder.appendCycle(cycle: ReportedCycle, graph: DependencyGraph) {
        append("cycle granularity=").append(cycle.granularity)
            .append(" id=").append(cycle.id)
            .append(" size=").append(cycle.nodes.size)
            .append(" status=").append(cycle.status)
            .appendLine()
        appendLine("nodes:")
        for (node in cycle.nodes) {
            append("  ").append(node).appendLine()
        }
        appendLine("edges:")
        var shownEdges = 0
        val limit = maxEdgesPerCycle
        val totalEdges = graph.forEachEdgeInside(cycle.nodes) { source, target ->
            if (limit !in 1..shownEdges) {
                append("  ").append(source).append(" -> ").append(target).appendLine()
                shownEdges++
            }
        }
        if (limit > 0 && totalEdges > shownEdges) {
            append("  ... (").append(totalEdges - shownEdges).appendLine(" more edges)")
        }
        appendLine()
    }

    fun renderJson(): String = buildString {
        appendLine("{")
        appendLine("  \"version\": 1,")
        append("  \"mode\": ").append(MiniJson.quote(mode.id)).appendLine(",")
        append("  \"variant\": ").append(MiniJson.quote(variantName)).appendLine(",")
        append("  \"packages\": ").append(packageGraph.nodes.size).appendLine(",")
        append("  \"packageEdges\": ").append(packageGraph.edgeCount).appendLine(",")
        append("  \"classes\": ").append(classGraph.nodes.size).appendLine(",")
        append("  \"edges\": ").append(classGraph.edgeCount).appendLine(",")
        append("  \"newCycles\": ").append(evaluation.newCycles.size).appendLine(",")
        append("  \"removedCycles\": ").append(evaluation.removedCycles.size).appendLine(",")
        append("  \"staleBaselineCycles\": ").append(evaluation.staleBaselineCycles.size).appendLine(",")
        appendJsonCycleNodeLists("removedCycleNodes", evaluation.removedCycles)
        appendJsonCycleNodeLists("staleBaselineCycleNodes", evaluation.staleBaselineCycles)
        appendJsonCycles(
            "packageCycles",
            if (mode.includesPackages) packageCyclesReported else emptyList(),
            packageGraph,
            last = false,
        )
        appendJsonCycles(
            "classCycles",
            if (mode.includesClasses) classCyclesReported else emptyList(),
            classGraph,
            last = false,
        )
        append("  \"explicitIntentReferenceCount\": ")
            .append(if (reportExplicitIntentReferences) sortedIntentReferences.size else 0)
            .appendLine(",")
        append("  \"crossPackageIntentReferenceCount\": ")
            .append(if (reportExplicitIntentReferences) crossPackageIntentReferenceCount else 0)
            .appendLine(",")
        appendJsonIntentReferences()
        append("}")
    }

    private fun StringBuilder.appendJsonIntentReferences() {
        append("  \"explicitIntentReferences\": [")
        if (sortedIntentReferences.isEmpty()) {
            appendLine("]")
            return
        }
        appendLine()
        for (index in sortedIntentReferences.indices) {
            val [source, target] = sortedIntentReferences[index]
            val sourcePackage = source.packageName()
            val targetPackage = target.packageName()
            appendLine("    {")
            append("      \"source\": ").append(MiniJson.quote(source)).appendLine(",")
            append("      \"target\": ").append(MiniJson.quote(target)).appendLine(",")
            append("      \"sourcePackage\": ").append(MiniJson.quote(sourcePackage)).appendLine(",")
            append("      \"targetPackage\": ").append(MiniJson.quote(targetPackage)).appendLine(",")
            append("      \"crossPackage\": ").append(sourcePackage != targetPackage).appendLine()
            append("    }")
            if (index != sortedIntentReferences.lastIndex) append(',')
            appendLine()
        }
        appendLine("  ]")
    }

    private fun StringBuilder.appendJsonCycleNodeLists(key: String, cycles: List<List<String>>) {
        append("  ").append(MiniJson.quote(key)).appendLine(": [")
        for (cycleIndex in cycles.indices) {
            val cycle = cycles[cycleIndex]
            appendLine("    [")
            for (nodeIndex in cycle.indices) {
                append("      ").append(MiniJson.quote(cycle[nodeIndex]))
                if (nodeIndex != cycle.lastIndex) append(',')
                appendLine()
            }
            append("    ]")
            if (cycleIndex != cycles.lastIndex) append(',')
            appendLine()
        }
        appendLine("  ],")
    }

    private fun StringBuilder.appendJsonCycles(
        key: String,
        cycles: List<ReportedCycle>,
        graph: DependencyGraph,
        last: Boolean,
    ) {
        append("  ").append(MiniJson.quote(key)).appendLine(": [")
        for (cycleIndex in cycles.indices) {
            (val id, val nodes, val status) = cycles[cycleIndex]
            appendLine("    {")
            append("      \"id\": ").append(id).appendLine(",")
            append("      \"status\": ").append(MiniJson.quote(status)).appendLine(",")
            append("      \"size\": ").append(nodes.size).appendLine(",")
            appendLine("      \"nodes\": [")
            for (nodeIndex in nodes.indices) {
                append("        ").append(MiniJson.quote(nodes[nodeIndex]))
                if (nodeIndex != nodes.lastIndex) append(',')
                appendLine()
            }
            appendLine("      ],")
            appendLine("      \"edges\": [")
            val edgeCount = graph.forEachEdgeInside(nodes) { _, _ -> }
            var edgeIndex = 0
            graph.forEachEdgeInside(nodes) { source, target ->
                append("        [").append(MiniJson.quote(source))
                    .append(", ").append(MiniJson.quote(target)).append(']')
                if (edgeIndex != edgeCount - 1) append(',')
                appendLine()
                edgeIndex++
            }
            appendLine("      ]")
            append("    }")
            if (cycleIndex != cycles.lastIndex) append(',')
            appendLine()
        }
        appendLine(if (last) "  ]" else "  ],")
    }
}
