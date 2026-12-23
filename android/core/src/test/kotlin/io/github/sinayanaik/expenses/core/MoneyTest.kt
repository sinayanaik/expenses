package io.github.sinayanaik.expenses.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoneyTest {
    @Test fun shortensAmountsForCharts() = assertEquals(
        listOf("₹0", "₹840", "₹1K", "₹1.1K", "₹12.4K", "₹1L", "₹1.2L", "₹3Cr", "₹1000Cr"),
        listOf(0L, 840_00, 999_60, 1_050_00, 12_400_00, 99_960_00, 1_20_000_00, 3_00_00_000_00, 1000_00_00_000_00).map(::compactRupees))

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

    @Test fun belowZero() {
        assertEquals(listOf("−₹1,002.50", "-1002.50", "-0.05"), listOf(rupees(-100_250), plainAmount(-100_250), plainAmount(-5)))
        assertEquals(listOf(-100_250L, -500L, 4_500L, null, null), listOf("-1,002.5", " −5", "45", "", "-").map(::parseBalance))
    }
}
