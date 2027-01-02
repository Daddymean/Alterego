package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.cloud.FirestoreCloudRepository
import com.example.data.database.AppDatabase
import com.example.data.database.PersonaState
import com.example.overlay.CheckInScheduler
import com.example.overlay.OverlayPreferences
import com.example.overlay.rememberOverlayController
import com.example.ui.CloudSyncViewModel
import com.example.ui.JournalAnalysisViewModel
import com.example.ui.PersonaViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.screens.OfflineGrimScreen
import com.example.ui.screens.OfflineJournalScreen
import com.example.ui.auth.authStateFlow
import com.example.ui.auth.signOutFromFirebase
import com.example.ui.components.MemoryVaultScreen
import com.example.ui.screens.ArenaGrowthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.JournalScreen
import com.example.ui.screens.PersonaChatScreen
import com.example.ui.screens.PersonaGenesisScreen
import com.example.ui.screens.PersonaStudioScreen
import com.example.ui.screens.PersonaWizardScreen
import com.example.ui.screens.SentimentDashboardScreen
import com.example.ui.screens.SettingsVaultScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.util.configureAppCheck
import com.google.firebase.Firebase
import com.example.util.CloudRuntime
import com.example.util.LocalVaultProfile
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {

    private fun showModeMessage(message: String) {
        android.widget.Toast.makeText(applicationContext, message, android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocalVaultProfile.install(applicationContext)
        configureAppCheck(this, intent)
        CloudRuntime.retryPendingCleanup(applicationContext)
        OverlayPreferences.ensureLoaded(applicationContext)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                var offline by rememberSaveable { mutableStateOf(false) }
                var grim by rememberSaveable { mutableStateOf(false) }
                val cleanup by CloudRuntime.cleanup.collectAsState()
                var errorDismissed by remember { mutableStateOf(false) }
                LaunchedEffect(cleanup.running, cleanup.error) {
                    if (cleanup.running > 0 || cleanup.error == null) errorDismissed = false
                }
                if (cleanup.error != null && !errorDismissed) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { errorDismissed = true },
                        modifier = Modifier.testTag("cloud_cleanup_error_dialog"),
                        title = { Text("Cloud cleanup problem") },
                        text = { Text(cleanup.error.orEmpty() + " Your local journal has not been deleted.") },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    errorDismissed = true
                                    if (LocalVaultProfile.isLocalSelected(applicationContext)) {
                                        CloudRuntime.startEnterLocalMode(applicationContext)
                                    }
                                },
                                modifier = Modifier.testTag("retry_cloud_cleanup")
                            ) { Text("Retry cleanup") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { errorDismissed = true }) {
                                Text("Close")
                            }
                        }
                    )
                }
                if (grim) {
                    OfflineGrimScreen(onExit = { grim = false })
                } else if (offline) {
                    OfflineJournalScreen(onExit = { offline = false })
                } else {
                    val firebaseConfigured = remember { LocalVaultProfile.isFirebaseConfigured(this@MainActivity) }
                    var localSelected by remember { mutableStateOf(LocalVaultProfile.isLocalSelected(this@MainActivity)) }
                    val retainedAccount = remember(localSelected, cleanup) {
                        CloudRuntime.retainedAccountEmail(this@MainActivity)
                            ?: if (CloudRuntime.hasSavedAccount(applicationContext)) {
                                "the Google account previously saved on this device"
                            } else null
                    }
                    when (LocalVaultProfile.resolveLaunchMode(firebaseConfigured, localSelected)) {
                        LocalVaultProfile.LaunchMode.LOCAL_VAULT -> LocalVaultProfileApp(
                            firebaseConfigured = firebaseConfigured,
                            onOpenOfflineJournal = { offline = true },
                            onOpenOfflineGrim = { grim = true },
                            retainedCloudAccount = retainedAccount,
                            onSignOutAndClearCloudCache = {
                                CloudRuntime.startSignOutAndClearCloudCache(applicationContext)
                            },
                            onLeaveLocalProfile = {
                                // Only called after the Settings confirmation naming the account.
                                if (CloudRuntime.cleanup.value.running > 0) {
                                    showModeMessage("Cloud cleanup is still running. Try again when it finishes.")
                                } else if (CloudRuntime.hasPendingCleanup(applicationContext)) {
                                    CloudRuntime.retryPendingCleanup(applicationContext)
                                    showModeMessage("Retrying the unfinished cloud cleanup. Turn on cloud sync again after it finishes.")
                                } else if (LocalVaultProfile.setLocalSelected(this@MainActivity, false)) {
                                    // Firebase and App Check were skipped at startup while Local was selected.
                                    configureAppCheck(this@MainActivity, intent)
                                    localSelected = false
                                } else {
                                    showModeMessage("Could not save the cloud sync setting.")
                                }
                            }
                        )
                        LocalVaultProfile.LaunchMode.FIREBASE_AUTH -> MirrorPersonaAuthGate(
                            onOpenOfflineJournal = { offline = true },
                            onOpenOfflineGrim = { grim = true },
                            onUseLocalProfile = {
                                if (LocalVaultProfile.setLocalSelected(this@MainActivity, true)) {
                                    localSelected = true
                                    // Runs in the process scope, independent of this screen.
                                    CloudRuntime.startEnterLocalMode(applicationContext)
                                } else {
                                    showModeMessage("Could not switch to Local Vault Profile. The setting was not saved.")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MirrorPersonaAuthGate(
    auth: FirebaseAuth = Firebase.auth,
    onOpenOfflineGrim: () -> Unit = {},
    onOpenOfflineJournal: () -> Unit = {},
    onUseLocalProfile: (() -> Unit)? = null
) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(
            onAuthSuccess = {},
            onOpenOfflineJournal = onOpenOfflineJournal,
            onOpenOfflineGrim = onOpenOfflineGrim,
            onUseLocalProfile = onUseLocalProfile
        )
    } else {
        val uid = user.uid
        val displayName = user.displayName?.takeIf { it.isNotBlank() }
            ?: user.email?.substringBefore("@")
            ?: "Mirror Explorer"
        val userEmail = user.email
        val context = LocalContext.current
        val credentialManager = remember(context) { CredentialManager.create(context) }
        val authScope = rememberCoroutineScope()

        key(uid) {
            LaunchedEffect(uid) { CheckInScheduler.syncSchedules(context.applicationContext) }
            val personaVm: PersonaViewModel = viewModel(
                key = "persona_$uid",
                factory = PersonaViewModel.Factory
            )
            val analysisVm: JournalAnalysisViewModel = viewModel(
                key = "analysis_$uid",
                factory = JournalAnalysisViewModel.Factory
            )
            val cloudSession by CloudRuntime.session.collectAsState()
            val cloudSessions: com.example.ui.CloudSessionViewModelStore = viewModel(key = "cloud_session_store")
            cloudSessions.attach(context.applicationContext as android.app.Application)
            val cloudSyncVm: CloudSyncViewModel = viewModel(
                viewModelStoreOwner = cloudSessions,
                key = "cloud_" + uid + "_" + cloudSession,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) {
                            "Application must be provided in CreationExtras to instantiate CloudSyncViewModel"
                        }
                        val firestore = CloudRuntime.firestoreForMainActivity(app)
                        val localDao = AppDatabase.getInstance(app).journalDao()
                        CloudSyncViewModel(
                            cloudRepository = FirestoreCloudRepository(firestore),
                            localDao = localDao,
                            currentUserId = uid,
                            userDisplayName = displayName
                        )
                    }
                }
            )

            MirrorPersonaApp(
                viewModel = personaVm,
                journalAnalysisViewModel = analysisVm,
                cloudSyncViewModel = cloudSyncVm,
                userDisplayName = displayName,
                userEmail = userEmail,
                onUseLocalProfile = onUseLocalProfile,
                onSignOut = {
                    signOutFromFirebase(
                        credentialManager = credentialManager,
                        scope = authScope
                    )
                }
            )
        }
    }
}

