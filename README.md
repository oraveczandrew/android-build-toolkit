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
plugins {
    id("hu.oandras.buildtoolkit.dependencycycles")
}
```

Run `checkDependencyCycles` to check the module (fails on class-level cycles not covered by the baseline) and `updateDependencyCycleBaseline` to accept the current cycles into `config/dependency-cycles.json`. Per-variant tasks such as `checkDebugDependencyCycles` and `updateDebugDependencyCycleBaseline` are also registered.

See [docs/DEPENDENCY_CYCLE_CHECK.md](docs/DEPENDENCY_CYCLE_CHECK.md) for configuration, tasks, report format and details.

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
