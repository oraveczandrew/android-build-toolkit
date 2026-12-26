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

import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ConstantDynamic
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.RecordComponentVisitor
import org.objectweb.asm.Type
import org.objectweb.asm.TypePath
import org.objectweb.asm.signature.SignatureReader
import org.objectweb.asm.signature.SignatureVisitor
import java.io.File
import java.io.InputStream
import java.util.SortedSet
import java.util.TreeMap
import java.util.TreeSet
import java.util.jar.JarFile

/**
 * Result of class-bytecode analysis: the collapsed class dependency graph plus report-only
 * explicit `Intent(Context, Class)` class references (collapsed to the same outer/top-level nodes).
 */
class ClassGraphAnalysis(
    @JvmField
    val graph: DependencyGraph,
    @JvmField
    val explicitIntentReferences: Map<String, SortedSet<String>>,
)

/**
 * Builds a class-level dependency graph from compiled JVM class files. References to types outside
 * the analysed class set (JDK, Android framework, external libraries) are ignored. Inner/lambda
 * classes are collapsed into their outer/top-level class node.
 */
class ClassDependencyGraphBuilder {

    fun build(classFiles: List<ByteArray>): DependencyGraph = analyze(classFiles).graph

    fun analyze(
        classFiles: List<ByteArray>,
        excludeClass: (String) -> Boolean = { false },
    ): ClassGraphAnalysis {
        val parsed = ArrayList<ClassInfo>(classFiles.size)
        for (bytes in classFiles) {
            val info = parseClass(bytes) ?: continue
            if (!excludeClass(info.internalName.replace('/', '.'))) {
                parsed.add(info)
            }
        }
        return buildAnalysis(parsed)
    }

    fun buildFromPaths(
        classDirectories: Iterable<File>,
        classJars: Iterable<File>,
        excludeClass: (String) -> Boolean = { false },
    ): DependencyGraph = analyzeFromPaths(classDirectories, classJars, excludeClass).graph

