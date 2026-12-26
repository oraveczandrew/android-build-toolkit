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

import hu.oandras.buildtoolkit.gradle.util.filterToList
import hu.oandras.buildtoolkit.gradle.util.mapToList
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.util.TreeMap
import java.util.TreeSet

internal fun buildFilteredClassAnalysis(
    classDirs: List<Directory>,
    classJars: List<RegularFile>,
    includePackages: List<String>,
    excludePackages: List<String>,
    excludeGeneratedClasses: Boolean,
): ClassGraphAnalysis {
    val excludeClass: (String) -> Boolean =
        if (excludeGeneratedClasses) { name -> isGeneratedClass(name) } else { _ -> false }
    val analysis = ClassDependencyGraphBuilder().analyzeFromPaths(
        classDirectories = classDirs.mapToList { it.asFile },
        classJars = classJars.mapToList { it.asFile },
        excludeClass = excludeClass,
    )
    val filteredGraph = filterGraph(
        graph = analysis.graph,
        includePackages = includePackages,
        excludePackages = excludePackages,
        excludeGeneratedClasses = excludeGeneratedClasses,
    )
    val keptNodes = HashSet<String>(filteredGraph.nodes.size * 2)
    keptNodes.addAll(filteredGraph.nodes)
    val filteredIntentReferences = TreeMap<String, TreeSet<String>>()
    for ([source, targets] in analysis.explicitIntentReferences) {
        if (source !in keptNodes) continue
        val keptTargets = TreeSet<String>()
        for (target in targets) {
            if (target in keptNodes) {
                keptTargets.add(target)
            }
        }
        if (keptTargets.isNotEmpty()) {
            filteredIntentReferences[source] = keptTargets
        }
    }
    return ClassGraphAnalysis(filteredGraph, filteredIntentReferences)
}

internal fun buildFilteredClassGraph(
    classDirs: List<Directory>,
    classJars: List<RegularFile>,
    includePackages: List<String>,
    excludePackages: List<String>,
    excludeGeneratedClasses: Boolean,
): DependencyGraph = buildFilteredClassAnalysis(
    classDirs = classDirs,
    classJars = classJars,
    includePackages = includePackages,
    excludePackages = excludePackages,
    excludeGeneratedClasses = excludeGeneratedClasses,
).graph

internal fun isGeneratedClass(nodeName: String): Boolean {
    val pkg = nodeName.packageName()
    if (pkg == "databinding" || pkg.endsWith(".databinding") || pkg.contains(".databinding.")) {
        return true
    }
    val simpleName = if (pkg.isEmpty()) nodeName else nodeName.substring(pkg.length + 1)
    return isGeneratedSimpleName(simpleName, "R") || isGeneratedSimpleName(simpleName, "BuildConfig")
}

private fun isGeneratedSimpleName(simpleName: String, baseName: String): Boolean =
    simpleName == baseName ||
        (simpleName.length > baseName.length &&
            simpleName.startsWith(baseName) &&
            simpleName[baseName.length] == '$')

internal fun filterGraph(
    graph: DependencyGraph,
    includePackages: List<String>,
    excludePackages: List<String>,
    excludeGeneratedClasses: Boolean = false,
): DependencyGraph {
    if (includePackages.isEmpty() && excludePackages.isEmpty() && !excludeGeneratedClasses) return graph
    val includeDotted = includePackages.mapToList { "$it." }
    val excludeDotted = excludePackages.mapToList { "$it." }

    fun matchesAny(pkg: String, exact: List<String>, dotted: List<String>): Boolean {
        for (index in exact.indices) {
            if (pkg == exact[index] || pkg.startsWith(dotted[index])) return true
        }
        return false
    }

    val keptNodes = graph.nodes.filterToList { node ->
        val pkg = node.packageName()
        val included = includePackages.isEmpty() || matchesAny(pkg, includePackages, includeDotted)
        val excluded = (excludePackages.isNotEmpty() && matchesAny(pkg, excludePackages, excludeDotted)) ||
            (excludeGeneratedClasses && isGeneratedClass(node))
        included && !excluded
    }
    val keptSet = HashSet<String>(keptNodes.size * 2)
    keptSet.addAll(keptNodes)

    val filteredEdges = TreeMap<String, TreeSet<String>>()
    for (node in keptNodes) {
        filteredEdges[node] = TreeSet()
    }
    for (source in keptNodes) {
        val targets = graph.adjacency[source] ?: continue
        val sourceTargets = filteredEdges.getValue(source)
        for (target in targets) {
            if (target in keptSet) {
                sourceTargets.add(target)
            }
        }
    }
    return DependencyGraph.fromSortedAdjacency(filteredEdges)
}

