package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.Screen

private val TABS = listOf(Triple(Screen.Home, "Home", R.drawable.ic_home), Triple(Screen.Entries, "Entries", R.drawable.ic_list),
    Triple(Screen.Accounts, "Accounts", R.drawable.ic_accounts), Triple(Screen.Stats, "Stats", R.drawable.ic_stats), Triple(Screen.Settings, "Settings", R.drawable.ic_settings))

@Composable
fun Tabs(current: Screen, onGo: (Screen) -> Unit) = NavigationBar {
    for ((screen, label, icon) in TABS)
        NavigationBarItem(current == screen, { onGo(screen) }, icon = { Icon(painterResource(icon), contentDescription = null) }, label = {
            // Five words side by side: with large text on a small phone they get smaller, rather than cut off
            Text(label, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelMedium.fontSize, stepSize = 0.5.sp))
        })
}
