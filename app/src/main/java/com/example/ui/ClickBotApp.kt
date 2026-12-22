package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.LicenseCodeRecord
import com.example.ui.theme.EmberOrange
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var autoSignInDone by remember { mutableStateOf(Firebase.auth.currentUser != null) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    LaunchedEffect(Unit) {
        if (currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {
                    currentUser = Firebase.auth.currentUser
                    autoSignInDone = true
                },
                onUnauthenticated = {
                    autoSignInDone = true
                    viewModel.finishInitialAuthCheckWithoutUser()
                },
                scope = scope
            )
        } else {
            autoSignInDone = true
        }
    }

    LaunchedEffect(currentUser?.uid, autoSignInDone) {
        if (autoSignInDone) {
            viewModel.onAuthStateChanged(currentUser?.uid)
        }
    }

    val isAccessChecking by viewModel.isAccessChecking.collectAsStateWithLifecycle()
    val isAccessBusy by viewModel.isAccessBusy.collectAsStateWithLifecycle()
    val isAccessUnlocked by viewModel.isAccessUnlocked.collectAsStateWithLifecycle()
    val isVerifiedOwner by viewModel.isVerifiedOwner.collectAsStateWithLifecycle()
    val accessError by viewModel.accessError.collectAsStateWithLifecycle()
    val claimedCodes by viewModel.claimedCodes.collectAsStateWithLifecycle()
    val isAdminLoading by viewModel.isAdminLoading.collectAsStateWithLifecycle()
    val adminMessage by viewModel.adminMessage.collectAsStateWithLifecycle()

    if (!autoSignInDone || (currentUser != null && isAccessChecking)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = EmberOrange)
        }
        return
    }

    val activeUser = currentUser
    if (activeUser == null || !isAccessUnlocked) {
        AccessCodeGateScreen(
            isSignedIn = activeUser != null,
            userEmail = activeUser?.email,
            deviceIdShort = viewModel.deviceIdShort,
            isBusy = isAccessBusy,
            errorMessage = accessError,
            onClearError = viewModel::clearAccessError,
            onGoogleSignIn = {
                viewModel.setAccessBusy(true)
                onGoogleSignInClicked(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = {
                        viewModel.setAccessBusy(false)
                        currentUser = Firebase.auth.currentUser
                    },
                    onAuthError = { message ->
                        viewModel.setAccessBusy(false)
                        viewModel.setAccessError(message)
                    },
                    onAuthCancelled = {
                        viewModel.setAccessBusy(false)
                    },
                    scope = scope
                )
            },
            onSignOut = {
                signOutFromGoogle(
                    credentialManager = credentialManager,
                    scope = scope,
                    onSignOutComplete = {
                        currentUser = null
                    }
                )
            },
            onSubmitCode = viewModel::submitAccessCode
        )
        return
    }

    key(activeUser.uid) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
        var showAdminDialog by remember { mutableStateOf(false) }
        val tabs = BottomTab.entries

        if (showAdminDialog && isVerifiedOwner) {
            AdminCodesDialog(
                claimedCodes = claimedCodes,
                isLoading = isAdminLoading,
                statusMessage = adminMessage,
                onRefresh = viewModel::refreshClaimedCodes,
                onResetCode = viewModel::resetClaimedCode,
                onSignOut = {
                    showAdminDialog = false
                    signOutFromGoogle(
                        credentialManager = credentialManager,
                        scope = scope,
                        onSignOutComplete = { currentUser = null }
                    )
                },
                onDismiss = { showAdminDialog = false }
            )
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "falieryzaoahhh",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = if (state.isServiceEnabled) {
                                    "Accessibilité active"
                                } else {
                                    "Accessibilité inactive"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.isServiceEnabled) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.tertiary
                                }
                            )
                        }
                    },
                    actions = {
                        if (isVerifiedOwner) {
                            IconButton(
                                onClick = {
                                    showAdminDialog = true
                                    viewModel.refreshClaimedCodes()
                                },
                                modifier = Modifier.testTag("admin_codes_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AdminPanelSettings,
                                    contentDescription = "Fitantanana code",
                                    tint = EmberOrange
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    signOutFromGoogle(
                                        credentialManager = credentialManager,
                                        scope = scope,
                                        onSignOutComplete = { currentUser = null }
                                    )
                                },
                                modifier = Modifier.testTag("top_sign_out_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = "Hivoaka"
                                )
                            }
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
                            onOpenVoiceCommand = { viewModel.openVoiceCommandDialog(context) },
                            onStart = { viewModel.startOrResume() },
                            onPause = { viewModel.pause() },
                            onStop = { viewModel.stop() },
                            onClearLogs = { viewModel.clearLogs() },
                            onOpenGuideTab = { selectedTabIndex = 2 }
                        )
                        BottomTab.TIMING -> TimingSettingsTab(
                            config = state.config,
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
                            onTestVoice = { viewModel.testVoiceGreeting(context) }
                        )
                        BottomTab.GUIDE -> SetupGuideTab(
                            isServiceEnabled = state.isServiceEnabled,
                            userDisplayName = state.config.userDisplayName,
                            onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings(context) },
                            onOpenAppBatterySettings = { viewModel.openAppDetailsSettings(context) },
                            onOpenChromePrSocial = { viewModel.openPrSocialInChrome(context) },
                            onOpenVoiceCommand = { viewModel.openVoiceCommandDialog(context) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminCodesDialog(
    claimedCodes: List<LicenseCodeRecord>,
    isLoading: Boolean,
    statusMessage: String?,
    onRefresh: () -> Unit,
    onResetCode: (LicenseCodeRecord) -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Codes efa ampiasaina",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${claimedCodes.size} / 30 téléphones",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmberOrange
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading,
                    modifier = Modifier.testTag("admin_refresh_codes_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Havaozy"
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = EmberOrange
                    )
                }
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = EmberOrange,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else if (claimedCodes.isEmpty()) {
                    Text(
                        text = "Tsy misy code efa nampiasaina hatreto.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(claimedCodes, key = { it.id }) { record ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Hash: ${record.id.take(10).uppercase()}…",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "ID: ${record.boundDeviceId.take(12).uppercase()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    TextButton(
                                        onClick = { onResetCode(record) },
                                        enabled = !isLoading,
                                        modifier = Modifier.testTag("admin_reset_${record.id.take(8)}")
                                    ) {
                                        Text(
                                            text = "Réinitialiser",
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Hidio", color = EmberOrange)
            }
        },
        dismissButton = {
            TextButton(onClick = onSignOut) {
                Text("Hivoaka")
            }
        }
    )
}
