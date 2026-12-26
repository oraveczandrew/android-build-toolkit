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

import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.ScopedArtifacts
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.TaskProvider

class DependencyCyclePlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val androidComponents = project.extensions.findByType(AndroidComponentsExtension::class.java)
            ?: throw IllegalStateException(
                "The 'hu.oandras.buildtoolkit.dependencycycles' plugin requires an Android application " +
                    "or library module."
            )

        val extension = project.extensions.create(
            "dependencyCycles",
            DependencyCycleExtension::class.java,
        )
        extension.mode.convention(DependencyCycleMode.BOTH)
        extension.failOnCycle.convention(true)
        extension.reportDir.convention(project.layout.buildDirectory.dir("reports/dependency-cycles"))
        extension.attachToCheck.convention(false)
        extension.includePackages.convention(emptyList())
        extension.excludePackages.convention(emptyList())
        extension.excludeGeneratedClasses.convention(true)
        extension.enabledVariants.convention(emptySet())
        extension.maxEdgesPerCycle.convention(1000)
        extension.writeJsonReport.convention(true)
        extension.reportExplicitIntentReferences.convention(true)

        val checkAll = project.tasks.register("checkDependencyCycles") { task ->
            task.group = "verification"
            task.description = "Checks Android variant classes for dependency cycles not covered by the baseline."
        }
        val updateAll = project.tasks.register("updateDependencyCycleBaseline") { task ->
            task.group = "verification"
            task.description =
                "Regenerates the accepted dependency-cycle baseline from the primary variant " +
                    "(debug when available, otherwise the first enabled variant)."
        }
        val defaultBaselineFile = project.layout.projectDirectory.file("config/dependency-cycles.json")

        val checkTasks = mutableListOf<Pair<String, TaskProvider<CheckDependencyCyclesTask>>>()
        val updateTasks = mutableListOf<Pair<String, TaskProvider<UpdateDependencyCycleBaselineTask>>>()

        androidComponents.onVariants { variant ->
            val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
            val checkTaskName = "check${suffix}DependencyCycles"
            val updateTaskName = "update${suffix}DependencyCycleBaseline"

            val checkTask = project.tasks.register(checkTaskName, CheckDependencyCyclesTask::class.java) { task ->
                task.group = "verification"
                task.description = "Checks ${variant.name} project classes for dependency cycles."
                task.variantName.set(variant.name)
                task.mode.set(extension.mode)
                task.failOnCycle.set(extension.failOnCycle)
                task.writeJsonReport.set(extension.writeJsonReport)
                task.includePackages.set(extension.includePackages)
                task.excludePackages.set(extension.excludePackages)
                task.excludeGeneratedClasses.set(extension.excludeGeneratedClasses)
                task.maxEdgesPerCycle.set(extension.maxEdgesPerCycle)
                task.reportExplicitIntentReferences.set(extension.reportExplicitIntentReferences)
                task.reportDir.set(extension.reportDir)
                val configuredBaseline = extension.baseline.orNull
                val effectiveBaseline = configuredBaseline ?: defaultBaselineFile
                task.baselineFiles.from(effectiveBaseline)
                task.baselinePath.set(effectiveBaseline.asFile.path)
                task.baselineExplicitlyConfigured.set(configuredBaseline != null)
            }
            variant.artifacts.forScope(ScopedArtifacts.Scope.PROJECT).use(checkTask).toGet(
                ScopedArtifact.CLASSES,
                { task -> task.classJars },
                { task -> task.classDirs },
            )

            val updateTask = project.tasks.register(
                updateTaskName,
                UpdateDependencyCycleBaselineTask::class.java,
            ) { task ->
                task.group = "verification"
                task.description = "Updates the dependency-cycle baseline from ${variant.name} project classes."
                task.includePackages.set(extension.includePackages)
                task.excludePackages.set(extension.excludePackages)
                task.excludeGeneratedClasses.set(extension.excludeGeneratedClasses)
                task.baselineFile.set(extension.baseline.orElse(defaultBaselineFile))
            }
            variant.artifacts.forScope(ScopedArtifacts.Scope.PROJECT).use(updateTask).toGet(
                ScopedArtifact.CLASSES,
                { task -> task.classJars },
                { task -> task.classDirs },
            )

            checkTasks.add(variant.name to checkTask)
            updateTasks.add(variant.name to updateTask)
        }

        project.afterEvaluate {
            val enabled = extension.enabledVariants.get()
            val enabledCheckTasks = checkTasks.filter { [name, _] ->
                enabled.isEmpty() || name in enabled
            }.map { it.second }
            checkAll.configure { task ->
                task.dependsOn(enabledCheckTasks)
            }

            val primaryUpdate = updateTasks.firstOrNull { [name, _] -> name in enabled }
                ?: updateTasks.firstOrNull { [name, _] -> name == "debug" }
                ?: updateTasks.firstOrNull()
            primaryUpdate?.let { [_, provider] ->
                updateAll.configure { task -> task.dependsOn(provider) }
            }

            if (extension.attachToCheck.get()) {
                project.tasks.matching { it.name == "check" }.configureEach { task ->
                    task.dependsOn(checkAll)
                }
            }
        }
    }
}
