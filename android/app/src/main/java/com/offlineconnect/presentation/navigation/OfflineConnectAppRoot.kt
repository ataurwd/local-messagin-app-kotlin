package com.offlineconnect.presentation.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.offlineconnect.presentation.screens.ChatsScreen
import com.offlineconnect.presentation.screens.ContactsScreen
import com.offlineconnect.presentation.screens.ConversationScreen
import com.offlineconnect.presentation.screens.NearbyScreen
import com.offlineconnect.presentation.screens.NetworkScreen
import com.offlineconnect.presentation.screens.OnboardingScreen
import com.offlineconnect.presentation.screens.SettingsScreen
import com.offlineconnect.presentation.theme.OfflineConnectTheme
import com.offlineconnect.presentation.viewmodel.OfflineConnectViewModel
import kotlinx.coroutines.launch

private enum class TopTab(val route: String, val label: String, val icon: ImageVector) {
    CHATS("chats", "Chats", Icons.Rounded.ChatBubbleOutline),
    CONTACTS("contacts", "Contacts", Icons.Rounded.Contacts),
    NEARBY("nearby", "Nearby", Icons.Rounded.Radar),
    NETWORK("network", "Network", Icons.Rounded.Hub),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
}

@Composable
fun OfflineConnectAppRoot(
    viewModel: OfflineConnectViewModel = hiltViewModel(),
) {
    val localUser by viewModel.localUser.collectAsState()
    val themePref by viewModel.themePreference.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val authLoading by viewModel.authLoading.collectAsState()
    val authError by viewModel.authError.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    OfflineConnectTheme(preference = themePref) {
        if (localUser == null) {
            OnboardingScreen(
                isLoading = authLoading,
                errorMessage = authError,
                onRegister = viewModel::registerOnlineAccount,
                onLogin = viewModel::loginOnlineAccount,
                onCreateOfflineIdentity = viewModel::createOfflineIdentity,
            )
            return@OfflineConnectTheme
        }

        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val currentRoute = backStack?.destination?.route
        val showBottomBar = TopTab.entries.any { it.route == currentRoute }
        val scope = rememberCoroutineScope()

        val conversations by viewModel.conversations.collectAsState()
        val contacts by viewModel.contacts.collectAsState()
        val nearbyPeers by viewModel.nearbyPeers.collectAsState()
        val isScanning by viewModel.isScanningNearby.collectAsState()
        val isOnline by viewModel.isOnline.collectAsState()
        val isSocketConnected by viewModel.isSocketConnected.collectAsState()
        val pendingCount by viewModel.pendingOutboundCount.collectAsState()
        val relayQueue by viewModel.relayQueue.collectAsState()
        val myQrPayload by viewModel.myQrPayload.collectAsState()
        val remoteSearchResults by viewModel.remoteSearchResults.collectAsState()

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showBottomBar) {
                    NavigationBar {
                        TopTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(TopTab.CHATS.route) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = TopTab.CHATS.route,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(TopTab.CHATS.route) {
                    ChatsScreen(
                        conversations = conversations,
                        isOnline = isOnline,
                        pendingOutboundCount = pendingCount,
                        onOpenConversation = { conv ->
                            navController.navigate("conversation/${conv.conversationId}")
                        },
                    )
                }
                composable(TopTab.CONTACTS.route) {
                    ContactsScreen(
                        contacts = contacts,
                        remoteSearchResults = remoteSearchResults,
                        myQrPayload = myQrPayload,
                        onSearchOnlineUsers = viewModel::searchOnlineUsers,
                        onLoadQr = viewModel::loadMyQrPayload,
                        onAddManualContact = viewModel::addManualContact,
                        onVerifyQrPayload = viewModel::verifyContactFromQr,
                        onStartChat = { contact ->
                            scope.launch {
                                val convId = viewModel.getOrCreateDirectConversation(contact)
                                navController.navigate("conversation/$convId")
                            }
                        },
                        onStartRemoteChat = { remote ->
                            scope.launch {
                                val convId = viewModel.saveRemoteContactAndOpenChat(remote)
                                navController.navigate("conversation/$convId")
                            }
                        },
                    )
                }
                composable(TopTab.NEARBY.route) {
                    NearbyScreen(
                        peers = nearbyPeers,
                        isScanning = isScanning,
                        onToggleScan = viewModel::toggleNearbyScan,
                        onConnect = viewModel::connectPeer,
                        onDisconnect = viewModel::disconnectPeer,
                    )
                }
                composable(TopTab.NETWORK.route) {
                    NetworkScreen(
                        isOnline = isOnline,
                        isSocketConnected = isSocketConnected,
                        localUser = localUser,
                        nearbyPeers = nearbyPeers,
                        relayQueue = relayQueue,
                    )
                }
                composable(TopTab.SETTINGS.route) {
                    SettingsScreen(
                        localUser = localUser,
                        themePreference = themePref,
                        onRelayModeChanged = viewModel::setRelayMode,
                        onThemeChanged = viewModel::setThemePreference,
                        onLogout = viewModel::logout,
                    )
                }
                composable(
                    route = "conversation/{conversationId}",
                    arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
                ) { entry ->
                    val convId = entry.arguments?.getString("conversationId") ?: return@composable
                    val conv = conversations.find { it.conversationId == convId }
                    val peer = contacts.find { it.contactUserId == conv?.peerUserId }
                    ConversationScreen(
                        conversationId = convId,
                        peerContact = peer,
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
