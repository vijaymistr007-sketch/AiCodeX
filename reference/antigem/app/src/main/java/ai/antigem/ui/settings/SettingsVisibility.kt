package ai.antigem.ui.settings

import androidx.compose.runtime.*
import kotlinx.coroutines.flow.StateFlow

// A prepared page has no input or Back ownership. While sliding it owns Back,
// but its status checks still wait for the final frame.
internal val LocalSettingsPresented = compositionLocalOf { true }
internal val LocalSettingsReady = compositionLocalOf { true }

/** Use the in-memory value during preparation and slide, then subscribe on the active page. */
@Composable
internal fun <T> StateFlow<T>.homeValue(): T =
    if (LocalSettingsReady.current) collectAsState().value else value
