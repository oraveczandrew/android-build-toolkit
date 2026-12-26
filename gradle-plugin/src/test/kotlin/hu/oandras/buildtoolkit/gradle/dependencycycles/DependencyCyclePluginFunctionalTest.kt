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

import com.android.build.api.variant.AndroidComponentsExtension
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.jar.JarFile

class DependencyCyclePluginFunctionalTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `plugin applies to Android library and wires variant lifecycle tasks`() {
        val compileSdk = installedAndroidCompileSdk()
        assumeTrue("Android SDK platform is not available", compileSdk != null)
        val projectDir = createAndroidProject(compileSdk!!)
        writeJavaSource(
            projectDir,
            "p/A.java",
            """
            package p;
            public class A { B b; }
            """.trimIndent(),
        )
        writeJavaSource(
            projectDir,
            "p/B.java",
            """
            package p;
            public class B { A a; }
            """.trimIndent(),
        )

        val dryRun = runner(projectDir, "check", "--dry-run").build()
        assertTrue(dryRun.output, dryRun.output.contains(":checkDependencyCycles"))
        assertTrue(dryRun.output, dryRun.output.contains(":checkDebugDependencyCycles"))
        assertFalse(dryRun.output, dryRun.output.contains(":checkReleaseDependencyCycles"))

        val update = runner(projectDir, "updateDependencyCycleBaseline", "printCycleTasks").build()
        assertEquals(
            TaskOutcome.SUCCESS,
            update.task(":updateDebugDependencyCycleBaseline")?.outcome,
        )
        assertNull(update.task(":updateReleaseDependencyCycleBaseline"))
        val taskNames = update.output.lineSequence()
            .first { it.startsWith("CYCLE_TASKS=") }
            .removePrefix("CYCLE_TASKS=")
            .split(",")
            .toSet()
        assertEquals(
            setOf(
                "checkDependencyCycles",
                "checkDebugDependencyCycles",
                "checkReleaseDependencyCycles",
                "updateDependencyCycleBaseline",
                "updateDebugDependencyCycleBaseline",
                "updateReleaseDependencyCycleBaseline",
            ),
            taskNames,
        )

        val baselineFile = projectDir.resolve("config/dependency-cycles.json")
        assertTrue(baselineFile.isFile)
        val baseline = CycleBaseline.parse(baselineFile.readText())
        assertEquals(listOf(listOf("p.A", "p.B")), baseline.cycles)

        val firstCheck = runner(
            projectDir,
            "checkDependencyCycles",
            "--configuration-cache",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, firstCheck.task(":checkDebugDependencyCycles")?.outcome)
        assertNull(firstCheck.task(":checkReleaseDependencyCycles"))
        val reportDir = projectDir.resolve("build/reports/dependency-cycles")
        val report = reportDir.resolve("report.txt").readText()
        assertTrue(report, report.contains("variant=debug"))
        assertTrue(report, report.contains("status=accepted"))
        assertTrue(reportDir.resolve("cycles.json").isFile)

        val secondCheck = runner(
            projectDir,
            "checkDependencyCycles",
            "--configuration-cache",
        ).build()
        val secondOutcome = secondCheck.task(":checkDebugDependencyCycles")?.outcome
        assertTrue(
            "Unexpected outcome: $secondOutcome",
            secondOutcome == TaskOutcome.SUCCESS || secondOutcome == TaskOutcome.UP_TO_DATE,
        )
        assertTrue(secondCheck.output, secondCheck.output.contains("Reusing configuration cache"))
    }

    private fun createAndroidProject(compileSdk: Int): File {
        val projectDir = temporaryFolder.newFolder()
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    maven {
                        url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
                    }
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositories {
                    maven {
                        url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
                    }
                    google()
                    mavenCentral()
                }
            }
            rootProject.name = "fixture"
            """.trimIndent()
        )
        val classpathEntries = pluginClasspath().joinToString(",\n        ") {
            "\"${it.replace("\\", "\\\\")}\""
        }
        projectDir.resolve("build.gradle.kts").writeText(
            """
            buildscript {
                repositories {
                    maven {
                        url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
                    }
                    google()
                    mavenCentral()
                }
                dependencies {
                    classpath("com.android.tools.build:gradle:${agpVersion()}")
                    classpath(files(
        $classpathEntries
                    ))
                }
            }

            apply(plugin = "com.android.library")
            apply(plugin = "hu.oandras.buildtoolkit.dependencycycles")

            extensions.configure<com.android.build.api.dsl.LibraryExtension> {
                namespace = "fixture"
                compileSdk = $compileSdk
            }

            extensions.configure<hu.oandras.buildtoolkit.gradle.dependencycycles.DependencyCycleExtension> {
                attachToCheck.set(true)
                enabledVariants.set(setOf("debug"))
            }

            val cycleTaskNames = provider {
                project.tasks.names
                    .filter { it.contains("DependencyCycle") }
                    .sorted()
                    .joinToString(",")
            }
            tasks.register("printCycleTasks") {
                doLast {
                    println("CYCLE_TASKS=" + cycleTaskNames.get())
                }
            }
            """.trimIndent()
        )
        return projectDir
    }

    private fun writeJavaSource(projectDir: File, relativePath: String, source: String) {
        val file = projectDir.resolve("src/main/java/$relativePath")
        file.parentFile?.mkdirs()
        file.writeText(source + "\n")
    }

    private fun runner(projectDir: File, vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(projectDir)
            .withArguments(listOf("--stacktrace", "--console=plain") + arguments)

    private fun pluginClasspath(): List<String> {
        val resource = javaClass.classLoader.getResourceAsStream("plugin-under-test-metadata.properties")
        if (resource != null) {
            val properties = java.util.Properties()
            resource.use { properties.load(it) }
            val raw = properties.getProperty("implementation-classpath")
            if (!raw.isNullOrBlank()) {
                return raw.split(File.pathSeparator).filter { it.isNotBlank() }
            }
        }
        return System.getProperty("java.class.path").split(File.pathSeparator)
    }

    private fun agpVersion(): String {
        val location = AndroidComponentsExtension::class.java
            .protectionDomain.codeSource.location.toURI()
        val jar = File(location)
        if (jar.isFile) {
            JarFile(jar).use { jarFile ->
                jarFile.manifest?.mainAttributes?.getValue("Plugin-Version")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
            }
        }
        val versionDir = jar.parentFile?.name
        if (!versionDir.isNullOrBlank()) return versionDir
        error("Unable to determine AGP version from $location")
    }

    private fun installedAndroidCompileSdk(): Int? {
        val sdkRoot = System.getenv("ANDROID_HOME")
            ?: System.getenv("ANDROID_SDK_ROOT")
            ?: File(System.getProperty("user.home"), "Library/Android/sdk").absolutePath
        val platforms = File(sdkRoot, "platforms")
        if (!platforms.isDirectory) return null
        fun isInstalled(dirName: String): Boolean = File(platforms, "$dirName/android.jar").isFile
        for (api in listOf(37, 36, 35)) {
            if (isInstalled("android-$api") || isInstalled("android-$api.0")) return api
        }
        return platforms.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, "android.jar").isFile }
            .mapNotNull { it.name.toAndroidApiLevel() }
            .maxOrNull()
    }

    private fun String.toAndroidApiLevel(): Int? {
        if (!startsWith("android-")) return null
        val version = removePrefix("android-")
        if ('.' in version) return null
        return version.toIntOrNull()
    }
}
