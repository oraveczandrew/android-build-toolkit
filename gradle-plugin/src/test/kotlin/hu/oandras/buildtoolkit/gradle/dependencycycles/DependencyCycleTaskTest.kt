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

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes

class DependencyCycleTaskTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `task fails without baseline and writes report`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/A", "p/B")
        writeClass(projectDir, "p/B", "p/A")

        val result = runner(projectDir, "checkCycles").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":checkCycles")?.outcome)
        assertTrue(result.output.contains("new class-level cycle"))
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report.contains("mode=both"))
        assertTrue(report.contains("cycle granularity=class id=1 size=2 status=new"))
        assertTrue(report.contains("p.A -> p.B"))
        assertTrue(projectDir.resolve("build/reports/dc/cycles.json").isFile)
    }

    @Test
    fun `task passes when baseline covers the cycle`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/A", "p/B")
        writeClass(projectDir, "p/B", "p/A")
        projectDir.resolve("baseline.json").writeText(
            CycleBaseline(cycles = listOf(listOf("p.A", "p.B"))).toJson()
        )

        val result = runner(projectDir, "checkCycles").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report.contains("baseline=matched"))
        assertTrue(report.contains("status=accepted"))
        assertTrue(report.contains("new_cycles=0"))
    }

    @Test
    fun `task fails when a node is added to a baseline cycle`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/A", "p/B")
        writeClass(projectDir, "p/B", "p/C")
        writeClass(projectDir, "p/C", "p/A")
        projectDir.resolve("baseline.json").writeText(
            CycleBaseline(cycles = listOf(listOf("p.A", "p.B"))).toJson()
        )

        val result = runner(projectDir, "checkCycles").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":checkCycles")?.outcome)
        assertTrue(result.output.contains("status=new") || result.output.contains("new class-level cycle"))
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report.contains("# baseline diff"))
        assertTrue(report.contains("baseline cycle status=removed"))
        val json = projectDir.resolve("build/reports/dc/cycles.json").readText()
        assertTrue(json.contains("\"removedCycleNodes\""))
    }

    @Test
    fun `update task writes baseline that allows subsequent check`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/A", "p/B")
        writeClass(projectDir, "p/B", "p/A")

        val updateResult = runner(projectDir, "updateBaseline").build()
        assertEquals(TaskOutcome.SUCCESS, updateResult.task(":updateBaseline")?.outcome)
        val baselineFile = projectDir.resolve("baseline.json")
        assertTrue(baselineFile.isFile)
        assertEquals(
            CycleBaseline(cycles = listOf(listOf("p.A", "p.B"))),
            CycleBaseline.parse(baselineFile.readText()),
        )

        val checkResult = runner(projectDir, "checkCycles").build()
        assertEquals(TaskOutcome.SUCCESS, checkResult.task(":checkCycles")?.outcome)
    }

    @Test
    fun `empty class directory produces an empty report`() {
        val projectDir = createProject()
        projectDir.resolve("classes").mkdirs()
        val result = runner(projectDir, "checkCycles").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report.contains("classes=0"))
        assertFalse(report.contains("cycle granularity"))
    }


    @Test
    fun `generated classes are excluded by default`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/A", "p/R")
        writeClass(projectDir, "p/R", "p/A")
        writeClass(projectDir, "p/BuildConfig", "p/A")
        writeClass(projectDir, "p/databinding/ViewBinding", "p/A")

        val result = runner(projectDir, "checkCycles").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report.contains("classes=1"))
        assertFalse(report.contains("cycle granularity"))
    }

    @Test
    fun `generated class heuristics cover nested R and BuildConfig classes`() {
        assertTrue(isGeneratedClass("p.R"))
        assertTrue(isGeneratedClass("p.R\$string"))
        assertTrue(isGeneratedClass("p.R\$styleable"))
        assertTrue(isGeneratedClass("p.BuildConfig"))
        assertTrue(isGeneratedClass("p.BuildConfig\$Inner"))
        assertTrue(isGeneratedClass("p.databinding.FooBinding"))
        assertTrue(isGeneratedClass("databinding.FooBinding"))
        assertFalse(isGeneratedClass("p.R2"))
        assertFalse(isGeneratedClass("p.SomeR"))
        assertFalse(isGeneratedClass("p.Binding"))
        assertFalse(isGeneratedClass("p.SubjectR\$Nested"))
    }

    @Test
    fun `nested generated classes do not contaminate package cycles`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/Main")
        writeClass(projectDir, "p/R\$string", "a/A")
        writeClass(projectDir, "p/R\$id", "a/A")
        writeClass(projectDir, "p/BuildConfig\$Inner", "a/A")
        writeClass(projectDir, "p/databinding/FooBindingImpl", "a/A")
        writeClass(projectDir, "a/A", "b/B", "p/R\$string")
        writeClass(projectDir, "b/B", "a/A")

        val result = runner(projectDir, "checkCycles").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report, report.contains("classes=3"))
        assertTrue(report, report.contains("packages=3"))
        assertTrue(report, report.contains("cycle granularity=package id=1 size=2"))
        assertTrue(report, report.contains("cycle granularity=class id=1 size=2"))
        assertTrue(report, report.contains("package_cycles=1"))
        assertTrue(report, report.contains("largest_package_cycle=2"))
        assertTrue(report, report.contains("class_cycles=1"))
        assertTrue(report, report.contains("largest_class_cycle=2"))
        assertFalse(report, report.contains("R\$"))
        assertFalse(report, report.contains("BuildConfig"))
        assertFalse(report, report.contains("databinding"))
        val packageSection = report.substringAfter("# package cycles").substringBefore("# class cycles")
        assertFalse(packageSection, packageSection.contains("\n  p\n"))
        assertTrue(packageSection, packageSection.contains("\n  a\n"))
        assertTrue(packageSection, packageSection.contains("\n  b\n"))
    }

    @Test
    fun `explicit intent references are reported as cross package candidates`() {
        val projectDir = createProject()
        writeIntentClass(projectDir, "p/Main", "q/DetailActivity", "p/OtherActivity")
        writeClass(projectDir, "q/DetailActivity")
        writeClass(projectDir, "p/OtherActivity")

        val result = runner(projectDir, "checkCycles").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report, report.contains("# explicit intent references"))
        assertTrue(report, report.contains("p.Main -> q.DetailActivity cross_package=true"))
        assertTrue(report, report.contains("p.Main -> p.OtherActivity cross_package=false"))
        assertTrue(report, report.contains("explicit_intent_references=2"))
        assertTrue(report, report.contains("cross_package_intent_references=1"))
        val json = projectDir.resolve("build/reports/dc/cycles.json").readText()
        assertTrue(json, json.contains("\"source\": \"p.Main\""))
        assertTrue(json, json.contains("\"target\": \"q.DetailActivity\""))
        assertTrue(json, json.contains("\"crossPackage\": true"))
        assertTrue(json, json.contains("\"crossPackageIntentReferenceCount\": 1"))
        assertTrue(MiniJson.parse(json) is Map<*, *>)
    }

    @Test
    fun `explicit intent references can be disabled`() {
        val projectDir = createProject(reportExplicitIntentReferences = false)
        writeIntentClass(projectDir, "p/Main", "q/DetailActivity")
        writeClass(projectDir, "q/DetailActivity")

        val result = runner(projectDir, "checkCycles").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertFalse(report, report.contains("# explicit intent references"))
        assertFalse(report, report.contains("explicit_intent_references="))
        val json = projectDir.resolve("build/reports/dc/cycles.json").readText()
        assertTrue(json, json.contains("\"explicitIntentReferenceCount\": 0"))
        assertTrue(json, json.contains("\"explicitIntentReferences\": []"))
    }

    @Test
    fun `maxEdgesPerCycle truncates text report but JSON keeps all edges`() {
        val projectDir = createProject(maxEdgesPerCycle = 1)
        writeClass(projectDir, "p/A", "p/B")
        writeClass(projectDir, "p/B", "p/C")
        writeClass(projectDir, "p/C", "p/D")
        writeClass(projectDir, "p/D", "p/A")

        val result = runner(projectDir, "checkCycles").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":checkCycles")?.outcome)
        val report = projectDir.resolve("build/reports/dc/report.txt").readText()
        assertTrue(report, report.contains("p.A -> p.B"))
        assertFalse(report, report.contains("p.B -> p.C"))
        assertTrue(report, report.contains("... (3 more edges)"))
        val json = projectDir.resolve("build/reports/dc/cycles.json").readText()
        assertTrue(json, json.contains("[\"p.D\", \"p.A\"]"))
        assertTrue(MiniJson.parse(json) is Map<*, *>)
    }

    @Test
    fun `missing configured baseline fails with clear message`() {
        val projectDir = createProject(explicitMissingBaseline = true)
        writeClass(projectDir, "p/A", "p/B")
        writeClass(projectDir, "p/B", "p/A")

        val result = runner(projectDir, "checkCycles").buildAndFail()
        assertTrue(result.output.contains("Configured dependency cycle baseline file does not exist"))
    }

    @Test
    fun `task is compatible with configuration cache reuse`() {
        val projectDir = createProject()
        writeClass(projectDir, "p/A", "p/B")

        val first = runner(projectDir, "checkCycles", "--configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, first.task(":checkCycles")?.outcome)
        val second = runner(projectDir, "checkCycles", "--configuration-cache").build()
        assertTrue(
            second.task(":checkCycles")?.outcome == TaskOutcome.SUCCESS ||
                second.task(":checkCycles")?.outcome == TaskOutcome.UP_TO_DATE
        )
        assertTrue(second.output, second.output.contains("Reusing configuration cache"))
    }

    @Test
    fun `plugin fails clearly without Android extension`() {
        val projectDir = temporaryFolder.newFolder()
        projectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"fixture\"\n")
        val agpApi = com.android.build.api.variant.AndroidComponentsExtension::class.java
            .protectionDomain.codeSource.location.toURI().path
        val classpathEntries = (pluginClasspath() + agpApi).joinToString(",\n        ") {
            "\"${it.replace("\\", "\\\\")}\""
        }
        projectDir.resolve("build.gradle.kts").writeText(
            """
            buildscript {
                dependencies {
                    classpath(files(
        $classpathEntries
                    ))
                }
            }
            apply(plugin = "hu.oandras.buildtoolkit.dependencycycles")
            """.trimIndent()
        )

        val result = runner(projectDir, "help").buildAndFail()
        assertTrue(result.output, result.output.contains("requires an Android application or library module"))
    }

    private fun createProject(
        maxEdgesPerCycle: Int = 1000,
        explicitMissingBaseline: Boolean = false,
        reportExplicitIntentReferences: Boolean = true,
    ): java.io.File {
        val projectDir = temporaryFolder.newFolder()
        projectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"fixture\"\n")
        projectDir.resolve("classes").mkdirs()
        val classpathEntries = pluginClasspath().joinToString(",\n        ") { "\"${it.replace("\\", "\\\\")}\"" }
        projectDir.resolve("build.gradle.kts").writeText(
            """
            buildscript {
                dependencies {
                    classpath(files(
        $classpathEntries
                    ))
                }
            }

            import hu.oandras.buildtoolkit.gradle.dependencycycles.*

            tasks.register<CheckDependencyCyclesTask>("checkCycles") {
                variantName.set("debug")
                mode.set(DependencyCycleMode.BOTH)
                failOnCycle.set(true)
                writeJsonReport.set(true)
                excludeGeneratedClasses.set(true)
                maxEdgesPerCycle.set($maxEdgesPerCycle)
                reportExplicitIntentReferences.set($reportExplicitIntentReferences)
                classDirs.add(layout.projectDirectory.dir("classes"))
                reportDir.set(layout.buildDirectory.dir("reports/dc"))
                val baseline = layout.projectDirectory.file("baseline.json")
                baselinePath.set(baseline.asFile.path)
                baselineExplicitlyConfigured.set($explicitMissingBaseline)
                baselineFiles.from(baseline)
            }

            tasks.register<UpdateDependencyCycleBaselineTask>("updateBaseline") {
                excludeGeneratedClasses.set(true)
                classDirs.add(layout.projectDirectory.dir("classes"))
                baselineFile.set(layout.projectDirectory.file("baseline.json"))
            }
            """.trimIndent()
        )
        return projectDir
    }

    private fun runner(projectDir: java.io.File, task: String, vararg extraArgs: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(projectDir)
            .withArguments(listOf(task, "--stacktrace") + extraArgs)

    private fun pluginClasspath(): List<String> {
        val resource = javaClass.classLoader.getResourceAsStream("plugin-under-test-metadata.properties")
        if (resource != null) {
            val properties = java.util.Properties()
            resource.use { properties.load(it) }
            val raw = properties.getProperty("implementation-classpath")
            if (!raw.isNullOrBlank()) {
                return raw.split(java.io.File.pathSeparator).filter { it.isNotBlank() }
            }
        }
        return System.getProperty("java.class.path").split(java.io.File.pathSeparator)
    }

    private fun writeClass(projectDir: java.io.File, internalName: String, vararg targets: String) {
        val bytes = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
            targets.forEachIndexed { index, target ->
                writer.visitField(
                    Opcodes.ACC_PRIVATE,
                    "target$index",
                    "L$target;",
                    null,
                    null,
                ).visitEnd()
            }
            writer.visitEnd()
            writer.toByteArray()
        }
        val file = projectDir.resolve("classes/$internalName.class")
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
    }

    private fun writeIntentClass(
        projectDir: java.io.File,
        internalName: String,
        vararg intentTargets: String,
    ) {
        val bytes = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
            intentTargets.forEachIndexed { index, target ->
                val method = writer.visitMethod(
                    Opcodes.ACC_PUBLIC,
                    "launch$index",
                    "(Landroid/content/Context;)V",
                    null,
                    null,
                )
                method.visitCode()
                method.visitTypeInsn(Opcodes.NEW, "android/content/Intent")
                method.visitInsn(Opcodes.DUP)
                method.visitVarInsn(Opcodes.ALOAD, 1)
                method.visitLdcInsn(org.objectweb.asm.Type.getObjectType(target))
                method.visitMethodInsn(
                    Opcodes.INVOKESPECIAL,
                    "android/content/Intent",
                    "<init>",
                    "(Landroid/content/Context;Ljava/lang/Class;)V",
                    false,
                )
                method.visitInsn(Opcodes.POP)
                method.visitInsn(Opcodes.RETURN)
                method.visitMaxs(4, 2)
                method.visitEnd()
            }
            writer.visitEnd()
            writer.toByteArray()
        }
        val file = projectDir.resolve("classes/$internalName.class")
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
    }
}
