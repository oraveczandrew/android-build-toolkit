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

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

abstract class DependencyCycleExtension {

    /**
     * Report mode: BOTH (default), PACKAGE or CLASS. Restricts only which views are rendered in
     * the report; baseline evaluation and failure decisions always use class-level cycles.
     */
    abstract val mode: Property<DependencyCycleMode>

    /**
     * Accepted class-level cycles. If unset, `config/dependency-cycles.json` is used when it
     * exists (and `updateDependencyCycleBaseline` writes there by default). When no baseline file
     * exists, every cycle is treated as new.
     */
    abstract val baseline: RegularFileProperty

    /** Fail the task when new cycles are found. Defaults to true. */
    abstract val failOnCycle: Property<Boolean>

    /** Report output directory. Defaults to build/reports/dependency-cycles. */
    abstract val reportDir: DirectoryProperty

    /** Attach checkDependencyCycles to the standard check task. Defaults to false. */
    abstract val attachToCheck: Property<Boolean>

    /** Optional package prefixes to include (empty means all project classes). */
    abstract val includePackages: ListProperty<String>

    /** Optional package prefixes to exclude. */
    abstract val excludePackages: ListProperty<String>

    /**
     * Excludes Android-generated classes from analysis and baseline by default:
     * `R`, `BuildConfig` and `databinding` package classes.
     */
    abstract val excludeGeneratedClasses: Property<Boolean>

    /**
     * Optional variant filter for aggregate tasks (empty means all variants). With an empty set
     * `checkDependencyCycles` depends on every variant, so configure the variants to check in CI.
     * `updateDependencyCycleBaseline` updates from the first enabled variant, preferring `debug`.
     */
    abstract val enabledVariants: SetProperty<String>

    /**
     * Maximum number of edges rendered per cycle in report.txt; 0 means unlimited. The JSON report
     * always contains all edges. Defaults to 1000.
     */
    abstract val maxEdgesPerCycle: Property<Int>

    /** Write the machine-readable cycles.json next to report.txt. Defaults to true. */
    abstract val writeJsonReport: Property<Boolean>

    /**
     * Include report-only class references from explicit `new Intent(Context, Class)` bytecode
     * patterns (and the matching JSON fields/section). Does not transform or rewrite bytecode.
     * Defaults to true.
     */
    abstract val reportExplicitIntentReferences: Property<Boolean>
}
