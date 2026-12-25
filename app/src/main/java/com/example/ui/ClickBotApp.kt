package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.EmberOrange

private enum class BottomTab(
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    CONSOLE("Robot", Icons.Rounded.PlayCircle, Icons.Outlined.PlayCircle, "tab_console"),
    TIMING("Réglages", Icons.Rounded.Tune, Icons.Outlined.Tune, "tab_timing"),
    GUIDE("Démarches", Icons.AutoMirrored.Rounded.Help, Icons.AutoMirrored.Outlined.HelpOutline, "tab_guide")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClickBotApp(viewModel: RobotViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tabs = BottomTab.entries

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "R'Nirina bot",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = when {
                                state.isServiceConnected -> "Accessibilité active • Chrome & Via"
                                state.isServiceKilled -> "Service arrêté — à réactiver"
                                else -> "Accessibilité inactive"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                state.isServiceConnected -> MaterialTheme.colorScheme.secondary
                                state.isServiceKilled -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.tertiary
                            }
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = selectedTabIndex == index
                    NavigationBarItem(
                        selected = selected,
                        onClick = { selectedTabIndex = index },
                        icon = {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.title
                            )
                        },
                        label = { Text(tab.title) },
                        modifier = Modifier.testTag(tab.tag),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = EmberOrange,
                            selectedTextColor = EmberOrange,
                            indicatorColor = EmberOrange.copy(alpha = 0.16f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
            ) {
                when (tabs[selectedTabIndex]) {
                    BottomTab.CONSOLE -> ConsoleTab(
                        state = state,
                        onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings(context) },
                        onOpenChromePrSocial = { viewModel.openPrSocialInChrome(context) },
                        onOpenViaPrSocial = { viewModel.openPrSocialInVia(context) },
                        onOpenVoiceCommand = { viewModel.openVoiceCommandDialog(context) },
                        onStartOrResume = viewModel::startOrResume,
                        onPause = viewModel::pause,
                        onStop = viewModel::stop,
                        onStartAll = viewModel::startAll,
                        onStopAll = viewModel::stopAll,
                        onOpenUpdateUrl = { url -> viewModel.openExternalUrl(context, url) },
                        onClearLogs = viewModel::clearLogs,
                        onOpenGuideTab = { selectedTabIndex = 2 }
                    )
                    BottomTab.TIMING -> TimingSettingsTab(
                        config = state.config,
                        updateStatus = state.updateStatus,
                        onMinDelayChange = viewModel::updateMinDelay,
                        onMaxDelayChange = viewModel::updateMaxDelay,
                        onFollowSettleDelayChange = viewModel::updateFollowSettleDelay,
                        onLoadingTimeoutChange = viewModel::updateLoadingTimeout,
                        onMaxTasksChange = viewModel::updateMaxTasksPerRun,
                        onReturnModeChange = viewModel::updateReturnToChromeMode,
                        onBrokenLinkActionChange = viewModel::updateBrokenLinkAction,
                        onShowOverlayChange = viewModel::updateShowFloatingOverlay,
                        onVoiceEnabledChange = viewModel::updateVoiceEnabled,
                        onUserDisplayNameChange = viewModel::updateUserDisplayName,
                        onAutoUpdateChange = viewModel::updateAutoUpdateEnabled,
                        onUpdateRepoChange = viewModel::updateRepoPath,
                        onCheckUpdateNow = viewModel::checkForUpdatesNow,
                        onOpenUpdateUrl = { url -> viewModel.openExternalUrl(context, url) },
                        onTestVoice = { viewModel.testVoiceGreeting(context) }
                    )
                    BottomTab.GUIDE -> SetupGuideTab(
                        isServiceConnected = state.isServiceConnected,
                        isServiceKilled = state.isServiceKilled,
                        userDisplayName = state.config.userDisplayName,
                        onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings(context) },
                        onOpenAppBatterySettings = { viewModel.openAppDetailsSettings(context) },
                        onOpenChromePrSocial = { viewModel.openPrSocialInChrome(context) },
                        onOpenViaPrSocial = { viewModel.openPrSocialInVia(context) },
                        onOpenVoiceCommand = { viewModel.openVoiceCommandDialog(context) }
                    )
                }
            }
        }
    }
}