    fun analyzeFromPaths(
        classDirectories: Iterable<File>,
        classJars: Iterable<File>,
        excludeClass: (String) -> Boolean = { false },
    ): ClassGraphAnalysis {
        val parsed = ArrayList<ClassInfo>()
        fun accept(info: ClassInfo?) {
            if (info != null && !excludeClass(info.internalName.replace('/', '.'))) {
                parsed.add(info)
            }
        }
        for (directory in classDirectories) {
            if (!directory.isDirectory) continue
            directory.walkTopDown().forEach { file ->
                if (file.isFile && file.name.endsWith(".class")) {
                    file.inputStream().use { input ->
                        accept(parseClass(input))
                    }
                }
            }
        }
        for (jar in classJars) {
            if (!jar.isFile) continue
            JarFile(jar).use { jarFile ->
                val entries = jarFile.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".class")) {
                        jarFile.getInputStream(entry).use { input ->
                            accept(parseClass(input))
                        }
                    }
                }
            }
        }
        return buildAnalysis(parsed)
    }

    private fun buildAnalysis(parsed: List<ClassInfo>): ClassGraphAnalysis {
        if (parsed.isEmpty()) {
            return ClassGraphAnalysis(
                graph = DependencyGraph.fromSortedAdjacency(TreeMap()),
                explicitIntentReferences = TreeMap(),
            )
        }

        val classNames = HashSet<String>(parsed.size * 2)
        for (info in parsed) {
            classNames.add(info.internalName)
        }

        val rawOuter = HashMap<String, String>(parsed.size * 2)
        for ((val internalName, val outer = outerName) in parsed) {
            if (outer != null) {
                rawOuter[internalName] = outer
            }
        }

        val nodeNameCache = HashMap<String, String>(classNames.size * 2)
        val maxSteps = classNames.size + 1
        fun resolveNodeName(internalName: String): String {
            nodeNameCache[internalName]?.let { return it }
            var current = internalName
            var steps = 0
            while (steps++ < maxSteps) {
                val outer = rawOuter[current] ?: break
                if (outer == current || outer !in classNames) break
                current = outer
            }
            val dotted = current.replace('/', '.')
            nodeNameCache[internalName] = dotted
            return dotted
        }

        val nodeNames = HashSet<String>(parsed.size * 2)
        for (info in parsed) {
            nodeNames.add(resolveNodeName(info.internalName))
        }

        val edges = TreeMap<String, TreeSet<String>>()
        for (node in nodeNames) {
            edges[node] = TreeSet()
        }
        val intentReferences = TreeMap<String, TreeSet<String>>()
        for ((val internalName, val references) in parsed) {
            val sourceNode = resolveNodeName(internalName)
            val sourceEdges = edges.getOrPut(sourceNode) { TreeSet() }
            for (reference in references) {
                if (reference !in classNames) continue
                val targetNode = resolveNodeName(reference)
                if (targetNode != sourceNode) {
                    sourceEdges.add(targetNode)
                }
            }
        }
        for ((val internalName, val intents = intentTargets) in parsed) {
            if (intents.isEmpty()) continue
            val sourceNode = resolveNodeName(internalName)
            for (intentTarget in intents) {
                if (intentTarget !in classNames) continue
                val targetNode = resolveNodeName(intentTarget)
                if (targetNode != sourceNode) {
                    intentReferences.getOrPut(sourceNode) { TreeSet() }.add(targetNode)
                }
            }
        }
        return ClassGraphAnalysis(
            graph = DependencyGraph.fromSortedAdjacency(edges),
            explicitIntentReferences = intentReferences,
        )
    }

    private fun parseClass(bytes: ByteArray): ClassInfo? {
        val reader = try {
            ClassReader(bytes)
        } catch (_: Exception) {
            return null
        }
        return parseReader(reader)
    }

    private fun parseClass(input: InputStream): ClassInfo? {
        val reader = try {
            ClassReader(input)
        } catch (_: Exception) {
            return null
        }
        return parseReader(reader)
    }

    private fun parseReader(reader: ClassReader): ClassInfo? {
        if (reader.className == "module-info" || reader.className.endsWith("/package-info")) {
            return null
        }
        val collector = ReferenceCollector()
        reader.accept(collector, 0)
        return ClassInfo(
            internalName = collector.internalName,
            outerName = collector.outerName,
            references = collector.references,
            intentTargets = collector.intentTargets,
        )
    }

    private data class ClassInfo(
        @JvmField
        val internalName: String,
        @JvmField
        val outerName: String?,
        @JvmField
        val references: Set<String>,
        @JvmField
        val intentTargets: Set<String>,
    )

    private class ReferenceCollector : ClassVisitor(Opcodes.ASM9) {
        var internalName: String = ""
            private set
        var outerName: String? = null
            private set
        @JvmField
        val references = HashSet<String>()
        @JvmField
        val intentTargets = HashSet<String>()

        private fun addInternalName(name: String?) {
            if (!name.isNullOrEmpty()) {
                if (name[0] == '[') {
                    addDescriptor(name)
                } else {
                    references.add(name)
                }
            }
        }

        private fun addDescriptor(descriptor: String?) {
            if (descriptor.isNullOrEmpty()) return
            var index = 0
            val length = descriptor.length
            while (index < length) {
                if (descriptor[index] == 'L') {
                    val start = index + 1
                    val end = descriptor.indexOf(';', start)
                    if (end < 0) return
                    if (end > start) {
                        references.add(descriptor.substring(start, end))
                    }
                    index = end + 1
                } else {
                    index++
                }
            }
        }

        private fun addSignature(signature: String?) {
            if (signature.isNullOrEmpty()) return
            try {
                SignatureReader(signature).accept(signatureVisitor)
            } catch (_: Exception) {
                // ignore malformed signatures
            }
        }

        private fun addConstant(value: Any?) {
            when (value) {
                is Type -> addDescriptor(value.descriptor)
                is Handle -> {
                    addInternalName(value.owner)
                    addDescriptor(value.desc)
                }
                is ConstantDynamic -> {
                    addConstant(value.bootstrapMethod)
                    addDescriptor(value.descriptor)
                    for (i in 0 until value.bootstrapMethodArgumentCount) {
                        addConstant(value.getBootstrapMethodArgument(i))
                    }
                }
            }
        }

        private val annotationVisitor: AnnotationVisitor = object : AnnotationVisitor(Opcodes.ASM9) {
            override fun visit(name: String?, value: Any?) {
                addConstant(value)
            }

            override fun visitEnum(name: String?, descriptor: String?, value: String?) {
                addDescriptor(descriptor)
            }

            override fun visitAnnotation(name: String?, descriptor: String?): AnnotationVisitor {
                addDescriptor(descriptor)
                return this
            }

            override fun visitArray(name: String?): AnnotationVisitor = this
        }

        private val signatureClassStack = ArrayDeque<String>()

        private val signatureVisitor: SignatureVisitor = object : SignatureVisitor(Opcodes.ASM9) {
            override fun visitClassType(name: String) {
                addInternalName(name)
                signatureClassStack.addLast(name)
            }

            override fun visitInnerClassType(name: String) {
                val outer = signatureClassStack.removeLastOrNull() ?: return
                val fullName = "$outer$$name"
                signatureClassStack.addLast(fullName)
                addInternalName(fullName)
            }

            override fun visitEnd() {
                signatureClassStack.removeLastOrNull()
            }
        }

        private val fieldVisitor: FieldVisitor = object : FieldVisitor(Opcodes.ASM9) {
            override fun visitAnnotation(descriptor: String?, visible: Boolean): AnnotationVisitor {
                addDescriptor(descriptor)
                return annotationVisitor
            }

            override fun visitTypeAnnotation(
                typeRef: Int,
                typePath: TypePath?,
                descriptor: String?,
                visible: Boolean,
            ): AnnotationVisitor {
                addDescriptor(descriptor)
                return annotationVisitor
            }
        }

        private fun createMethodVisitor(): MethodVisitor {
            var lastClassLiteral: String? = null
            return object : MethodVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(descriptor: String?, visible: Boolean): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }

                override fun visitTypeAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    descriptor: String?,
                    visible: Boolean,
                ): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }

                override fun visitParameterAnnotation(
                    parameter: Int,
                    descriptor: String?,
                    visible: Boolean,
                ): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }

                override fun visitAnnotationDefault(): AnnotationVisitor = annotationVisitor

                override fun visitTypeInsn(opcode: Int, type: String) {
                    addInternalName(type)
                }

                override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) {
                    addInternalName(owner)
                    addDescriptor(descriptor)
                }

                override fun visitMethodInsn(
                    opcode: Int,
                    owner: String,
                    name: String,
                    descriptor: String,
                    isInterface: Boolean,
                ) {
                    addInternalName(owner)
                    addDescriptor(descriptor)
                    if (owner == "android/content/Intent" &&
                        name == "<init>" &&
                        descriptor == "(Landroid/content/Context;Ljava/lang/Class;)V"
                    ) {
                        val target = lastClassLiteral
                        if (target != null) {
                            intentTargets.add(target)
                        }
                    }
                    lastClassLiteral = null
                }

                override fun visitInvokeDynamicInsn(
                    name: String,
                    descriptor: String,
                    bootstrapMethodHandle: Handle,
                    vararg bootstrapMethodArguments: Any,
                ) {
                    addDescriptor(descriptor)
                    addConstant(bootstrapMethodHandle)
                    bootstrapMethodArguments.forEach { addConstant(it) }
                    lastClassLiteral = null
                }

                override fun visitLdcInsn(value: Any) {
                    addConstant(value)
                    if (value is Type && value.sort == Type.OBJECT) {
                        lastClassLiteral = value.internalName
                    }
                }

                override fun visitMultiANewArrayInsn(descriptor: String, numDimensions: Int) {
                    addDescriptor(descriptor)
                }

                override fun visitTryCatchBlock(start: Label, end: Label, handler: Label, type: String?) {
                    addInternalName(type)
                }

                override fun visitLocalVariable(
                    name: String,
                    descriptor: String,
                    signature: String?,
                    start: Label,
                    end: Label,
                    index: Int,
                ) {
                    addDescriptor(descriptor)
                    addSignature(signature)
                }

                override fun visitInsnAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    descriptor: String?,
                    visible: Boolean,
                ): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }

                override fun visitTryCatchAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    descriptor: String?,
                    visible: Boolean,
                ): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }

                override fun visitLocalVariableAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    start: Array<out Label>,
                    end: Array<out Label>,
                    index: IntArray,
                    descriptor: String?,
                    visible: Boolean,
                ): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }
            }
        }

        private val recordComponentVisitor: RecordComponentVisitor =
            object : RecordComponentVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(descriptor: String?, visible: Boolean): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }

                override fun visitTypeAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    descriptor: String?,
                    visible: Boolean,
                ): AnnotationVisitor {
                    addDescriptor(descriptor)
                    return annotationVisitor
                }
            }

        override fun visit(
            version: Int,
            access: Int,
            name: String,
            signature: String?,
            superName: String?,
            interfaces: Array<out String>?,
        ) {
            internalName = name
            addInternalName(superName)
            interfaces?.forEach { addInternalName(it) }
            addSignature(signature)
        }

        override fun visitOuterClass(owner: String?, name: String?, descriptor: String?) {
            if (outerName == null) outerName = owner
            addDescriptor(descriptor)
        }

        override fun visitNestHost(nestHost: String?) {
            if (outerName == null) outerName = nestHost
        }

        override fun visitInnerClass(
            name: String?,
            outerName: String?,
            innerName: String?,
            access: Int,
        ) {
            if (name == internalName && outerName != null && this.outerName == null) {
                this.outerName = outerName
            }
        }

        override fun visitAnnotation(descriptor: String?, visible: Boolean): AnnotationVisitor {
            addDescriptor(descriptor)
            return annotationVisitor
        }

        override fun visitTypeAnnotation(
            typeRef: Int,
            typePath: TypePath?,
            descriptor: String?,
            visible: Boolean,
        ): AnnotationVisitor {
            addDescriptor(descriptor)
            return annotationVisitor
        }

        override fun visitField(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            value: Any?,
        ): FieldVisitor {
            addDescriptor(descriptor)
            addSignature(signature)
            addConstant(value)
            return fieldVisitor
        }

        override fun visitMethod(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            exceptions: Array<out String>?,
        ): MethodVisitor {
            addDescriptor(descriptor)
            addSignature(signature)
            exceptions?.forEach { addInternalName(it) }
            return createMethodVisitor()
        }

        override fun visitRecordComponent(
            name: String,
            descriptor: String,
            signature: String?,
        ): RecordComponentVisitor {
            addDescriptor(descriptor)
            addSignature(signature)
            return recordComponentVisitor
        }
    }
}
