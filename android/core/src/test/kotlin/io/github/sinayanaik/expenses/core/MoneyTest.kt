package io.github.sinayanaik.expenses.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoneyTest {
    @Test fun parses() {
        assertEquals(100_250, parsePaise("1,002.5"))
        assertEquals(4_500, parsePaise("₹ 45"))
        assertNull(parsePaise("abc"))
        assertNull(parsePaise(""))
        assertNull(parsePaise("-5"))
        assertNull(parsePaise("99999999999999"))
    }

    @Test fun prints() {
        assertEquals("0.05", plainAmount(5))
        assertEquals("₹1,23,456.50", rupees(12_345_650))
        assertEquals("₹1,002.00", rupees(100_200))
        assertEquals("₹99.00", rupees(9_900))
        assertEquals("₹5,00,00,000.00", rupees(5_000_000_000))
    }
}