@CacheableTask
abstract class CheckDependencyCyclesTask : DefaultTask() {

    @get:Input
    abstract val variantName: Property<String>

    @get:Input
    abstract val mode: Property<DependencyCycleMode>

    @get:Input
    abstract val failOnCycle: Property<Boolean>

    @get:Input
    abstract val writeJsonReport: Property<Boolean>

    @get:Input
    abstract val includePackages: ListProperty<String>

    @get:Input
    abstract val excludePackages: ListProperty<String>

    @get:Input
    abstract val excludeGeneratedClasses: Property<Boolean>

    @get:Input
    abstract val reportExplicitIntentReferences: Property<Boolean>

    @get:Input
    abstract val maxEdgesPerCycle: Property<Int>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classDirs: ListProperty<Directory>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classJars: ListProperty<RegularFile>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val baselineFiles: ConfigurableFileCollection

    @get:Input
    abstract val baselinePath: Property<String>

    @get:Input
    abstract val baselineExplicitlyConfigured: Property<Boolean>

    @get:OutputDirectory
    abstract val reportDir: DirectoryProperty

    @TaskAction
    fun check() {
        val analysis = buildFilteredClassAnalysis(
            classDirs = classDirs.getOrElse(emptyList()),
            classJars = classJars.getOrElse(emptyList()),
            includePackages = includePackages.getOrElse(emptyList()),
            excludePackages = excludePackages.getOrElse(emptyList()),
            excludeGeneratedClasses = excludeGeneratedClasses.getOrElse(true),
        )
        val classGraph = analysis.graph
        val packageGraph = classGraph.toPackageGraph()
        val classCycles = StronglyConnectedComponents.find(classGraph.adjacency)
        val packageCycles = StronglyConnectedComponents.find(packageGraph.adjacency)

        val baselinePathValue = baselinePath.getOrElse("")
        val baselineFileValue = baselinePathValue.takeIf { it.isNotEmpty() }?.let(::File)
        val baselinePresent = baselineFileValue != null && baselineFileValue.isFile
        if (!baselinePresent && baselineExplicitlyConfigured.getOrElse(false)) {
            throw GradleException(
                "Configured dependency cycle baseline file does not exist: " +
                    "${baselinePathValue.ifEmpty { "(not specified)" }}. " +
                    "Create it with updateDependencyCycleBaseline or fix dependencyCycles.baseline."
            )
        }
        val baseline = if (baselinePresent) {
            CycleBaseline.parse(baselineFileValue.readText())
        } else {
            CycleBaseline()
        }
        val evaluation = baseline.evaluate(classCycles)

        val report = DependencyCycleReport(
            variantName = variantName.get(),
            mode = mode.get(),
            packageGraph = packageGraph,
            classGraph = classGraph,
            packageCycles = packageCycles,
            classCycles = classCycles,
            evaluation = evaluation,
            baselinePresent = baselinePresent,
            maxEdgesPerCycle = maxEdgesPerCycle.getOrElse(1000),
            explicitIntentReferences = analysis.explicitIntentReferences,
            reportExplicitIntentReferences = reportExplicitIntentReferences.getOrElse(true),
        )

        val outputDir = reportDir.get().asFile
        outputDir.mkdirs()
        outputDir.resolve("report.txt").writeText(report.renderText())
        if (writeJsonReport.getOrElse(true)) {
            outputDir.resolve("cycles.json").writeText(report.renderJson() + "\n")
        }

        if (evaluation.hasStaleBaseline) {
            logger.lifecycle(
                "Dependency cycle baseline contains stale entries (${evaluation.staleBaselineCycles.size} " +
                    "shrunk, ${evaluation.removedCycles.size} removed). " +
                    "Run updateDependencyCycleBaseline to refresh " +
                    "${baselineFileValue?.path ?: "the baseline"}."
            )
        }

        if (failOnCycle.getOrElse(true) && evaluation.hasNewCycles) {
            throw GradleException(buildFailureMessage(evaluation, classGraph, baselinePresent))
        }
    }

