// Modified for Yomi.
package eu.kanade.tachiyomi.ui.browse.extension

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yomi.ExtensionSelection
import app.yomi.HealthScreen
import app.yomi.HealthStore
import app.yomi.Mode
import app.yomi.active
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.browse.ExtensionScreen
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoresScreen
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.ui.browse.extension.details.ExtensionDetailsScreen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun extensionsTab(
    extensionsViewModel: ExtensionsViewModel,
): TabContent {
    val navigator = LocalNavigator.currentOrThrow

    val updatesCount by extensionsViewModel.updatesCount.collectAsStateWithLifecycle()

    val tools = app.yomi.extensionTools(navigator)
    return TabContent(
        beforeSearch = tools.button,
        titleRes = MR.strings.label_extensions,
        badgeNumber = updatesCount.takeIf { it > 0 },
        searchEnabled = true,
        actions = tools.menu + listOf(
            AppBar.OverflowAction(
                title = stringResource(MR.strings.action_filter),
                onClick = { navigator.push(ExtensionFilterScreen()) },
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.extensionStores),
                onClick = { navigator.push(ExtensionStoresScreen()) },
            ),
        ),
        content = { contentPadding, _ ->
            val state by extensionsViewModel.state.collectAsStateWithLifecycle()
            var selected by remember { mutableStateOf(emptyMap<String, Extension.Installed>()) }

            BackHandler(enabled = state.searchQuery != null) {
                extensionsViewModel.search(null)
            }

            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                ExtensionScreen(
                    state = state,
                    selectedPackages = selected.keys,
                    contentPadding = contentPadding,
                    searchQuery = state.searchQuery,
                    onLongClickItem = { extension ->
                        when (extension) {
                            is Extension.Available -> if (selected.isEmpty()) {
                                extensionsViewModel.installExtension(extension)
                            }
                            is Extension.Installed -> {
                                val key = extension.pkgName
                                selected = if (key in selected) selected - key else selected + (key to extension)
                            }
                        }
                    },
                    onClickItemCancel = extensionsViewModel::cancelInstallUpdateExtension,
                    onClickUpdateAll = extensionsViewModel::updateAllExtensions,
                    onOpenWebView = { extension ->
                        extension.sources.getOrNull(0)?.let {
                            navigator.push(
                                WebViewScreen(
                                    url = it.baseUrl,
                                    initialTitle = it.name,
                                    sourceId = it.id,
                                ),
                            )
                        }
                    },
                    onInstallExtension = extensionsViewModel::installExtension,
                    onOpenExtension = { navigator.push(ExtensionDetailsScreen(it.pkgName)) },
                    onTrustExtension = { extensionsViewModel.trustExtension(it) },
                    onUninstallExtension = { extensionsViewModel.uninstallExtension(it) },
                    onUpdateExtension = extensionsViewModel::updateExtension,
                    onRefresh = extensionsViewModel::findAvailableExtensions,
                )

                if (selected.isNotEmpty()) {
                    BackHandler { selected = emptyMap() }
                    ExtensionSelection(
                        selected = selected.values.toList(),
                        contentPadding = contentPadding,
                        clear = { selected = emptyMap() },
                        showResults = { navigator.push(HealthScreen()) },
                    )
                }
            }
        },
    )
}
