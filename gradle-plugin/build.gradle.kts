import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-gradle-plugin`
    `maven-publish`
}

group = "hu.oandras.buildtoolkit"
version = providers.gradleProperty("version").orElse("0.1.0").get()

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xfull-value-classes")
        freeCompilerArgs.add("-Xcompanion-blocks")
    }
}

dependencies {
    compileOnly(libs.agp.gradle.api)
    implementation(libs.asm)

    testImplementation(project(":annotations"))
    testImplementation(libs.junit)
    testImplementation(libs.agp.gradle.api)
    testImplementation(gradleTestKit())
}

gradlePlugin {
    plugins {
        create("buildToolkit") {
            id = "hu.oandras.buildtoolkit"
            implementationClass = "hu.oandras.buildtoolkit.gradle.BuildToolkitPlugin"
        }
        create("dependencyCycles") {
            id = "hu.oandras.buildtoolkit.dependencycycles"
            implementationClass = "hu.oandras.buildtoolkit.gradle.dependencycycles.DependencyCyclePlugin"
        }
    }
}

tasks.test {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
