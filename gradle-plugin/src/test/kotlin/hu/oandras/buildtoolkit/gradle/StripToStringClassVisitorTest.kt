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

import hu.oandras.buildtoolkit.gradle.fixtures.FixtureDataClass
import hu.oandras.buildtoolkit.gradle.fixtures.FixturePlainClass
import hu.oandras.buildtoolkit.gradle.fixtures.FixtureUnannotatedClass
import hu.oandras.buildtoolkit.gradle.fixtures.FixtureValueClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

class StripToStringClassVisitorTest {

    @Test
    fun `value class keeps generated toString in debug and loses it after stripping`() {
        val instance = FixtureValueClass(42, "hello")
        val debugString = instance.toString()
        assertTrue(debugString.contains("value=42"))
        assertTrue(debugString.contains("label=hello"))

        val strippedClass = transformAndLoad(FixtureValueClass::class.java)
        val strippedInstance = strippedClass.getDeclaredConstructor(
            Int::class.javaPrimitiveType!!,
            String::class.java
        ).newInstance(42, "hello")
        assertDefaultToString(strippedClass, strippedInstance)
    }

    @Test
    fun `data class keeps generated toString in debug and loses it after stripping`() {
        val instance = FixtureDataClass(42, "hello")
        assertEquals("FixtureDataClass(value=42, name=hello)", instance.toString())

        val strippedClass = transformAndLoad(FixtureDataClass::class.java)
        val strippedInstance = strippedClass.getDeclaredConstructor(
            Int::class.javaPrimitiveType!!,
            String::class.java
        ).newInstance(42, "hello")
        assertDefaultToString(strippedClass, strippedInstance)
    }

    @Test
    fun `plain class keeps custom toString in debug and loses it after stripping`() {
        val instance = FixturePlainClass(42)
        assertEquals("FixturePlainClass(value=42)", instance.toString())

        val strippedClass = transformAndLoad(FixturePlainClass::class.java)
        val strippedInstance = strippedClass.getDeclaredConstructor(Int::class.javaPrimitiveType!!)
            .newInstance(42)
        assertDefaultToString(strippedClass, strippedInstance)
    }

    @Test
    fun `unannotated class keeps its toString`() {
        val instance = FixtureUnannotatedClass(42)
        assertEquals("FixtureUnannotatedClass(value=42)", instance.toString())
        assertTrue(hasDeclaredToString(FixtureUnannotatedClass::class.java))
    }

    @Test
    fun `annotation has binary retention visible in the class file`() {
        val classBytes = readClassBytes(FixtureValueClass::class.java)
        val annotations = mutableListOf<String>()
        ClassReader(classBytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(descriptor: String, visible: Boolean): org.objectweb.asm.AnnotationVisitor? {
                    annotations.add(descriptor)
                    return null
                }
            },
            ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES
        )
        assertTrue(annotations.contains("Lhu/oandras/buildtoolkit/annotations/StripToStringInRelease;"))
    }

    @Test
    fun `debug transform keeps toString but removes the marker annotation`() {
        val transformedBytes = transform(readClassBytes(FixtureDataClass::class.java), stripToString = false)
        val methods = mutableListOf<Pair<String, String>>()
        val annotations = mutableListOf<String>()
        ClassReader(transformedBytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(
                    descriptor: String,
                    visible: Boolean,
                ): org.objectweb.asm.AnnotationVisitor? {
                    annotations.add(descriptor)
                    return null
                }

                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor? {
                    methods.add(name to descriptor)
                    return null
                }
            },
            ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES
        )
        assertTrue(methods.any { (val first, val second) -> first == "toString" && second == "()Ljava/lang/String;" })
        assertFalse(annotations.contains("Lhu/oandras/buildtoolkit/annotations/StripToStringInRelease;"))
    }

    @Test
    fun `stripped class has no toString method or marker annotation`() {
        val strippedBytes = transform(readClassBytes(FixtureDataClass::class.java))
        val methods = mutableListOf<Pair<String, String>>()
        val annotations = mutableListOf<String>()
        ClassReader(strippedBytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(
                    descriptor: String,
                    visible: Boolean,
                ): org.objectweb.asm.AnnotationVisitor? {
                    annotations.add(descriptor)
                    return null
                }

                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor? {
                    methods.add(name to descriptor)
                    return null
                }
            },
            ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES
        )
        assertFalse(methods.any { (val first, val second) -> first == "toString" && second == "()Ljava/lang/String;" })
        assertFalse(annotations.contains("Lhu/oandras/buildtoolkit/annotations/StripToStringInRelease;"))
    }

    private fun assertDefaultToString(clazz: Class<*>, instance: Any) {
        assertFalse(hasDeclaredToString(clazz))
        assertTrue(instance.toString().startsWith("${clazz.name}@"))
    }

    private fun hasDeclaredToString(clazz: Class<*>): Boolean {
        return clazz.declaredMethods.any { it.name == "toString" && it.parameterTypes.isEmpty() }
    }

    private fun transformAndLoad(originalClass: Class<*>): Class<*> {
        val transformedBytes = transform(readClassBytes(originalClass))
        val classLoader = object : ClassLoader(originalClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name == originalClass.name) {
                    var loaded = findLoadedClass(name)
                    if (loaded == null) {
                        loaded = defineClass(name, transformedBytes, 0, transformedBytes.size)
                    }
                    if (resolve) {
                        resolveClass(loaded)
                    }
                    return loaded
                }
                return super.loadClass(name, resolve)
            }
        }
        return classLoader.loadClass(originalClass.name)
    }

    private fun transform(classBytes: ByteArray, stripToString: Boolean = true): ByteArray {
        val classWriter = ClassWriter(0)
        ClassReader(classBytes).accept(
            StripToStringClassVisitor(classWriter, stripToString),
            0
        )
        return classWriter.toByteArray()
    }

    private fun readClassBytes(clazz: Class<*>): ByteArray {
        val resourceName = "/${clazz.name.replace('.', '/')}.class"
        return clazz.getResourceAsStream(resourceName)?.use { it.readBytes() }
            ?: error("Could not read $resourceName")
    }
}
