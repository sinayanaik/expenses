package io.github.sinayanaik.expenses

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sinayanaik.expenses.core.parityDifferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Android's regex engine is not desktop Java's, so the comparison with the web app runs here too. */
@RunWith(AndroidJUnit4::class)
class DeviceParityTest {
    @Test fun readsEverySmsAsTheWebAppDoes() {
        val golden = InstrumentationRegistry.getInstrumentation().context.assets.open("golden.json").bufferedReader().readText()
        assertEquals("", parityDifferences(golden).joinToString("\n"))
    }
}
