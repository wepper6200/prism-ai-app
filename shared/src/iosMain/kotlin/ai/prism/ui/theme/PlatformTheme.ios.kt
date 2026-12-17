package ai.prism.ui.theme

import androidx.compose.runtime.Composable

@Composable
internal actual fun SystemBarsEffect(darkTheme: Boolean, followSystem: Boolean) {
    androidx.compose.runtime.SideEffect { ai.prism.ios.appleHost.setSystemAppearance(darkTheme, followSystem) }
}