/**
 * Local Vault Profile: the full app backed only by the device-local Room database
 * (mirror_persona_db, the same store signed-in sessions use locally). No Firebase
 * Auth, App Check, Firestore or CloudSyncViewModel is created here.
 */
@Composable
fun LocalVaultProfileApp(
    firebaseConfigured: Boolean,
    onLeaveLocalProfile: () -> Unit,
    onOpenOfflineJournal: (() -> Unit)? = null,
    onOpenOfflineGrim: (() -> Unit)? = null,
    onSignOutAndClearCloudCache: (() -> Unit)? = null,
    retainedCloudAccount: String? = null
) {
    val personaVm: PersonaViewModel = viewModel(
        key = "persona_local_vault",
        factory = PersonaViewModel.Factory
    )
    val analysisVm: JournalAnalysisViewModel = viewModel(
        key = "analysis_local_vault",
        factory = JournalAnalysisViewModel.Factory
    )
    MirrorPersonaApp(
        viewModel = personaVm,
        journalAnalysisViewModel = analysisVm,
        cloudSyncViewModel = null,
        userDisplayName = "Local Vault Profile",
        userEmail = null,
        onSignOut = null,
        localVaultProfile = true,
        firebaseConfigured = firebaseConfigured,
        onLeaveLocalProfile = onLeaveLocalProfile,
        onOpenOfflineJournal = onOpenOfflineJournal,
        onOpenOfflineGrim = onOpenOfflineGrim,
        onSignOutAndClearCloudCache = onSignOutAndClearCloudCache,
        retainedCloudAccount = retainedCloudAccount
    )
}

