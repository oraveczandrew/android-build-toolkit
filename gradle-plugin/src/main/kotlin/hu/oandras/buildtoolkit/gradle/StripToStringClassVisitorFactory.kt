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

import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

private const val STRIP_TO_STRING_ANNOTATION: String =
    "hu.oandras.buildtoolkit.annotations.StripToStringInRelease"
private const val STRIP_TO_STRING_ANNOTATION_DESCRIPTOR: String =
    "Lhu/oandras/buildtoolkit/annotations/StripToStringInRelease;"

interface StripToStringParameters : InstrumentationParameters {
    @get:Input
    val stripToString: Property<Boolean>
}

abstract class StripToStringClassVisitorFactory :
    AsmClassVisitorFactory<StripToStringParameters> {

    override fun createClassVisitor(
        classContext: ClassContext,
        nextClassVisitor: ClassVisitor,
    ): ClassVisitor {
        return StripToStringClassVisitor(
            nextClassVisitor = nextClassVisitor,
            stripToString = parameters.get().stripToString.get(),
        )
    }

    override fun isInstrumentable(classData: ClassData): Boolean {
        return STRIP_TO_STRING_ANNOTATION in classData.classAnnotations
    }
}

internal class StripToStringClassVisitor(
    nextClassVisitor: ClassVisitor,
    private val stripToString: Boolean = true,
) : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {

    override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
        if (descriptor == STRIP_TO_STRING_ANNOTATION_DESCRIPTOR) {
            return null
        }
        return super.visitAnnotation(descriptor, visible)
    }

    override fun visitMethod(
        access: Int,
        name: String,
        descriptor: String,
        signature: String?,
        exceptions: Array<out String>?,
    ): MethodVisitor? {
        if (stripToString && name == "toString" && descriptor == "()Ljava/lang/String;") {
            return null
        }
        return super.visitMethod(access, name, descriptor, signature, exceptions)
    }
}
