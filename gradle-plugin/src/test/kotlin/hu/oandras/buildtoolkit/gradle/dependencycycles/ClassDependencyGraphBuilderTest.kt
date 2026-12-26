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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.ConstantDynamic
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class ClassDependencyGraphBuilderTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `collects superclass interface field method annotation and body references`() {
        val bytes = listOf(
            simpleClass("p/Base"),
            simpleClass("p/Iface"),
            simpleClass("p/FieldType"),
            simpleClass("p/Arg"),
            simpleClass("p/Ret"),
            simpleClass("p/Ann"),
            simpleClass("p/Body"),
            simpleClass("p/MethodOwner"),
            simpleClass("p/FieldOwner"),
            simpleClass("p/Const"),
            simpleClass("ext/External"),
            richClass("p/Subject"),
        )
        val graph = ClassDependencyGraphBuilder().build(bytes)
        val edges = graph.adjacency.getValue("p.Subject")
        assertEquals(
            setOf(
                "p.Base",
                "p.Iface",
                "p.FieldType",
                "p.Arg",
                "p.Ret",
                "p.Ann",
                "p.Body",
                "p.MethodOwner",
                "p.FieldOwner",
                "p.Const",
            ),
            edges,
        )
    }

    @Test
    fun `external types are ignored`() {
        val graph = ClassDependencyGraphBuilder().build(
            listOf(simpleClass("p/A"), externalReferenceClass("p/A"))
        )
        assertEquals(emptySet<String>(), graph.adjacency.getValue("p.A"))
    }

    @Test
    fun `inner classes are collapsed into outer class nodes`() {
        val outer = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Outer", null, "java/lang/Object", null)
            writer.visitNestHost("p/Outer")
            writer.visitInnerClass($$"p/Outer$Inner", "p/Outer", "Inner", Opcodes.ACC_STATIC)
            writer.visitEnd()
            writer.toByteArray()
        }
        val inner = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, $$"p/Outer$Inner", null, "java/lang/Object", null)
            writer.visitNestHost("p/Outer")
            writer.visitInnerClass($$"p/Outer$Inner", "p/Outer", "Inner", Opcodes.ACC_STATIC)
            writer.visitField(Opcodes.ACC_PRIVATE, "target", "Lp/Target;", null, null).visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val bytes = listOf(outer, inner, simpleClass("p/Target"))
        val graph = ClassDependencyGraphBuilder().build(bytes)
        assertTrue("p.Outer" in graph.nodes)
        assertTrue($$"p.Outer$Inner" !in graph.nodes)
        assertTrue("p.Target" in graph.adjacency.getValue("p.Outer"))
    }

    @Test
    fun `self references are not edges`() {
        val self = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Loop", null, "java/lang/Object", null)
            val method = writer.visitMethod(
                Opcodes.ACC_PUBLIC,
                "self",
                "()Lp/Loop;",
                null,
                null,
            )
            method.visitCode()
            method.visitTypeInsn(Opcodes.NEW, "p/Loop")
            method.visitInsn(Opcodes.POP)
            method.visitInsn(Opcodes.ACONST_NULL)
            method.visitInsn(Opcodes.ARETURN)
            method.visitMaxs(1, 1)
            method.visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val graph = ClassDependencyGraphBuilder().build(listOf(self))
        assertTrue(graph.adjacency.getValue("p.Loop").isEmpty())
    }

    @Test
    fun `generic signatures contribute references`() {
        val generic = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Generic", null, "java/lang/Object", null)
            writer.visitField(
                Opcodes.ACC_PRIVATE,
                "list",
                "Ljava/util/List;",
                "Ljava/util/List<Lp/GenericItem;>;",
                null,
            ).visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val graph = ClassDependencyGraphBuilder().build(listOf(generic, simpleClass("p/GenericItem")))
        assertEquals(setOf("p.GenericItem"), graph.adjacency.getValue("p.Generic"))
    }


    @Test
    fun `collects invokedynamic bootstrap and annotation value references`() {
        val subject = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Subject", null, "java/lang/Object", null)
            val annotation = writer.visitAnnotation("Lp/Ann;", true)
            val array = annotation.visitArray("types")
            array.visit(null, Type.getObjectType("p/AnnValue"))
            array.visitEnd()
            annotation.visitEnum("kind", "Lp/AnnEnum;", "A")
            annotation.visitEnd()

            val method = writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null)
            method.visitAnnotation("Lp/MethodAnn;", false).visitEnd()
            method.visitCode()
            val bootstrap = Handle(
                Opcodes.H_INVOKESTATIC,
                "p/Bootstrap",
                "bsm",
                "()Ljava/lang/Object;",
                false,
            )
            method.visitInvokeDynamicInsn(
                "call",
                "()V",
                bootstrap,
                Type.getObjectType("p/IndyArg"),
                Handle(Opcodes.H_INVOKESTATIC, "p/BootstrapTarget", "target", "()V", false),
            )
            method.visitInsn(Opcodes.RETURN)
            method.visitMaxs(0, 1)
            method.visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val bytes = listOf(subject) + listOf(
            "p/Ann", "p/AnnValue", "p/AnnEnum", "p/MethodAnn",
            "p/Bootstrap", "p/IndyArg", "p/BootstrapTarget",
        ).map { simpleClass(it) }
        val graph = ClassDependencyGraphBuilder().build(bytes)
        assertEquals(
            setOf(
                "p.Ann", "p.AnnValue", "p.AnnEnum", "p.MethodAnn",
                "p.Bootstrap", "p.IndyArg", "p.BootstrapTarget",
            ),
            graph.adjacency.getValue("p.Subject"),
        )
    }

    @Test
    fun `collects try catch local variable and generic local signature references`() {
        val subject = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Subject", null, "java/lang/Object", null)
            val method = writer.visitMethod(
                Opcodes.ACC_PUBLIC,
                "run",
                "(Lp/Arg;)V",
                null,
                arrayOf("p/Exception"),
            )
            method.visitCode()
            val start = Label()
            val end = Label()
            val handler = Label()
            val localEnd = Label()
            method.visitTryCatchBlock(start, end, handler, "p/CatchType")
            method.visitLabel(start)
            method.visitInsn(Opcodes.RETURN)
            method.visitLabel(end)
            method.visitLabel(handler)
            method.visitInsn(Opcodes.RETURN)
            method.visitLabel(localEnd)
            method.visitLocalVariable(
                "local",
                "Lp/LocalType;",
                "Lp/GenericLocal<Lp/LocalArg;>;",
                start,
                localEnd,
                1,
            )
            method.visitMaxs(0, 2)
            method.visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val bytes = listOf(subject) + listOf(
            "p/Arg", "p/Exception", "p/CatchType", "p/LocalType", "p/GenericLocal", "p/LocalArg",
        ).map { simpleClass(it) }
        val graph = ClassDependencyGraphBuilder().build(bytes)
        assertEquals(
            setOf("p.Arg", "p.Exception", "p.CatchType", "p.LocalType", "p.GenericLocal", "p.LocalArg"),
            graph.adjacency.getValue("p.Subject"),
        )
    }

    @Test
    fun `explicit intent class references are collected for project classes`() {
        val source = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Source", null, "java/lang/Object", null)
            val method = writer.visitMethod(
                Opcodes.ACC_PUBLIC,
                "launch",
                "(Landroid/content/Context;)V",
                null,
                null,
            )
            method.visitCode()
            method.visitLdcInsn(Type.getObjectType("p/Other"))
            method.visitMethodInsn(Opcodes.INVOKESTATIC, "p/Helper", "use", "(Ljava/lang/Class;)V", false)
            method.visitTypeInsn(Opcodes.NEW, "android/content/Intent")
            method.visitInsn(Opcodes.DUP)
            method.visitVarInsn(Opcodes.ALOAD, 1)
            method.visitLdcInsn(Type.getObjectType("p/Target"))
            method.visitMethodInsn(
                Opcodes.INVOKESPECIAL,
                "android/content/Intent",
                "<init>",
                "(Landroid/content/Context;Ljava/lang/Class;)V",
                false,
            )
            method.visitInsn(Opcodes.POP)
            method.visitLdcInsn(Type.getObjectType("p/Target"))
            method.visitVarInsn(Opcodes.ALOAD, 1)
            method.visitLdcInsn(Type.getObjectType("ext/Missing"))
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
            writer.visitEnd()
            writer.toByteArray()
        }
        val analysis = ClassDependencyGraphBuilder().analyze(
            listOf(
                source,
                simpleClass("p/Target"),
                simpleClass("p/Other"),
                simpleClass("p/Helper"),
                simpleClass("ext/Missing"),
            ),
            excludeClass = { it == "ext.Missing" },
        )
        assertEquals(
            mapOf("p.Source" to setOf("p.Target")),
            analysis.explicitIntentReferences,
        )
    }

    @Test
    fun `excludeClass removes matching classes before graph construction`() {
        val dir = temporaryFolder.newFolder("filtered")
        writeClass(dir, "p/A", "p/R\$string")
        writeClass(dir, "p/R\$string", "p/A")

        val analysis = ClassDependencyGraphBuilder().analyzeFromPaths(
            classDirectories = listOf(dir),
            classJars = emptyList(),
            excludeClass = ::isGeneratedClass,
        )

        assertEquals(setOf("p.A"), analysis.graph.nodes.toSet())
        assertTrue(analysis.graph.adjacency.getValue("p.A").isEmpty())
        assertTrue(analysis.explicitIntentReferences.isEmpty())
    }

    @Test
    fun `generic inner class types contribute inner class references`() {
        val subject = ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/Subject", null, "java/lang/Object", null)
            writer.visitField(
                Opcodes.ACC_PRIVATE,
                "value",
                "Ljava/util/List;",
                "Ljava/util/List<Lp/Outer<Lp/Arg;>.Inner;>;",
                null,
            ).visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val bytes = listOf(
            subject,
            simpleClass("p/Outer"),
            simpleClass($$"p/Outer$Inner"),
            simpleClass("p/Arg"),
        )
        val graph = ClassDependencyGraphBuilder().build(bytes)
        assertEquals(
            setOf("p.Outer", $$"p.Outer$Inner", "p.Arg"),
            graph.adjacency.getValue("p.Subject"),
        )
    }

    @Test
    fun `collects record component and constant dynamic references`() {
        val subject = ClassWriter(0).let { writer ->
            writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC or Opcodes.ACC_RECORD,
                "p/RecordType",
                null,
                "java/lang/Record",
                null,
            )
            writer.visitRecordComponent("value", "Lp/RecordValue;", null).visitEnd()
            val method = writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null)
            method.visitCode()
            val bootstrap = Handle(
                Opcodes.H_INVOKESTATIC,
                "p/Bootstrap",
                "bsm",
                "()Ljava/lang/Object;",
                false,
            )
            method.visitLdcInsn(ConstantDynamic("value", "Lp/Condy;", bootstrap))
            method.visitInsn(Opcodes.POP)
            method.visitInsn(Opcodes.RETURN)
            method.visitMaxs(1, 1)
            method.visitEnd()
            writer.visitEnd()
            writer.toByteArray()
        }
        val bytes = listOf(
            subject,
            simpleClass("p/RecordValue"),
            simpleClass("p/Condy"),
            simpleClass("p/Bootstrap"),
        )
        val graph = ClassDependencyGraphBuilder().build(bytes)
        assertEquals(
            setOf("p.RecordValue", "p.Condy", "p.Bootstrap"),
            graph.adjacency.getValue("p.RecordType"),
        )
    }

    @Test
    fun `duplicate class inputs from directories and jars merge references`() {
        val dir1 = temporaryFolder.newFolder("dir1")
        val dir2 = temporaryFolder.newFolder("dir2")
        writeClass(dir1, "p/A", "p/B")
        writeClass(dir2, "p/B")
        writeClass(dir2, "p/C")
        val jar = temporaryFolder.newFile("classes.jar")
        writeJar(jar, "p/A.class" to classWithReferences("p/A", "p/C"))

        val graph = ClassDependencyGraphBuilder().buildFromPaths(
            classDirectories = listOf(dir1, dir2),
            classJars = listOf(jar),
        )

        assertEquals(setOf("p.A", "p.B", "p.C"), graph.nodes.toSet())
        assertEquals(setOf("p.B", "p.C"), graph.adjacency.getValue("p.A"))
        assertEquals(2, graph.edgeCount)
    }

    @Test
    fun `all multi release jar versions contribute references`() {
        val dir = temporaryFolder.newFolder("base")
        writeClass(dir, "p/BaseTarget")
        writeClass(dir, "p/VersionTarget")
        val jar = temporaryFolder.newFile("multi-release.jar")
        writeJar(
            jar,
            "p/Versioned.class" to classWithReferences("p/Versioned", "p/BaseTarget"),
            "META-INF/versions/17/p/Versioned.class" to
                classWithReferences("p/Versioned", "p/VersionTarget"),
        )

        val graph = ClassDependencyGraphBuilder().buildFromPaths(
            classDirectories = listOf(dir),
            classJars = listOf(jar),
        )

        assertEquals(
            setOf("p.BaseTarget", "p.VersionTarget"),
            graph.adjacency.getValue("p.Versioned"),
        )
    }

    private fun writeClass(directory: File, internalName: String, vararg references: String) {
        val file = directory.resolve("$internalName.class")
        file.parentFile?.mkdirs()
        file.writeBytes(classWithReferences(internalName, *references))
    }

    private fun writeJar(jar: File, vararg entries: Pair<String, ByteArray>) {
        JarOutputStream(jar.outputStream()).use { output ->
            for ([name, bytes] in entries) {
                output.putNextEntry(JarEntry(name))
                output.write(bytes)
                output.closeEntry()
            }
        }
    }

    private fun classWithReferences(internalName: String, vararg references: String): ByteArray =
        ClassWriter(0).let { writer ->
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
            references.forEachIndexed { index, reference ->
                writer.visitField(
                    Opcodes.ACC_PRIVATE,
                    "target$index",
                    "L$reference;",
                    null,
                    null,
                ).visitEnd()
            }
            writer.visitEnd()
            writer.toByteArray()
        }

    private fun simpleClass(internalName: String): ByteArray = ClassWriter(0).let { writer ->
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
        writer.visitEnd()
        writer.toByteArray()
    }

    private fun externalReferenceClass(internalName: String): ByteArray = ClassWriter(0).let { writer ->
        writer.visit(
            Opcodes.V17,
            Opcodes.ACC_PUBLIC,
            internalName,
            null,
            "java/lang/Object",
            arrayOf("java/io/Serializable"),
        )
        writer.visitField(
            Opcodes.ACC_PRIVATE,
            "external",
            "Lext/Missing;",
            null,
            null,
        ).visitEnd()
        val method = writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null)
        method.visitCode()
        method.visitMethodInsn(Opcodes.INVOKESTATIC, "ext/External", "call", "()V", false)
        method.visitInsn(Opcodes.RETURN)
        method.visitMaxs(0, 1)
        method.visitEnd()
        writer.visitEnd()
        writer.toByteArray()
    }

    private fun richClass(internalName: String): ByteArray = ClassWriter(0).let { writer ->
        writer.visit(
            Opcodes.V17,
            Opcodes.ACC_PUBLIC,
            internalName,
            null,
            "p/Base",
            arrayOf("p/Iface"),
        )
        writer.visitAnnotation("Lp/Ann;", false)?.let { annotation: AnnotationVisitor ->
            annotation.visitEnd()
        }
        writer.visitField(
            Opcodes.ACC_PRIVATE,
            "field",
            "Lp/FieldType;",
            null,
            null,
        ).visitEnd()
        val method = writer.visitMethod(
            Opcodes.ACC_PUBLIC,
            "method",
            "(Lp/Arg;)Lp/Ret;",
            null,
            null,
        )
        method.visitCode()
        method.visitTypeInsn(Opcodes.NEW, "p/Body")
        method.visitInsn(Opcodes.POP)
        method.visitMethodInsn(Opcodes.INVOKESTATIC, "p/MethodOwner", "call", "()V", false)
        method.visitFieldInsn(Opcodes.GETSTATIC, "p/FieldOwner", "VALUE", "I")
        method.visitInsn(Opcodes.POP)
        method.visitLdcInsn(Type.getObjectType("p/Const"))
        method.visitInsn(Opcodes.POP)
        method.visitInsn(Opcodes.ACONST_NULL)
        method.visitInsn(Opcodes.ARETURN)
        method.visitMaxs(2, 2)
        method.visitEnd()
        writer.visitEnd()
        writer.toByteArray()
    }
}
