package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AsabyrnimadaApp(viewModel: MainViewModel) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val serviceConnected by viewModel.serviceConnected.collectAsStateWithLifecycle()
    val chromeState by viewModel.chromeState.collectAsStateWithLifecycle()
    val viaState by viewModel.viaState.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val updateInfo by viewModel.updateInfo.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.statusBars.union(WindowInsets.navigationBars),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Asabyrnimada",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = {
                        Icon(
                            imageVector = if (selectedTab == 0) Icons.Rounded.Dashboard else Icons.Outlined.Dashboard,
                            contentDescription = "Tableau de bord"
                        )
                    },
                    label = { Text("Tableau") },
                    modifier = Modifier.testTag("nav_home")
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        Icon(
                            imageVector = if (selectedTab == 1) Icons.Rounded.Settings else Icons.Outlined.Settings,
                            contentDescription = "Réglages"
                        )
                    },
                    label = { Text("Réglages") },
                    modifier = Modifier.testTag("nav_settings")
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = {
                        Icon(
                            imageVector = if (selectedTab == 2) Icons.Rounded.MenuBook else Icons.Outlined.MenuBook,
                            contentDescription = "Guide"
                        )
                    },
                    label = { Text("Guide") },
                    modifier = Modifier.testTag("nav_guide")
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(modifier = Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                when (selectedTab) {
                    0 -> HomeTab(
                        serviceConnected = serviceConnected,
                        chromeState = chromeState,
                        viaState = viaState,
                        logs = logs,
                        updateInfo = updateInfo,
                        onOpenAccessibility = viewModel::openAccessibilitySettings,
                        onOpenChrome = viewModel::openPrSocialInChrome,
                        onOpenVia = viewModel::openPrSocialInVia,
                        onStartBot = viewModel::startBot,
                        onPauseBot = viewModel::pauseBot,
                        onStopBot = viewModel::stopBot,
                        onStartBoth = viewModel::startBoth,
                        onStopBoth = viewModel::stopBoth,
                        onClearLogs = viewModel::clearLogs,
                        onOpenRelease = viewModel::openUrl
                    )
                    1 -> SettingsTab(
                        config = config,
                        updateInfo = updateInfo,
                        onUpdateConfig = viewModel::updateConfig,
                        onTestVoice = viewModel::testVoice,
                        onCheckUpdates = viewModel::checkUpdatesNow,
                        onOpenRelease = viewModel::openUrl
                    )
                    else -> GuideTab(
                        onOpenAccessibility = viewModel::openAccessibilitySettings,
                        onOpenChrome = viewModel::openPrSocialInChrome,
                        onOpenVia = viewModel::openPrSocialInVia
                    )
                }
            }
        }
    }
}
