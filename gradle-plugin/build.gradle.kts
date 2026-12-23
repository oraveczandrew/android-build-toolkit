import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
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
    }
}

dependencies {
    compileOnly("com.android.tools.build:gradle-api:9.5.3")
    implementation("org.ow2.asm:asm:9.11.1")

    testImplementation(project(":annotations"))
    testImplementation("junit:junit:4.13.2")
}

gradlePlugin {
    plugins {
        create("buildToolkit") {
            id = "hu.oandras.buildtoolkit"
            implementationClass = "hu.oandras.buildtoolkit.gradle.BuildToolkitPlugin"
        }
    }
}