    private fun buildFailureMessage(
        evaluation: BaselineEvaluation,
        classGraph: DependencyGraph,
        baselinePresent: Boolean,
    ): String = buildString {
        appendLine(
            "Dependency cycle check failed for variant '${variantName.get()}': " +
                "${evaluation.newCycles.size} new class-level cycle(s) not covered by the baseline."
        )
        if (!baselinePresent) {
            appendLine("No baseline is configured, so every cycle is treated as new.")
        }
        val newCycles = evaluation.newCycles
        for (cycleIndex in newCycles.indices) {
            val cycle = newCycles[cycleIndex]
            appendLine()
            append("New cycle #").append(cycleIndex + 1).append(" (size=").append(cycle.size).appendLine("):")
            var totalEdges = 0
            var shownEdges = 0
            classGraph.forEachEdgeInside(cycle) { source, target ->
                totalEdges++
                if (shownEdges < 25) {
                    append("  ").append(source).append(" -> ").append(target).appendLine()
                    shownEdges++
                }
            }
            if (totalEdges > shownEdges) {
                append("  ... (").append(totalEdges - shownEdges).appendLine(" more edges)")
            }
            if (totalEdges == 0) {
                for (node in cycle) {
                    append("  ").append(node).appendLine()
                }
            }
        }
        appendLine()
        append(
            "If these cycles are accepted, run updateDependencyCycleBaseline and commit the updated baseline file."
        )
    }
}

@DisableCachingByDefault(because = "Reads the previous baseline for a diff summary and rewrites a checked-in file")
abstract class UpdateDependencyCycleBaselineTask : DefaultTask() {

    @get:Input
    abstract val includePackages: ListProperty<String>

    @get:Input
    abstract val excludePackages: ListProperty<String>

    @get:Input
    abstract val excludeGeneratedClasses: Property<Boolean>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classDirs: ListProperty<Directory>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classJars: ListProperty<RegularFile>

    @get:OutputFile
    abstract val baselineFile: RegularFileProperty

    @TaskAction
    fun update() {
        val classGraph = buildFilteredClassGraph(
            classDirs = classDirs.getOrElse(emptyList()),
            classJars = classJars.getOrElse(emptyList()),
            includePackages = includePackages.getOrElse(emptyList()),
            excludePackages = excludePackages.getOrElse(emptyList()),
            excludeGeneratedClasses = excludeGeneratedClasses.getOrElse(true),
        )
        val classCycles = StronglyConnectedComponents.find(classGraph.adjacency)
        val newBaseline = CycleBaseline(cycles = classCycles)
        val target = baselineFile.get().asFile

        val oldBaseline = if (target.isFile) {
            runCatching { CycleBaseline.parse(target.readText()) }.getOrNull()
        } else {
            null
        }
        (val newCycles, val removedCycles, val staleBaselineCycles) = (oldBaseline ?: CycleBaseline()).evaluate(classCycles)

        target.parentFile?.mkdirs()
        target.writeText(newBaseline.toJson() + "\n")
        logger.lifecycle(
            "Dependency cycle baseline written to ${target.path}: " +
                "${classCycles.size} cycle(s), ${newCycles.size} new, " +
                "${removedCycles.size} removed, ${staleBaselineCycles.size} shrunk."
        )
        for (cycle in removedCycles) {
            logger.lifecycle("Removed cycle (${cycle.size}): ${cycle.joinToString(", ")}")
        }
        for (cycle in staleBaselineCycles) {
            logger.lifecycle("Shrunk cycle (${cycle.size}): ${cycle.joinToString(", ")}")
        }
    }
}
