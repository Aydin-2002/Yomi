package app.yomi
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.viewModelScope
import eu.kanade.presentation.reader.OrientationSelectDialog
import eu.kanade.presentation.reader.ReaderContentOverlay
import eu.kanade.presentation.reader.ReadingModeSelectDialog
import eu.kanade.presentation.reader.settings.ReaderSettingsDialog
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsViewModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun PrivateSettings(
    book: PrivateBook,
    flags: Int,
    shortcut: Int,
    prefs: ReaderPreferences,
    change: (Int) -> Unit,
    dismiss: () -> Unit,
) {
    val state = remember {
        MutableStateFlow(ReaderViewModel.State(manga = book.manga.getMangaImpl().copy(viewerFlags = flags.toLong())))
    }
    val model = remember {
        fun update(mask: Int, code: Int) {
            val current = checkNotNull(state.value.manga)
            val next = (current.viewerFlags.toInt() and mask.inv()) or code
            state.value = state.value.copy(manga = current.copy(viewerFlags = next.toLong()))
            change(next)
        }
        ReaderSettingsViewModel(
            readerState = state,
            onChangeReadingMode = { update(ReadingMode.MASK, it.flagValue) },
            onChangeOrientation = { update(ReaderOrientation.MASK, it.flagValue) },
            preferences = prefs,
        )
    }
    DisposableEffect(model) {
        onDispose { model.viewModelScope.cancel() }
    }
    if (shortcut == 1) {
        ReadingModeSelectDialog(onDismissRequest = dismiss, viewModel = model, onChange = {})
        return
    }
    if (shortcut == 2) {
        OrientationSelectDialog(onDismissRequest = dismiss, viewModel = model, onChange = {})
        return
    }
    ReaderSettingsDialog(
        onDismissRequest = dismiss,
        onShowMenus = {},
        onHideMenus = {},
        viewModel = model,
    )
}

@Composable
internal fun PrivateDisplay(prefs: ReaderPreferences, flags: Int) {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<android.app.Activity>().firstOrNull()
    val default by prefs.defaultOrientationType.collectAsState()
    val orientation = (flags and ReaderOrientation.MASK).takeIf { it != 0 } ?: default
    val keep by prefs.keepScreenOn.collectAsState()
    val custom by prefs.customBrightness.collectAsState()
    val level by prefs.customBrightnessValue.collectAsState()
    val brightness = if (custom) level else 0
    val enabled by prefs.colorFilter.collectAsState()
    val tint by prefs.colorFilterValue.collectAsState()
    val blend by prefs.colorFilterMode.collectAsState()
    DisposableEffect(window, activity) {
        val old = activity?.requestedOrientation
        val oldBrightness = window?.attributes?.screenBrightness
        val keepOn = view.keepScreenOn
        onDispose {
            view.keepScreenOn = keepOn
            if (old != null && activity != null) activity.requestedOrientation = old
            if (window != null && oldBrightness != null) {
                window.attributes = window.attributes.apply { screenBrightness = oldBrightness }
            }
        }
    }
    LaunchedEffect(orientation) {
        activity?.requestedOrientation = ReaderOrientation.fromPreference(orientation).flag
    }
    LaunchedEffect(keep, brightness) {
        view.keepScreenOn = keep
        if (window != null) {
            window.attributes = window.attributes.apply {
                screenBrightness = when {
                    brightness > 0 -> brightness / 100f
                    brightness < 0 -> 0.01f
                    else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }
    ReaderContentOverlay(
        brightness = brightness,
        color = tint.takeIf { enabled },
        colorBlendMode = ReaderPreferences.ColorFilterMode.getOrNull(blend)?.second,
    )
}
