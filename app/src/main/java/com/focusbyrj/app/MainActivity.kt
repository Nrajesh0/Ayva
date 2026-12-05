/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app

import com.focusbyrj.app.ui.tours.*

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextOverflow
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.focusbyrj.app.ui.navigation.settingsDestinations
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import com.focusbyrj.app.ui.screens.notes.NotesScreen
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.focusbyrj.app.data.bills.BillCycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.focusbyrj.app.service.FocusBlockerService
import com.focusbyrj.app.ui.components.FocusBottomBar
import com.focusbyrj.app.ui.components.SetupPermissionsDialog
import com.focusbyrj.app.ui.navigation.MainNavigation
import com.focusbyrj.app.ui.navigation.MainLaunchRequest
import com.focusbyrj.app.ui.navigation.Screen
import com.focusbyrj.app.ui.screens.AccountScreen
import com.focusbyrj.app.ui.screens.AddRestrictionScreen
import com.focusbyrj.app.ui.screens.DashboardScreen
import com.focusbyrj.app.ui.screens.SchedulesScreen
import com.focusbyrj.app.ui.screens.SecurityScreen
import com.focusbyrj.app.ui.screens.SettingsScreen
import com.focusbyrj.app.ui.screens.SubscriptionScreen
import com.focusbyrj.app.ui.theme.BorderGlass
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import com.focusbyrj.app.ui.viewmodels.FocusViewModel
import com.focusbyrj.app.ui.viewmodels.FocusViewModelFactory
import com.focusbyrj.app.ui.viewmodels.TaskViewModel
import com.focusbyrj.app.ui.viewmodels.TaskViewModelFactory
import com.focusbyrj.app.util.FocusEconomyManager
import com.focusbyrj.app.util.FocusStatsManager
import com.focusbyrj.app.util.PermissionUtils
import com.focusbyrj.app.util.ProfileAvatarManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import com.focusbyrj.app.ui.screens.bills.walletCardTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.focusbyrj.app.util.EconomyEvent

class MainActivity : FragmentActivity() {

