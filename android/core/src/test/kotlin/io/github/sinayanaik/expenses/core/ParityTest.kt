package io.github.sinayanaik.expenses.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ParityTest {
    @Test fun `reads every SMS exactly as the web app does`() {
        val golden = javaClass.getResource("/golden.json")!!.readText()
        assertEquals("", parityDifferences(golden).joinToString("\n"))
    }
}