sealed class NavigationItem(
    val route: String,
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    object Dashboard : NavigationItem("dashboard", "Home", Icons.Filled.Home, Icons.Outlined.Home)
    object Journal : NavigationItem("journal", "Reflect", Icons.Filled.EditNote, Icons.Outlined.EditNote)
    object Chat : NavigationItem("chat", "Spar", Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline)
    object Personas : NavigationItem("personas", "Studio", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome)
    object Arena : NavigationItem("arena", "Growth", Icons.Filled.EmojiEvents, Icons.Outlined.EmojiEvents)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MirrorPersonaApp(
    viewModel: PersonaViewModel,
    journalAnalysisViewModel: JournalAnalysisViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = JournalAnalysisViewModel.Factory
    ),
    cloudSyncViewModel: CloudSyncViewModel? = null,
    userDisplayName: String? = null,
    userEmail: String? = null,
    onSignOut: (() -> Unit)? = null,
    localVaultProfile: Boolean = false,
    firebaseConfigured: Boolean = true,
    onUseLocalProfile: (() -> Unit)? = null,
    onLeaveLocalProfile: (() -> Unit)? = null,
    onOpenOfflineJournal: (() -> Unit)? = null,
    onOpenOfflineGrim: (() -> Unit)? = null,
    onSignOutAndClearCloudCache: (() -> Unit)? = null,
    retainedCloudAccount: String? = null
) {
    val navController = rememberNavController()
    val items = listOf(
        NavigationItem.Dashboard,
        NavigationItem.Journal,
        NavigationItem.Chat,
        NavigationItem.Personas,
        NavigationItem.Arena
    )

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val persona by viewModel.personaState.collectAsState()
    val growthStats by viewModel.userGrowthStats.collectAsState()
    val currentPersona = persona ?: PersonaState()
    val totalXp = growthStats?.totalXp ?: 120
    val overlayController = rememberOverlayController(personaName = currentPersona.name)

    val isFullScreenOnboarding = currentRoute == "persona_wizard" || currentRoute == "genesis"
    val isVaultRoute = currentRoute == "vault"
    val isMemoryRoute = currentRoute == "memory_vault"
    val isSentimentRoute = currentRoute == "sentiment_dashboard"
    val isSecondarySubRoute = isVaultRoute || isMemoryRoute || isSentimentRoute

    val navigateToPrimaryTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp && !isFullScreenOnboarding

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                if (!isFullScreenOnboarding) {
                    TopAppBar(
                        navigationIcon = {
                            if (isSecondarySubRoute) {
                                IconButton(
                                    onClick = { navController.popBackStack() },
                                    modifier = Modifier.testTag("topbar_back_button")
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        },
                        title = {
                            if (isVaultRoute) {
                                Text(
                                    text = "Privacy & Vault",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else if (isMemoryRoute) {
                                Text(
                                    text = "Memory & Context",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else if (isSentimentRoute) {
                                Text(
                                    text = "Sentiment Dashboard",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                Column {
                                    Text(
                                        text = "Mirror Persona",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${currentPersona.name} • ${currentPersona.domainCategory}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clickable { navigateToPrimaryTab(NavigationItem.Personas.route) }
                                            .testTag("topbar_persona_pill")
                                    )
                                }
                            }
                        },
                        actions = {
                            if (!isSecondarySubRoute) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier
                                        .clickable { navigateToPrimaryTab(NavigationItem.Arena.route) }
                                        .testTag("topbar_xp_pill")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.EmojiEvents,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "$totalXp XP",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = overlayController.onToggleOverlay,
                                    modifier = Modifier.testTag("topbar_overlay_toggle_button")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (overlayController.isOverlayRunning) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else {
                                                    androidx.compose.ui.graphics.Color.Transparent
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Filled.Layers,
                                            contentDescription = stringResource(
                                                if (overlayController.isOverlayRunning) {
                                                    R.string.overlay_topbar_cd_hide
                                                } else {
                                                    R.string.overlay_topbar_cd_show
                                                }
                                            ),
                                            tint = if (overlayController.isOverlayRunning) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = { navController.navigate("sentiment_dashboard") },
                                    modifier = Modifier.testTag("topbar_sentiment_dashboard_button")
                                ) {
                                    Icon(
                                        Icons.Default.Insights,
                                        contentDescription = "Sentiment Dashboard",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }

                                IconButton(
                                    onClick = { navController.navigate("vault") },
                                    modifier = Modifier.testTag("topbar_vault_button")
                                ) {
                                    Icon(
                                        Icons.Default.Settings,
                                        contentDescription = "Settings & Vault",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            },
            bottomBar = {
                if (!isFullScreenOnboarding && !useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 2.dp
                    ) {
                        items.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.title
                                    )
                                },
                                label = {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                selected = selected,
                                alwaysShowLabel = true,
                                onClick = { navigateToPrimaryTab(item.route) },
                                modifier = Modifier.testTag("nav_${item.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Spacer(Modifier.size(12.dp))
                        items.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.title
                                    )
                                },
                                label = { Text(item.title, style = MaterialTheme.typography.labelSmall) },
                                selected = selected,
                                onClick = { navigateToPrimaryTab(item.route) },
                                modifier = Modifier.testTag("nav_${item.route}")
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val contentModifier = when {
                        isFullScreenOnboarding -> Modifier.fillMaxSize()
                        currentRoute == NavigationItem.Personas.route -> Modifier
                            .fillMaxSize()
                            .widthIn(max = 1120.dp)
                        else -> Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp)
                    }

                    NavHost(
                        navController = navController,
                        startDestination = NavigationItem.Dashboard.route,
                        modifier = contentModifier
                    ) {
                        composable(NavigationItem.Dashboard.route) {
                            DashboardScreen(
                                viewModel = viewModel,
                                onNavigateToJournal = { navigateToPrimaryTab(NavigationItem.Journal.route) },
                                onNavigateToChat = { navigateToPrimaryTab(NavigationItem.Chat.route) },
                                onNavigateToPersonas = { navigateToPrimaryTab(NavigationItem.Personas.route) },
                                onNavigateToArena = { navigateToPrimaryTab(NavigationItem.Arena.route) },
                                onNavigateToGenesis = { navController.navigate("genesis") },
                                onNavigateToWizard = { navController.navigate("persona_wizard") },
                                onNavigateToMemoryVault = { navController.navigate("memory_vault") },
                                onNavigateToSentimentDashboard = { navController.navigate("sentiment_dashboard") },
                                isOverlayRunning = overlayController.isOverlayRunning,
                                onToggleOverlay = overlayController.onToggleOverlay,
                                onOpenOverlayControls = { navController.navigate("vault") }
                            )
                        }
                        composable(NavigationItem.Journal.route) {
                            JournalScreen(
                                viewModel = viewModel,
                                analysisViewModel = journalAnalysisViewModel,
                                onNavigateToChatWithPrompt = { prompt ->
                                    viewModel.sendChatMessage(prompt)
                                    navigateToPrimaryTab(NavigationItem.Chat.route)
                                },
                                onNavigateToMemoryVault = { navController.navigate("memory_vault") },
                                onNavigateToSentimentDashboard = { navController.navigate("sentiment_dashboard") }
                            )
                        }
                        composable(NavigationItem.Chat.route) {
                            PersonaChatScreen(
                                viewModel = viewModel,
                                onNavigateToPersonas = { navigateToPrimaryTab(NavigationItem.Personas.route) },
                                onNavigateToMemoryVault = { navController.navigate("memory_vault") }
                            )
                        }
                        composable(NavigationItem.Personas.route) {
                            PersonaStudioScreen(
                                viewModel = viewModel,
                                onNavigateToGenesis = { navController.navigate("genesis") },
                                onNavigateToWizard = { navController.navigate("persona_wizard") },
                                onNavigateToVault = { navController.navigate("vault") }
                            )
                        }
                        composable(NavigationItem.Arena.route) {
                            ArenaGrowthScreen(
                                viewModel = viewModel,
                                onNavigateToJournal = { navigateToPrimaryTab(NavigationItem.Journal.route) },
                                onNavigateToChatWithPrompt = { prompt ->
                                    viewModel.sendChatMessage(prompt)
                                    navigateToPrimaryTab(NavigationItem.Chat.route)
                                }
                            )
                        }
                        composable("sentiment_dashboard") {
                            SentimentDashboardScreen(
                                viewModel = viewModel,
                                onNavigateToJournal = { navigateToPrimaryTab(NavigationItem.Journal.route) },
                                onNavigateToChatWithPrompt = { prompt ->
                                    viewModel.sendChatMessage(prompt)
                                    navigateToPrimaryTab(NavigationItem.Chat.route)
                                }
                            )
                        }
                        composable("vault") {
                            SettingsVaultScreen(
                                viewModel = viewModel,
                                onNavigateToGenesis = { navController.navigate("genesis") },
                                onNavigateToWizard = { navController.navigate("persona_wizard") },
                                cloudSyncViewModel = cloudSyncViewModel,
                                userDisplayName = userDisplayName,
                                userEmail = userEmail,
                                onSignOut = onSignOut,
                                localVaultProfile = localVaultProfile,
                                firebaseConfigured = firebaseConfigured,
                                onUseLocalProfile = onUseLocalProfile,
                                onLeaveLocalProfile = onLeaveLocalProfile,
                                onOpenOfflineJournal = onOpenOfflineJournal,
                                onOpenOfflineGrim = onOpenOfflineGrim,
                                onSignOutAndClearCloudCache = onSignOutAndClearCloudCache,
                                retainedCloudAccount = retainedCloudAccount,
                                isOverlayRunning = overlayController.isOverlayRunning,
                                onToggleOverlay = overlayController.onToggleOverlay
                            )
                        }
                        composable("memory_vault") {
                            MemoryVaultScreen(viewModel = viewModel)
                        }
                        composable("persona_wizard") {
                            PersonaWizardScreen(
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onWizardCompleted = {
                                    navController.navigate(NavigationItem.Dashboard.route) {
                                        popUpTo(NavigationItem.Dashboard.route) { inclusive = true }
                                    }
                                }
                            )
                        }
                        composable("genesis") {
                            PersonaGenesisScreen(
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onCalibrationCompleted = {
                                    navController.navigate(NavigationItem.Dashboard.route) {
                                        popUpTo(NavigationItem.Dashboard.route) { inclusive = true }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
