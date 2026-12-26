# android-build-toolkit

Reusable Android build optimizations and bytecode transforms.

## Modules

- `annotations` – marker annotations consumed by Android application/library code.
- `gradle-plugin` – Android Gradle Plugin extension that applies the bytecode transforms.

## `@StripToStringInRelease`

Annotate a class to remove its declared `toString()` method from non-debug variants.

```kotlin
@StripToStringInRelease
value class MyValue(val id: Int, val name: String)
```

- Debug variants keep the method, so Kotlin-generated `toString()` on value/data classes is available for debugging.
- Non-debug variants (release, beta, alpha, benchmark) have the method removed, so `Any.toString()` is used and the generated string code is gone.
- The marker annotation itself is removed from every variant by the transform, so it is not needed at runtime. Add the `annotations` artifact as `compileOnly`.

The transform runs through Android Gradle Plugin's instrumentation API (`InstrumentationScope.ALL`, so dependency classes are covered too). It uses AGP's cacheable ASM instrumentation task, and the Gradle build cache is enabled in `gradle.properties`.

## Dependency-cycle check (opt-in)

Apply the separate plugin id to an Android module to detect cyclic class/package dependencies in its compiled project classes:

```kotlin
import hu.oandras.buildtoolkit.gradle.dependencycycles.DependencyCycleMode

plugins {
    id("hu.oandras.buildtoolkit")
    id("hu.oandras.buildtoolkit.dependencycycles")
}

dependencyCycles {
    // Report filter only: BOTH (default), PACKAGE, or CLASS. Baseline checks always use class cycles.
    mode.set(DependencyCycleMode.BOTH)
    // Accepted class-level cycles. Defaults to config/dependency-cycles.json when it exists;
    // updateDependencyCycleBaseline writes there when baseline is not configured explicitly.
    baseline.set(layout.projectDirectory.file("config/dependency-cycles.json"))
    failOnCycle.set(true)
    reportDir.set(layout.buildDirectory.dir("reports/dependency-cycles"))
    // Tasks are opt-in by default; set true to attach checkDependencyCycles to check
    attachToCheck.set(false)
    includePackages.set(emptyList())
    excludePackages.set(emptyList())
    // Excludes R/R$*, BuildConfig/BuildConfig$* and databinding generated classes (default true)
    excludeGeneratedClasses.set(true)
    // Report explicit new Intent(Context, Class) references and cross-package candidates (default true)
    reportExplicitIntentReferences.set(true)
    // Optional variant filter for the aggregate tasks
    enabledVariants.set(emptySet())
    // Max edges per cycle in report.txt (0 = unlimited); cycles.json always has all edges
    maxEdgesPerCycle.set(1000)
}
```

Tasks (per variant, plus aggregate):

- `checkDebugDependencyCycles` / `checkDependencyCycles` – checks project class bytecode for cycles and writes `report.txt` (and optionally `cycles.json`) under the report directory. Fails when a class-level cycle is not covered by the baseline.
- `updateDebugDependencyCycleBaseline` / `updateDependencyCycleBaseline` – regenerates the baseline file from the current class graph. The aggregate task updates from the primary variant: `debug` when present, otherwise the first enabled variant.
- Wire it manually if desired: `tasks.named("check") { dependsOn(tasks.named("checkDependencyCycles")) }`.

Notes:

- `mode=PACKAGE`/`CLASS` only filters the rendered report; cycle detection, baseline matching and failure decisions always use class-level cycles.
- `R`, `R$*`, `BuildConfig`, `BuildConfig$*` and `databinding` package classes are excluded by default (before graph construction, so nested generated classes cannot affect package cycles or counts); disable with `excludeGeneratedClasses.set(false)` or use `includePackages`/`excludePackages` for project-specific generated code (for example navigation directions or custom generators outside these patterns). Package cycles/SCCs are always derived from the filtered class graph.
- `reportExplicitIntentReferences` (default `true`) adds a report-only diagnostic for explicit `new Intent(Context, Class)` bytecode patterns (`Intent.<init>(Context, Class)`). It records project-class source/target references, marks cross-package edges as candidates for string-based intents, and does not transform or rewrite bytecode. Disable it with `reportExplicitIntentReferences.set(false)`. In `report.txt` the section is `# explicit intent references` with `source -> target cross_package=true|false` lines plus summary counts; `cycles.json` includes `explicitIntentReferenceCount`, `crossPackageIntentReferenceCount` and an `explicitIntentReferences` array of objects with `source`, `target`, `sourcePackage`, `targetPackage` and `crossPackage`.
- With empty `enabledVariants`, `checkDependencyCycles` depends on every variant and therefore compiles all of them. On multi-variant apps configure CI with the variants to check, for example `enabledVariants.set(setOf("debug"))`; per-variant tasks remain available.
- A configured baseline file that does not exist fails with a clear message; an absent default `config/dependency-cycles.json` means strict mode (every cycle is new). Run `updateDependencyCycleBaseline` to create it.
- The text report includes a `# baseline diff` section for removed/shrunk cycles and truncates long edge lists at `maxEdgesPerCycle`; `cycles.json` keeps full edges and removed/stale cycle node lists.

The analysis is bytecode-based (ASM), covers only the module's own compiled classes (external/JDK/Android types are ignored), and is cacheable/configuration-cache compatible. The baseline format is stable, sorted JSON keyed by class names; package cycles are report-only. The explicit-intent diagnostic is heuristic and report-only: it recognizes the standard `new Intent(context, SomeActivity::class.java)` / `new Intent(context, SomeActivity.class)` bytecode shape and ignores targets outside the module's project classes.

## Build and test

```bash
./gradlew build
```

## Publishing

Releases are intended to be served through JitPack from GitHub tags/releases:

```kotlin
// buildscript classpath
classpath("com.github.oraveczandrew.android-build-toolkit:gradle-plugin:<tag>")

// annotation usage in app/library modules
compileOnly("com.github.oraveczandrew.android-build-toolkit:annotations:<tag>")
```

Then apply the plugin in the Android module:

```kotlin
plugins {
    id("hu.oandras.buildtoolkit")
}
```

## License

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).
