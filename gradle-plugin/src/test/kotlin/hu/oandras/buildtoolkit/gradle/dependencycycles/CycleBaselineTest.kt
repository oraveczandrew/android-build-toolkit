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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleBaselineTest {

    @Test
    fun `serialize and parse are stable and sorted`() {
        val baseline = CycleBaseline(
            cycles = listOf(
                listOf("z.B", "z.A"),
                listOf("a.C", "a.A", "a.B"),
                listOf("z.B", "z.A"),
            )
        )
        val text = baseline.toJson() + "\n"
        assertEquals(baseline, CycleBaseline.parse(text))
        assertTrue(text.contains("[" + MiniJson.quote("a.A") + ", " + MiniJson.quote("a.B") + ", " + MiniJson.quote("a.C") + "]"))
        assertEquals(
            "{\n" +
                "  \"version\": 1,\n" +
                "  \"mode\": \"class\",\n" +
                "  \"cycles\": [\n" +
                "    [\"a.A\", \"a.B\", \"a.C\"],\n" +
                "    [\"z.A\", \"z.B\"]\n" +
                "  ]\n" +
                "}",
            baseline.toJson(),
        )
    }

    @Test
    fun `empty baseline is serialized as empty array`() {
        val baseline = CycleBaseline()
        assertTrue(baseline.toJson().contains("\"cycles\": []"))
        assertEquals(baseline, CycleBaseline.parse(baseline.toJson()))
    }

    @Test
    fun `matching cycle is accepted`() {
        val baseline = CycleBaseline(cycles = listOf(listOf("a", "b", "c")))
        val evaluation = baseline.evaluate(listOf(listOf("c", "a", "b")))
        assertEquals(1, evaluation.acceptedCycles.size)
        assertTrue(evaluation.newCycles.isEmpty())
        assertTrue(evaluation.removedCycles.isEmpty())
        assertFalse(evaluation.hasStaleBaseline)
    }

    @Test
    fun `new node in existing cycle is rejected`() {
        val baseline = CycleBaseline(cycles = listOf(listOf("a", "b", "c")))
        (val acceptedCycles, val newCycles, val removedCycles) = baseline.evaluate(listOf(listOf("a", "b", "c", "d")))
        assertTrue(acceptedCycles.isEmpty())
        assertEquals(listOf(listOf("a", "b", "c", "d")), newCycles)
        assertEquals(listOf(listOf("a", "b", "c")), removedCycles)
    }

    @Test
    fun `unrelated new cycle is rejected`() {
        val baseline = CycleBaseline(cycles = listOf(listOf("a", "b")))
        (val acceptedCycles, val newCycles) = baseline.evaluate(listOf(listOf("a", "b"), listOf("x", "y")))
        assertEquals(listOf(listOf("a", "b")), acceptedCycles)
        assertEquals(listOf(listOf("x", "y")), newCycles)
    }

    @Test
    fun `shrunk cycle is accepted and reported as stale baseline`() {
        val baseline = CycleBaseline(cycles = listOf(listOf("a", "b", "c")))
        val evaluation = baseline.evaluate(listOf(listOf("a", "b")))
        assertEquals(listOf(listOf("a", "b")), evaluation.acceptedCycles)
        assertTrue(evaluation.newCycles.isEmpty())
        assertEquals(listOf(listOf("a", "b", "c")), evaluation.staleBaselineCycles)
        assertTrue(evaluation.removedCycles.isEmpty())
        assertTrue(evaluation.hasStaleBaseline)
    }

    @Test
    fun `removed cycle is reported`() {
        val baseline = CycleBaseline(cycles = listOf(listOf("a", "b"), listOf("x", "y")))
        (val newCycles, val removedCycles) = baseline.evaluate(listOf(listOf("a", "b")))
        assertTrue(newCycles.isEmpty())
        assertEquals(listOf(listOf("x", "y")), removedCycles)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unsupported baseline mode is rejected`() {
        CycleBaseline.parse("""{"version":1,"mode":"package","cycles":[]}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unsupported baseline version is rejected`() {
        CycleBaseline.parse("""{"version":2,"mode":"class","cycles":[]}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `malformed baseline is rejected`() {
        CycleBaseline.parse("""{"version":1,"cycles":[["a", 2]]}""")
    }
}