    lateinit var viewModel: FocusViewModel
    lateinit var taskViewModel: com.focusbyrj.app.ui.viewmodels.TaskViewModel
    lateinit var habitViewModel: com.focusbyrj.app.ui.viewmodels.HabitViewModel

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: android.content.Intent?) {
        if (com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired || (application as FocusApplication).startupRecoveryPending || !::viewModel.isInitialized || intent == null) return
        val request = MainLaunchRequest.consume(intent) ?: return
        if (com.focusbyrj.app.util.backup.MaintenanceGate.busy.value) {
            android.widget.Toast.makeText(this, "Wait for the data operation to finish, then try again.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        when {
            request.noteId != null -> viewModel.triggerOpenNote(request.noteId)
            request.newNote != null -> viewModel.triggerOpenNewNote(request.newNote)
            request.voiceNote -> viewModel.triggerOpenVoiceNote()
            else -> {
                viewModel.triggerNavigation(request.route)
                if (request.openEditor) viewModel.triggerOpenAddDialog(request.route)
            }
        }
        if (request.invalidDestination) android.widget.Toast.makeText(this,
            "That destination is unavailable. Opened Focus.", android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if ((application as FocusApplication).startupRecoveryPending || com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired) {
            showRecoveryGate()
            return
        }
        TourPreferences(this).initialize(existingInstall =
            getSharedPreferences("focus_app_prefs", Context.MODE_PRIVATE).contains("has_seen_permission_onboarding") ||
                packageManager.getPackageInfo(packageName, 0).let { it.firstInstallTime != it.lastUpdateTime })
        enableEdgeToEdge()

        // Apply Anti-Screenshot / FLAG_SECURE protection dynamically based on user preference (defaults to false / off)
        updateSecureWindowFlags()

        val app = application as FocusApplication
        val vm: FocusViewModel by viewModels {
            FocusViewModelFactory(app.repository, app)
        }
        viewModel = vm

        val tvm: com.focusbyrj.app.ui.viewmodels.TaskViewModel by viewModels {
            com.focusbyrj.app.ui.viewmodels.TaskViewModelFactory(app.taskRepository, app)
        }
        taskViewModel = tvm

        val hvm: com.focusbyrj.app.ui.viewmodels.HabitViewModel by viewModels {
            com.focusbyrj.app.ui.viewmodels.HabitViewModelFactory(app.habitRepository, app)
        }
        habitViewModel = hvm

        kotlin.runCatching { FocusBlockerService.startService(this) }
        kotlin.runCatching { com.focusbyrj.app.service.BubbleService.startIfEnabled(this) }
        kotlin.runCatching { com.focusbyrj.app.util.CompletedTaskHistoryManager.purgeExpiredCompletedTasks(this) }
        // onResume queues one durable reminder restoration, shared with alarm-access
        // broadcasts. Do not also deliver overdue reminders from a parallel startup path.
        kotlin.runCatching { com.focusbyrj.app.widget.TodoWidgetProvider.updateAllWidgets(this) }
        kotlin.runCatching { com.focusbyrj.app.widget.NoteWidgetProvider.updateAllWidgets(this) }

        if (savedInstanceState == null) handleIncomingIntent(intent)

        setContent {
            FocusByRjTheme {
                val maintaining by com.focusbyrj.app.util.backup.MaintenanceGate.busy.collectAsStateWithLifecycle()
                val recoveryNeeded by com.focusbyrj.app.util.backup.MaintenanceGate.recoveryNeeded.collectAsStateWithLifecycle()
                var recoveryPinned by remember { mutableStateOf(false) }
                LaunchedEffect(recoveryNeeded, maintaining) {
                    if (recoveryNeeded && !maintaining) recoveryPinned = true
                    if (!recoveryNeeded) recoveryPinned = false
                }
                val recoveryBlocked = recoveryNeeded && (!maintaining || recoveryPinned)
                var restoreNotice by remember {
                    mutableStateOf(com.focusbyrj.app.util.backup.RestoreNotice.forStartup())
                }
                LaunchedEffect(maintaining, recoveryNeeded) {
                    if (maintaining || recoveryNeeded) viewModel.cancelPendingLaunchRequests()
                }
                val canHandleRequests = !maintaining && !recoveryNeeded && restoreNotice == null
                androidx.compose.runtime.CompositionLocalProvider(LocalToursAllowed provides canHandleRequests) {
                    MainAppScreen(
                        viewModel = viewModel,
                        taskViewModel = taskViewModel,
                        habitViewModel = habitViewModel,
                        requestsAllowed = canHandleRequests,
                        forceSecure = maintaining || recoveryNeeded || restoreNotice != null
                    )
                }
                if (!maintaining && !recoveryBlocked) restoreNotice?.let { notice ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { /* Acknowledge explicitly so the result is not missed. */ },
                        title = { Text(notice.first) }, text = { Text(notice.second, modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) },
                        confirmButton = { androidx.compose.material3.TextButton(onClick = {
                            runCatching { com.focusbyrj.app.util.backup.RestoreNotice.acknowledge(this@MainActivity) }
                            restoreNotice = null
                        }) { Text("Got it") } }
                    )
                }
                com.focusbyrj.app.ui.components.DataMaintenanceSurface(
                    maintaining = maintaining, recoveryBlocked = recoveryBlocked,
                    onRecovered = { restoreNotice = com.focusbyrj.app.util.backup.RestoreNotice.forStartup() },
                    onClose = { finish() }
                )
            }
        }
    }

    /** No repositories, view models or ordinary startup actions while recovery is incomplete. */
    private fun showRecoveryGate() {
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            androidx.compose.material3.MaterialTheme {
                var retrying by remember { mutableStateOf(false) }
                var failed by remember { mutableStateOf(false) }
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {},
                    title = { Text("Recovery needs attention") },
                    text = { Text(if (failed) "Recovery could not finish. Free device storage if needed, then retry. Keep your backup file; do not clear app data."
                        else "An interrupted restore needs recovery before you can use the app. Your encrypted recovery journal was kept. Keep your backup file and do not clear app data.") },
                    confirmButton = { androidx.compose.material3.TextButton(enabled = !retrying, onClick = {
                        retrying = true
                        lifecycleScope.launch {
                            try {
                                if ((application as FocusApplication).retryStartupRecovery()) recreate()
                                else failed = true
                            } finally { retrying = false }
                        }
                    }) { Text(if (retrying) "Recovering…" else "Retry recovery") } },
                    dismissButton = { androidx.compose.material3.TextButton(enabled = !retrying, onClick = { finish() }) { Text("Close") } }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if ((application as FocusApplication).startupRecoveryPending || com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired) return
        updateSecureWindowFlags()
        lifecycleScope.launch {
            try {
                com.focusbyrj.app.util.AlarmPermissionRecovery.reconcile(applicationContext)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                android.util.Log.w("MainActivity", "Could not queue alarm recovery; will retry on resume", error)
            }
        }
        // Regranting overlay permission should recover the bubble independently
        // of usage-access polling or a full Activity recreation.
        kotlin.runCatching { com.focusbyrj.app.service.BubbleService.startIfEnabled(this) }
        kotlin.runCatching { com.focusbyrj.app.util.CompletedTaskHistoryManager.purgeExpiredCompletedTasks(this) }
        kotlin.runCatching { com.focusbyrj.app.widget.TodoWidgetProvider.updateAllWidgets(this) }
        kotlin.runCatching { com.focusbyrj.app.widget.NoteWidgetProvider.updateAllWidgets(this) }
    }

    @Volatile
    private var isSensitiveSurfaceActive = false

    fun updateSecureWindowFlags(isSensitive: Boolean = isSensitiveSurfaceActive) {
        isSensitiveSurfaceActive = isSensitive
        try {
            val prefs = getSharedPreferences("focus_prefs", Context.MODE_PRIVATE)
            val isSecurePrefEnabled = prefs.getBoolean("secure_recents", false)
            val shouldProtect = isSecurePrefEnabled || isSensitive
            if (shouldProtect) {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                window.setHideOverlayWindows(shouldProtect)
            }
        } catch (_: Exception) {}
    }

    override fun onStop() {
        super.onStop()
        // Global vault access locks immediately. A scoped picker-return grant has its own short deadline.
        kotlin.runCatching { com.focusbyrj.app.data.note.ArchiveVaultSecurity.lockForBackground() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainTopBar(
    title: String,
    isDashboard: Boolean = false,
    showBack: Boolean = false,
    activeStreakDays: Int,
    economyProfile: com.focusbyrj.app.util.UserProfile,
    navController: NavController,
    navigationTour: SpotlightState? = null
) {
    TopAppBar(
        title = {
            if (isDashboard) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_icon),
                        contentDescription = "RuN App Logo",
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                    )
                    Text(
                        text = "RuN",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            letterSpacing = 0.5.sp
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            } else {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        },
        navigationIcon = {
            if (showBack) {
                Box(
                    modifier = Modifier
                        .padding(start = 12.dp, end = 4.dp)
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                        .clickable { navController.popBackStack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        },
        actions = {
            // Live Streak Flame Pill
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        navController.navigate(Screen.Account.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🔥", fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "${activeStreakDays}d",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Interactive Profile Avatar Ring -> Opens full-page Preferences & Settings Hub
            val avatarRes = ProfileAvatarManager.getAvatarImageRes(economyProfile.selectedAvatar, economyProfile.avatarTier)
            val avatarBorder = ProfileAvatarManager.getAvatarBorderColor(economyProfile.selectedAvatar, economyProfile.avatarTier)

            Box(
                modifier = Modifier
                    .padding(start = 8.dp, end = 12.dp)
                    .size(36.dp)
                    .spotlightTarget(navigationTour, "settings")
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.8.dp, avatarBorder, CircleShape)
                    .clickable {
                        navController.navigate(Screen.PreferencesHub.route) {
                            launchSingleTop = true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = avatarRes),
                    contentDescription = "Settings & Preferences",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp)
                        .clip(CircleShape)
                )
            }
        },
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun MainAppScreen(
    viewModel: FocusViewModel, 
    taskViewModel: com.focusbyrj.app.ui.viewmodels.TaskViewModel,
    habitViewModel: com.focusbyrj.app.ui.viewmodels.HabitViewModel,
    requestsAllowed: Boolean = true,
    forceSecure: Boolean = false
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val visibleEntries by navController.visibleEntries.collectAsStateWithLifecycle()
    val currentDestination = navBackStackEntry?.destination
    val notesViewModel: com.focusbyrj.app.ui.screens.notes.NotesViewModel = androidx.lifecycle.viewmodel.compose.viewModel()

    val context = LocalContext.current
    val activity = remember(context) {
        var ctx = context
        while (ctx is android.content.ContextWrapper) {
            if (ctx is MainActivity) break
            ctx = ctx.baseContext
        }
        ctx as? MainActivity
    }
    // Outgoing screens remain visible until their navigation animation finishes.
    val isSensitiveRoute = forceSecure || MainNavigation.isSensitive(currentDestination?.route) ||
        visibleEntries.any { MainNavigation.isSensitive(it.destination.route) }
    LaunchedEffect(isSensitiveRoute, activity) {
        activity?.updateSecureWindowFlags(isSensitiveRoute)
    }

    val pendingRoute by viewModel.pendingNavigationRoute.collectAsStateWithLifecycle()
    val pendingOpenAdd by viewModel.pendingOpenAddDialog.collectAsStateWithLifecycle()
    val launchRequestSerial by viewModel.launchRequestSerial.collectAsStateWithLifecycle()
    val pendingOpenNoteId by viewModel.pendingOpenNoteId.collectAsStateWithLifecycle()
    val pendingOpenNewNote by viewModel.pendingOpenNewNote.collectAsStateWithLifecycle()
    val pendingOpenVoiceNote by viewModel.pendingOpenVoiceNote.collectAsStateWithLifecycle()
    val voiceInputRequested by viewModel.voiceInputRequested.collectAsStateWithLifecycle()

    val openEditor by notesViewModel.editingState.collectAsStateWithLifecycle()
    val recording by notesViewModel.recordingState.collectAsStateWithLifecycle()
    LaunchedEffect(launchRequestSerial, openEditor?.sessionId, recording.isSessionOpen, requestsAllowed) {
        if (!requestsAllowed) return@LaunchedEffect
        // Read commands at dispatch time: collected flows may briefly describe a consumed request.
        val noteId = viewModel.pendingOpenNoteId.value
        val hasRequest = noteId != null || viewModel.pendingOpenNewNote.value != null
        val editor = notesViewModel.editingState.value
        if (hasRequest && (noteId == null || noteId != editor?.originalId)) {
            if (notesViewModel.recordingState.value.isSessionOpen) {
                android.widget.Toast.makeText(context, "Finish your current recording first. Your work is kept.", android.widget.Toast.LENGTH_LONG).show()
            } else if (editor != null) notesViewModel.closeEditor()
        }
    }
    LaunchedEffect(pendingOpenNoteId, pendingOpenNewNote, pendingOpenVoiceNote, openEditor?.sessionId, recording.isSessionOpen, requestsAllowed, launchRequestSerial, currentDestination?.route) {
        if (!requestsAllowed || currentDestination == null) return@LaunchedEffect
        val noteId = viewModel.pendingOpenNoteId.value
        val newNote = viewModel.pendingOpenNewNote.value
        val voiceNote = viewModel.pendingOpenVoiceNote.value
        val editor = notesViewModel.editingState.value
        val recordingOpen = notesViewModel.recordingState.value.isSessionOpen
        if (noteId != null && noteId == editor?.originalId) {
            viewModel.pendingNoteReturnRoute.value?.let(notesViewModel::setReturnRouteOnClose)
            viewModel.clearOpenNote()
            return@LaunchedEffect
        }
        if (voiceNote && (editor != null || recordingOpen)) {
            viewModel.clearOpenVoiceNote()
            if (!recordingOpen) android.widget.Toast.makeText(context,
                "Finish your current note, then tap the recording shortcut again.", android.widget.Toast.LENGTH_LONG).show()
            return@LaunchedEffect
        }
        if (editor == null && !recordingOpen) {
            if ((noteId != null || newNote != null || voiceNote) && navController.currentDestination?.route != Screen.Empty.route) {
                navController.navigate(Screen.Empty.route) { launchSingleTop = true }
            }
            when {
                noteId != null -> {
                    val returnRoute = viewModel.pendingNoteReturnRoute.value
                    viewModel.clearOpenNote()
                    notesViewModel.openNoteById(noteId, returnRoute = returnRoute)
                }
                newNote != null -> {
                    viewModel.clearOpenNewNote()
                    notesViewModel.openNewNote(asChecklist = newNote)
                }
                voiceNote -> {
                    viewModel.clearOpenVoiceNote()
                    // The Notes owner requests microphone permission before recording.
                    viewModel.requestVoiceInput()
                }
            }
        }
    }

    LaunchedEffect(pendingRoute, requestsAllowed, launchRequestSerial, currentDestination?.route) {
        if (!requestsAllowed || currentDestination == null) return@LaunchedEffect
        viewModel.pendingNavigationRoute.value?.let { requested ->
            val route = MainNavigation.destination(requested) ?: Screen.Dashboard.route
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                // Restoring this destination can also restore the previous bill's route argument.
                restoreState = route != Screen.Account.route && !MainNavigation.isBillDetail(route)
            }
            viewModel.clearNavigation()
        }
    }

    val items = MainNavigation.tabs

    val scope = rememberCoroutineScope()
    val isSessionActive by viewModel.isSessionActive.collectAsStateWithLifecycle()
    val economyProfile by FocusEconomyManager.profileFlow.collectAsStateWithLifecycle()
    val focusStats by FocusStatsManager.statsFlow.collectAsStateWithLifecycle()
    val drillProfile by com.focusbyrj.app.util.AptitudeManager.profileFlow.collectAsStateWithLifecycle()
    val streakSource by com.focusbyrj.app.util.StreakManager.streakSourceFlow.collectAsStateWithLifecycle()
    val activeStreakDays = when (streakSource) {
        com.focusbyrj.app.util.StreakSource.DRILL -> drillProfile.currentStreak
        com.focusbyrj.app.util.StreakSource.FOCUS -> focusStats.currentStreak
    }

    val prefs = remember { context.getSharedPreferences("focus_app_prefs", Context.MODE_PRIVATE) }
    val hasSeenOnboarding = remember { prefs.getBoolean("has_seen_permission_onboarding", false) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    
    val permissionState by com.focusbyrj.app.ui.components.rememberDevicePermissions()
    val hasUsageStats = com.focusbyrj.app.util.DevicePermission.USAGE in permissionState.granted
    val hasOverlay = com.focusbyrj.app.util.DevicePermission.OVERLAY in permissionState.granted
    val isBatteryUnrestricted = com.focusbyrj.app.util.DevicePermission.BATTERY in permissionState.granted
    val hasNotifications = com.focusbyrj.app.util.DevicePermission.NOTIFICATIONS in permissionState.granted
    val allConfigured = permissionState.ready

    var showSetupDialog by remember { mutableStateOf(!hasSeenOnboarding && !allConfigured) }
    val navigationTour = rememberSpotlightTour(AppTours.navigation)
    val focusTour = rememberSpotlightTour(AppTours.focus)
    val tourPreferences = rememberTourPreferences()
    LaunchedEffect(currentDestination?.route) {
        val replay = AppTours.replayable.find { it.id == tourPreferences.replayId }
        if (replay != null && currentDestination?.route != null && currentDestination?.route != replay.route)
            tourPreferences.cancelReplay()
    }
    val toursSafe = !showSetupDialog && !isSessionActive && currentDestination?.route == Screen.Dashboard.route
    TourWelcome(enabled = toursSafe)
    SpotlightTour(navigationTour, enabled = toursSafe)
    SpotlightTour(focusTour, enabled = toursSafe)

    var currentEconomyEvent by remember { mutableStateOf<EconomyEvent?>(null) }
    
    androidx.compose.runtime.LaunchedEffect(Unit) {
        FocusEconomyManager.economyEvents.collect { event ->
            currentEconomyEvent = event
            delay(4000)
            currentEconomyEvent = null
            delay(500)
        }
    }



    if (showSetupDialog) {
        SetupPermissionsDialog(
            hasUsageStats = hasUsageStats,
            hasOverlay = hasOverlay,
            isBatteryUnrestricted = isBatteryUnrestricted,
            hasNotifications = hasNotifications,
            hasExactAlarms = com.focusbyrj.app.util.DevicePermission.ALARMS in permissionState.granted,
            onDismiss = {
                prefs.edit().putBoolean("has_seen_permission_onboarding", true).apply()
                showSetupDialog = false
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().pauseTourOnInteraction(navigationTour).pauseTourOnInteraction(focusTour),
        containerColor = MaterialTheme.colorScheme.background,

            bottomBar = {
                val hideBottomBarRoutes = listOf(
                    Screen.Schedules.route,
                    Screen.AddRestriction.route,
                    Screen.Security.route,
                    Screen.Settings.route,
                    Screen.BubbleSettings.route,
                    Screen.Subscription.route,
                    Screen.Habits.route,
                    Screen.PreferencesHub.route
                )
                val notesEditingState by notesViewModel.editingState.collectAsStateWithLifecycle()
                val isEditingNote = currentDestination?.route == Screen.Empty.route && notesEditingState != null
                if (currentDestination?.route !in hideBottomBarRoutes && currentDestination?.route?.startsWith("settings_") != true &&
                    currentDestination?.route?.startsWith("bills/") != true && !isSessionActive && !isEditingNote) {
                    FocusBottomBar(
                        items = items,
                        currentDestination = currentDestination,
                        navController = navController,
                        itemModifier = { screen -> Modifier.spotlightTarget(navigationTour, "tab_${screen.route}") }
                    )
                }
            },
            floatingActionButton = {
                if (currentDestination?.route == Screen.Dashboard.route) {
                    FloatingActionButton(
                        onClick = { navController.navigate(Screen.AddRestriction.route) },
                        modifier = Modifier.spotlightTarget(focusTour, "add_boundary"),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(18.dp),
                        elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(
                            defaultElevation = 3.dp,
                            pressedElevation = 6.dp
                        )
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add Restriction")
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                val defaultStartTab = remember {
                    val saved = prefs.getString("default_start_tab", null)
                        ?: context.getSharedPreferences("focus_prefs", Context.MODE_PRIVATE).getString("default_start_tab", Screen.Dashboard.route)
                        ?: Screen.Dashboard.route
                    MainNavigation.launchTab(saved)
                }
                val startDest = defaultStartTab

                SharedTransitionLayout(Modifier.fillMaxSize()) {
                val sharedCards = this
                NavHost(
                    navController = navController,
                    startDestination = startDest,
                    enterTransition = {
                        scaleIn(
                            initialScale = 0.96f,
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = FastOutSlowInEasing
                            )
                        ) + fadeIn(
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = LinearOutSlowInEasing
                            )
                        )
                    },
                    exitTransition = {
                        fadeOut(
                            animationSpec = tween(
                                durationMillis = 180,
                                easing = FastOutLinearInEasing
                            )
                        )
                    },
                    popEnterTransition = {
                        scaleIn(
                            initialScale = 0.96f,
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = FastOutSlowInEasing
                            )
                        ) + fadeIn(
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = LinearOutSlowInEasing
                            )
                        )
                    },
                    popExitTransition = {
                        fadeOut(
                            animationSpec = tween(
                                durationMillis = 180,
                                easing = FastOutLinearInEasing
                            )
                        )
                    }
                ) {
                composable(Screen.Dashboard.route) {
                    val restrictions by viewModel.combinedRestrictions.collectAsStateWithLifecycle()
                    val schedules by viewModel.schedules.collectAsStateWithLifecycle()
                    val timeRemaining by viewModel.timeRemaining.collectAsStateWithLifecycle()
                    val initialTime by viewModel.initialTime.collectAsStateWithLifecycle()
                    val habitsWithProgress by habitViewModel.habitsWithProgress.collectAsStateWithLifecycle()

                    Column(modifier = Modifier.fillMaxSize()) {
                        if (!isSessionActive) {
                            MainTopBar(
                                title = "RuN",
                                isDashboard = true,
                                navigationTour = navigationTour,
                                activeStreakDays = activeStreakDays,
                                economyProfile = economyProfile,
                                navController = navController
                            )
                        }
                        DashboardScreen(
                            restrictions = restrictions,
                            schedules = schedules,
                            habits = habitsWithProgress,
                            onToggle = { app -> viewModel.toggleRestriction(app) },
                            onDelete = { app -> viewModel.deleteRestriction(app) },
                            onDeleteMany = { apps -> viewModel.deleteBoundaries(apps) },
                            onUpdate = { app -> viewModel.updateRestriction(app) },
                            isSessionActive = isSessionActive,
                            timeRemaining = timeRemaining,
                            initialTime = initialTime,
                            onToggleSession = { viewModel.toggleFocusSession() },
                            onSetTime = { time -> viewModel.setTimeRemaining(time) },
                            onOpenRoutines = {
                                navController.navigate(Screen.Schedules.route) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenHabits = {
                                navController.navigate(Screen.Habits.route) {
                                    launchSingleTop = true
                                }
                            },
                            onHabitIncrement = { habit ->
                                habitViewModel.incrementProgress(habit)
                            }
                        )
                    }
                }
                composable(Screen.Empty.route) {
                    NotesScreen(
                        viewModel = notesViewModel,
                        voiceInputRequested = requestsAllowed && voiceInputRequested,
                        onVoiceInputHandled = { viewModel.clearVoiceInput() },
                        activeStreakDays = activeStreakDays,
                        onOpenAccount = {
                            navController.navigate(Screen.PreferencesHub.route) {
                                launchSingleTop = true
                            }
                        },
                        onNavigateToDashboard = {
                            navController.navigate(Screen.Dashboard.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onNavigateToTodos = {
                            navController.navigate(Screen.Todos.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onNavigateToRoute = { route ->
                            navController.navigate(route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
                composable(Screen.Schedules.route) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        MainTopBar(
                            title = "Routines",
                            isDashboard = false,
                            showBack = true,
                            activeStreakDays = activeStreakDays,
                            economyProfile = economyProfile,
                            navController = navController
                        )
                        SchedulesScreen(viewModel)
                    }
                }
                composable(Screen.Account.route) {
                    AccountScreen(
                        navController = navController,
                        onLockPrivateVault = { notesViewModel.lockVault() },
                        onOpenNote = { noteId ->
                            viewModel.triggerOpenNote(noteId, returnRoute = Screen.Account.route)
                        }
                    )
                }

                composable(Screen.Bills.route) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        MainTopBar(
                            title = "Bills",
                            activeStreakDays = activeStreakDays,
                            economyProfile = economyProfile,
                            navController = navController
                        )
                        com.focusbyrj.app.ui.screens.bills.BillsScreen(
                            open = { id, cycle -> navController.navigate(MainNavigation.billItem(id, cycle)) },
                            library = { navController.navigate("bills/library/${it.name}") },
                            add = { navController.navigate("bills/add/${it.name}") },
                        )
                    }
                }
                composable("bills/library/{kind}") { entry ->
                    val kind = com.focusbyrj.app.data.bills.BillKind.valueOf(checkNotNull(entry.arguments?.getString("kind")))
                    com.focusbyrj.app.ui.screens.bills.BillsLibrary(
                        kind,
                        back = { navController.popBackStack() },
                        add = { navController.navigate("bills/add/${kind.name}") },
                        open = { navController.navigate(MainNavigation.billItem(it)) },
                        cardTransition = { sharedCards.walletCardTransition(it, this) },
                    )
                }
                composable("bills/add/{kind}") { entry ->
                    val kind = com.focusbyrj.app.data.bills.BillKind.valueOf(checkNotNull(entry.arguments?.getString("kind")))
                    com.focusbyrj.app.ui.screens.bills.BillEditor(kind, onAdded = { id ->
                        navController.navigate(MainNavigation.billItem(id)) {
                            popUpTo(entry.destination.id) { inclusive = true }
                        }
                    }) { navController.popBackStack() }
                }
                composable("bills/edit/{id}") { entry ->
                    com.focusbyrj.app.ui.screens.bills.ExistingBillEditor(checkNotNull(entry.arguments?.getString("id"))) {
                        navController.popBackStack()
                    }
                }
                composable(MainNavigation.BILL_ITEM, arguments = listOf(navArgument("cycle") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                })) { entry ->
                    val id = checkNotNull(entry.arguments?.getString("id"))
                    com.focusbyrj.app.ui.screens.bills.BillDetail(
                        id,
                        back = { navController.popBackStack() },
                        edit = { navController.navigate("bills/edit/$id") },
                        open = { navController.navigate(MainNavigation.billItem(it)) },
                        cardTransition = { sharedCards.walletCardTransition(it, this) },
                        reminderCycle = entry.arguments?.getString("cycle")?.let(BillCycle::parse),
                    )
                }
                composable(Screen.AddRestriction.route) {
                    AddRestrictionScreen(navController, viewModel)
                }
                settingsDestinations(
                    nav = navController,
                    onSetup = { showSetupDialog = true },
                    onDataRestored = { notesViewModel.refreshVaultStatus() },
                    vaultContent = { com.focusbyrj.app.ui.screens.PrivateVaultSettingsScreen(navController, notesViewModel) }
                )
                composable(Screen.Todos.route) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        MainTopBar(
                            title = "Todos",
                            isDashboard = false,
                            activeStreakDays = activeStreakDays,
                            economyProfile = economyProfile,
                            navController = navController
                        )
                        com.focusbyrj.app.ui.screens.TodosScreen(
                            taskViewModel, 
                            initialOpenAdd = requestsAllowed && pendingOpenAdd == Screen.Todos.route,
                            onOpenAddHandled = { viewModel.clearOpenAddDialog() }
                        )
                    }
                }
                composable(Screen.Habits.route) {
                    com.focusbyrj.app.ui.screens.HabitsScreen(
                        habitViewModel = habitViewModel,
                        onBack = { navController.popBackStack() },
                        initialOpenCreate = requestsAllowed && pendingOpenAdd == Screen.Habits.route,
                        onOpenCreateHandled = { viewModel.clearOpenAddDialog() }
                    )
                }
                }
            }
            
            // Economy Popup - Limited to Profile / Account tab only
            AnimatedVisibility(
                visible = currentEconomyEvent != null && currentDestination?.route == Screen.Account.route,
                enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp).padding(horizontal = 16.dp)
            ) {
                currentEconomyEvent?.let { event ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
                            .padding(16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val iconRes = when (event) {
                                is EconomyEvent.AchievementUnlocked -> R.drawable.ic_achievement_century_club // generic for now if none provided
                                is EconomyEvent.RewardsEarned -> R.drawable.ic_achievement_wealthy
                            }
                            
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha=0.2f))
                                    .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = iconRes),
                                    contentDescription = null,
                                    tint = Color.Unspecified,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            
                            Spacer(modifier = Modifier.width(16.dp))
                            
                            Column {
                                when (event) {
                                    is EconomyEvent.AchievementUnlocked -> {
                                        Text("Achievement Unlocked!", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(event.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                                    }
                                    is EconomyEvent.RewardsEarned -> {
                                        Text(event.source, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text("+${event.xp} XP  •  +${event.gold} Gold", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

