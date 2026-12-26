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

package hu.oandras.buildtoolkit.gradle

import com.android.build.api.instrumentation.InstrumentationScope
import com.android.build.api.variant.AndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

@Suppress("unused")
class BuildToolkitPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val androidComponents = project.extensions.findByType(AndroidComponentsExtension::class.java)
            ?: throw IllegalStateException(
                "The 'hu.oandras.buildtoolkit' plugin requires an Android application or library module."
            )

        androidComponents.onVariants { variant ->
            val stripToString = variant.buildType != "debug"
            variant.instrumentation.transformClassesWith(
                StripToStringClassVisitorFactory::class.java,
                InstrumentationScope.ALL
            ) { parameters ->
                parameters.stripToString.set(stripToString)
            }
        }
    }
}
