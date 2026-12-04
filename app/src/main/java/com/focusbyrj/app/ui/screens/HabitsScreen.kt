/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.ui.screens

import com.focusbyrj.app.ui.tours.*

import androidx.activity.compose.BackHandler
import android.app.TimePickerDialog
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.focusbyrj.app.data.Habit
import com.focusbyrj.app.data.frequency
import com.focusbyrj.app.data.HabitDaySummary
import com.focusbyrj.app.data.HabitRepository
import com.focusbyrj.app.data.HabitType
import com.focusbyrj.app.data.HabitWithProgress
import com.focusbyrj.app.ui.viewmodels.HabitViewModel
import com.focusbyrj.app.util.FocusEconomyManager
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(
    habitViewModel: HabitViewModel,
    onBack: (() -> Unit)? = null,
    initialOpenCreate: Boolean = false,
    onOpenCreateHandled: (() -> Unit)? = null
) {
    val habitsWithProgress by habitViewModel.habitsWithProgress.collectAsStateWithLifecycle()
    val economyProfile by FocusEconomyManager.profileFlow.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    var showEditorSheet by remember { mutableStateOf(initialOpenCreate) }
    var editingHabit by remember { mutableStateOf<Habit?>(null) }
    var savingHabit by remember { mutableStateOf(false) }
    LaunchedEffect(initialOpenCreate) {
        if (initialOpenCreate) {
            if (!showEditorSheet) {
                editingHabit = null
                showEditorSheet = true
            }
            onOpenCreateHandled?.invoke()
        }
    }
    var habitToDelete by remember { mutableStateOf<Habit?>(null) }
    var showFreezeDialog by remember { mutableStateOf(false) }

    val completedCount = habitsWithProgress.count { !it.habit.isPaused && it.habit.frequency.scheduled(java.time.LocalDate.now()) && it.isCompletedToday }
    val totalCount = habitsWithProgress.count { !it.habit.isPaused && it.habit.frequency.scheduled(java.time.LocalDate.now()) }
    val overallRatio = if (totalCount > 0) completedCount.toFloat() / totalCount.toFloat() else 0f

    val habitTour = rememberSpotlightTour(AppTours.habits)
    SpotlightTour(habitTour, enabled = !showEditorSheet && editingHabit == null && habitToDelete == null && !showFreezeDialog)
    Scaffold(
        modifier = Modifier.pauseTourOnInteraction(habitTour),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Habits & Rhythms",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.5).sp
                            ),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (totalCount == 0) "Build lasting consistency" else "$completedCount of $totalCount completed today",
                            style = MaterialTheme.typography.labelSmall.copy(
                                letterSpacing = 0.1.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    // Streak Freeze Shield Pill
                    Surface(
                        onClick = { showFreezeDialog = true },
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF0284C7).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🛡️", fontSize = 13.sp)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "${economyProfile.streakFreezes}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFF0284C7)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // Minimal Apple-style Circular Plus Button
                    Surface(
                        onClick = {
                            editingHabit = null
                            showEditorSheet = true
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(38.dp).spotlightTarget(habitTour, "habit_add")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "New Habit",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Overall Daily Summary Card
            item {
                HabitProgressHeroCard(
                    completedCount = completedCount,
                    totalCount = totalCount,
                    progressRatio = overallRatio,
                    longestActiveStreak = habitsWithProgress.filter { it.habit.frequency.mode != "WEEKLY" }.maxOfOrNull { it.currentStreak } ?: 0,
                    totalCompletionsAllTime = habitsWithProgress.sumOf { it.totalCompletionsAllTime }
                )
            }

            // 2. Preset Quick Picks (if user has few habits or wants inspiration)
            if (totalCount < 3) {
                item {
                    HabitPresetsRow(
                        onSelectPreset = { preset ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            habitViewModel.addHabit(preset)
                        }
                    )
                }
            }

            // 3. List of Active Habits
            if (habitsWithProgress.isEmpty()) {
                item {
                    EmptyHabitsCard(
                        onAddClick = {
                            editingHabit = null
                            showEditorSheet = true
                        }
                    )
                }
            } else {
                items(habitsWithProgress, key = { it.habit.id }) { item ->
                    if (item.habit.frequency.mode != "DAILY") Text(
                        if (item.habit.frequency.mode == "WEEKLY") "${item.weeklyCompletedDays}/${item.habit.frequency.weeklyTarget} days this week · ${item.currentStreak} consistent weeks"
                        else item.habit.frequency.label + if (!item.habit.frequency.scheduled(java.time.LocalDate.now())) " · Rest day" else "",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    HabitCard(
                        item = item,
                        onIncrement = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            habitViewModel.incrementProgress(item.habit)
                        },
                        onDecrement = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            habitViewModel.decrementProgress(item.habit)
                        },
                        onEdit = {
                            editingHabit = item.habit
                            showEditorSheet = true
                        },
                        onPauseToggle = { habitViewModel.setPaused(item.habit, !item.habit.isPaused) },
                        onDelete = {
                            habitToDelete = item.habit
                        }
                    )
                }
            }
        }
    }

    // Edit / Create Habit Bottom Sheet
    if (showEditorSheet) {
        HabitEditorBottomSheet(
            habit = editingHabit,
            onDismiss = {
                if (!savingHabit) {
                    showEditorSheet = false
                    editingHabit = null
                }
            },
            onSave = save@{ habitToSave, stored ->
                if (savingHabit) return@save
                savingHabit = true
                val saved = {
                    stored()
                    showEditorSheet = false
                    editingHabit = null
                }
                val job = if (editingHabit == null) habitViewModel.addHabit(habitToSave, saved)
                    else habitViewModel.updateHabit(habitToSave, saved)
                job.invokeOnCompletion { coroutineScope.launch { savingHabit = false } }
            }
        )
    }

    if (savingHabit) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Saving habit") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {}
        )
    }

    // Delete Confirmation Dialog
    habitToDelete?.let { habit ->
        AlertDialog(
            onDismissRequest = { habitToDelete = null },
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    "Delete Habit?",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Text(
                    "Are you sure you want to remove \"${habit.title}\"? All historical streak logs for this habit will be deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        habitViewModel.deleteHabit(habit)
                        habitToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { habitToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Streak Freeze Vault Dialog
    if (showFreezeDialog) {
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { showFreezeDialog = false },
            shape = RoundedCornerShape(28.dp),
            icon = { Text("🛡️", fontSize = 38.sp) },
            title = {
                Text(
                    text = "Streak Freeze Vault",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp
                    ),
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "A Streak Freeze automatically protects your streak from breaking if you miss your habits tomorrow.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Active Shields",
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${economyProfile.streakFreezes} Available",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color(0xFF0284C7)
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "Current Gold",
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${economyProfile.gold} 🪙",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color(0xFFF59E0B)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Cost: 150 Gold per shield",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val success = com.focusbyrj.app.ui.components.runUserDataWrite(context) {
                            FocusEconomyManager.buyStreakFreeze(150)
                        }
                        if (success == true) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    enabled = economyProfile.gold >= 150,
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text("Buy (+1 Shield)", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showFreezeDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
fun HabitProgressHeroCard(
    completedCount: Int,
    totalCount: Int,
    progressRatio: Float,
    longestActiveStreak: Int,
    totalCompletionsAllTime: Int = 0
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progressRatio,
        animationSpec = tween(600),
        label = "heroProgress"
    )

    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f

    // Theme adaptive colors: darker inset panels in dark themes, soft inset in light themes
    val cardOuterBg = if (isDark) Color(0xFF0F1218) else cs.surface
    val cardOuterBorder = if (isDark) cs.outlineVariant.copy(alpha = 0.25f) else cs.outline.copy(alpha = 0.22f)
    val panelBg = if (isDark) Color(0xFF090A0E) else cs.surfaceVariant.copy(alpha = 0.65f)
    val panelBorder = if (isDark) Color(0xFF1B1E26) else cs.outlineVariant.copy(alpha = 0.28f)
    val ringTrackColor = if (isDark) Color(0xFF1E222A) else Color(0xFFE2E8F0)
    val ringArcColor = if (isDark) Color.White else cs.primary
    val watermarkColor = if (isDark) Color.White.copy(alpha = 0.045f) else Color.Black.copy(alpha = 0.04f)

    val remainingProtocols = (totalCount - completedCount).coerceAtLeast(0)
    val disciplineRank = when {
        longestActiveStreak >= 30 -> "Top 1% discipline"
        longestActiveStreak >= 14 -> "Top 5% cadence"
        longestActiveStreak >= 7 -> "Top 10% discipline"
        longestActiveStreak > 0 -> "Building momentum"
        else -> "Cadence starting"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = cardOuterBg,
        border = BorderStroke(1.dp, cardOuterBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // LEFT PANEL: CURRENT BEST STREAK / CADENCE
            Surface(
                modifier = Modifier.weight(1.15f),
                shape = RoundedCornerShape(16.dp),
                color = panelBg,
                border = BorderStroke(1.dp, panelBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 13.dp)
                ) {
                    // Dot + Header
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isDark) Color(0xFFE2E8F0) else cs.onSurface)
                        )
                        Text(
                            text = "CURRENT BEST STREAK",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                letterSpacing = 0.5.sp
                            ),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = disciplineRank,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp
                        ),
                        color = cs.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // Large Number with Watermark #01
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        // Background Watermark
                        Text(
                            text = "#01",
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            ),
                            color = watermarkColor,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 4.dp, bottom = 2.dp)
                        )

                        // Foreground Value
                        Row(
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(
                                text = "$longestActiveStreak",
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = cs.onSurface
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                                Text(
                                    text = "DAYS",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                                    ),
                                    color = cs.onSurface
                                )
                                Text(
                                    text = "CADENCE",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        letterSpacing = 1.sp
                                    ),
                                    color = cs.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Sub-telemetry: All-Time Completions
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "$totalCompletionsAllTime TOTAL",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.5.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            ),
                            color = Color(0xFF10B981)
                        )
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                color = cs.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                        )
                        Text(
                            text = "ALL-TIME RITUALS",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            ),
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            // RIGHT PANEL: DAILY CHARGE & CIRCULAR PROGRESS
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp),
                color = panelBg,
                border = BorderStroke(1.dp, panelBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 13.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Header Row: DAILY CHARGE + Pill Badge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "DAILY CHARGE",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                letterSpacing = 0.5.sp
                            ),
                            color = cs.onSurface
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isDark) Color(0xFF1E232B) else Color(0xFFE2E8F0)
                        ) {
                            Text(
                                text = "$completedCount/$totalCount",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.5.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                                ),
                                color = cs.onSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Circular Progress Ring
                    Box(
                        modifier = Modifier.size(66.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(66.dp)) {
                            val strokeWidth = 5.dp.toPx()
                            // Background ring track
                            drawCircle(
                                color = ringTrackColor,
                                style = Stroke(width = strokeWidth)
                            )
                            // Active progress arc
                            if (animatedProgress > 0f) {
                                drawArc(
                                    color = ringArcColor,
                                    startAngle = -90f,
                                    sweepAngle = (animatedProgress * 360f).coerceAtLeast(1f),
                                    useCenter = false,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                                )
                            }
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${(animatedProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                                ),
                                color = cs.onSurface
                            )
                            Text(
                                text = if (animatedProgress >= 1f) "SYNCED" else "ACTIVE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 7.5.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    letterSpacing = 0.5.sp
                                ),
                                color = cs.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Bottom Caption
                    Text(
                        text = when {
                            totalCount == 0 -> "NO PROTOCOLS SET"
                            remainingProtocols == 0 -> "ALL PROTOCOLS SYNCED"
                            else -> "$remainingProtocols PROTOCOL${if (remainingProtocols == 1) "" else "S"} REMAINING"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 8.5.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            letterSpacing = 0.5.sp
                        ),
                        color = if (remainingProtocols == 0 && totalCount > 0) Color(0xFF10B981) else cs.onSurfaceVariant.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun HabitPresetsRow(onSelectPreset: (Habit) -> Unit) {
    val presets = remember { HabitRepository.getPresetHabits() }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "QUICK START PRESETS",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                fontSize = 10.sp
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
        )

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) {
            items(presets) { preset ->
                Surface(
                    onClick = { onSelectPreset(preset) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(preset.iconEmoji, fontSize = 14.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = preset.title,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.1).sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = "Add",
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HabitCard(
    item: HabitWithProgress,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPauseToggle: () -> Unit = {}
) {
    val habit = item.habit
    val context = LocalContext.current
    val isDone = item.isCompletedToday
    val habitColor = remember(habit.colorHex) {
        try {
            Color(android.graphics.Color.parseColor(habit.colorHex))
        } catch (_: Exception) {
            Color(0xFF0284C7)
        }
    }
    var showMenu by remember { mutableStateOf(false) }

    val animatedProgress by animateFloatAsState(
        targetValue = item.progressFraction,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
        label = "itemProgress"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDone) 0.28f else 0.18f),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    if (isDone) habitColor.copy(alpha = 0.55f) else habitColor.copy(alpha = 0.25f),
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.08f)
                )
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            // Main Interactive Row: [Icon + Info] ... [Tactile Smart Ring / Pill]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left Zone: Glowing Squircle Orb + Habit Title & Pill Badges
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 2026 Chromatic Orb
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.radialGradient(
                                    listOf(
                                        habitColor.copy(alpha = 0.25f),
                                        habitColor.copy(alpha = 0.06f)
                                    )
                                )
                            )
                            .border(1.dp, habitColor.copy(alpha = 0.32f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(habit.iconEmoji, fontSize = 19.sp)
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = habit.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.3).sp,
                                    fontSize = 15.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (item.currentStreak > 0 && item.habit.frequency.mode != "WEEKLY") {
                                Surface(
                                    shape = CircleShape,
                                    color = if (item.streakFrozenToday) Color(0xFF0284C7).copy(alpha = 0.14f) else Color(0xFFF97316).copy(alpha = 0.14f),
                                    border = BorderStroke(0.7.dp, if (item.streakFrozenToday) Color(0xFF38BDF8).copy(alpha = 0.35f) else Color(0xFFF97316).copy(alpha = 0.35f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(if (item.streakFrozenToday) "🛡️" else "🔥", fontSize = 9.sp)
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text(
                                            text = "${item.currentStreak}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp
                                            ),
                                            color = if (item.streakFrozenToday) Color(0xFF0284C7) else Color(0xFFEA580C)
                                        )
                                    }
                                }
                            }
                        }

                        val scheduleInfo = when (habit.type) {
                            HabitType.ONCE_DAILY -> {
                                val hr = habit.fixedReminderHour
                                val min = String.format(Locale.US, "%02d", habit.fixedReminderMinute)
                                val amPm = if (hr >= 12) "PM" else "AM"
                                val displayHr = if (hr % 12 == 0) 12 else hr % 12
                                "Daily • $displayHr:$min $amPm"
                            }
                            HabitType.INTERVAL_WINDOW -> {
                                "Every ${habit.formattedInterval} • ${habit.formattedWindow}"
                            }
                        }

                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = if (habit.isPaused) "Paused · reminders off" else scheduleInfo,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                letterSpacing = (-0.1).sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Right Zone: 2026 Interactive Radial Tap Target + Quick Overflow Menu
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Tactile Radial Progress Button
                    Surface(
                        onClick = onIncrement,
                        enabled = !habit.isPaused,
                        shape = RoundedCornerShape(16.dp),
                        color = if (isDone) habitColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isDone) habitColor.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Mini Radial Meter inside the button
                            Box(
                                modifier = Modifier.size(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Canvas(modifier = Modifier.size(20.dp)) {
                                    val strokeWidth = 2.6.dp.toPx()
                                    // Track
                                    drawCircle(
                                        color = habitColor.copy(alpha = 0.18f),
                                        style = Stroke(width = strokeWidth)
                                    )
                                    // Arc
                                    drawArc(
                                        color = habitColor,
                                        startAngle = -90f,
                                        sweepAngle = (animatedProgress * 360f).coerceAtLeast(1f),
                                        useCenter = false,
                                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                                    )
                                }

                                if (isDone) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = habitColor,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }

                            Text(
                                text = if (isDone) "Done" else "${item.completedToday}/${item.targetToday}",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    letterSpacing = (-0.2).sp
                                ),
                                color = if (isDone) habitColor else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Options Dropdown Menu Anchor
                    Box {
                        IconButton(
                            onClick = { showMenu = true },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = "Options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(15.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            if (item.completedToday > 0) {
                                DropdownMenuItem(
                                    text = { Text("Undo 1 log (rewards stay)") },
                                    enabled = !habit.isPaused,
                                    onClick = {
                                        showMenu = false
                                        onDecrement()
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Remove, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (habit.isPaused) "Resume habit" else "Pause habit") },
                                onClick = { showMenu = false; onPauseToggle() },
                                leadingIcon = { Text(if (habit.isPaused) "▶" else "Ⅱ", fontSize = 16.sp) }
                            )
                            DropdownMenuItem(
                                text = { Text("Edit Habit") },
                                onClick = {
                                    showMenu = false
                                    onEdit()
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Preview Floating Nudge") },
                                enabled = !habit.isPaused,
                                onClick = {
                                    showMenu = false
                                    com.focusbyrj.app.service.HabitFloatingOverlayManager.showHabitOverlay(
                                        context = context,
                                        habit = habit,
                                        completedCount = item.completedToday,
                                        targetCount = habit.targetPerDay,
                                        currentStreak = item.currentStreak
                                    )
                                },
                                leadingIcon = {
                                    Text("✨", fontSize = 15.sp)
                                }
                            )
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            DropdownMenuItem(
                                text = { Text("Delete Habit", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    showMenu = false
                                    onDelete()
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            )
                        }
                    }
                }
            }

            // Bottom 2026 Micro-Heat Sparkline (Slim, glowing 7-day pill strip)
            if (item.weeklyHistory.isNotEmpty()) {
                Spacer(modifier = Modifier.height(9.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // 7 Compact Laser Pills
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item.weeklyHistory.forEach { daySummary ->
                            val isCompleted = daySummary.isCompleted
                            val isPartial = daySummary.completedCount > 0 && !isCompleted
                            val isToday = daySummary.isToday

                            val pillColor = when {
                                isCompleted -> habitColor
                                isPartial -> habitColor.copy(alpha = 0.45f)
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 15.dp, height = 5.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(pillColor)
                                        .then(
                                            if (isToday) Modifier.border(0.9.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(3.dp))
                                            else Modifier
                                        )
                                )

                                Text(
                                    text = daySummary.dayOfWeekLetter,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 8.5.sp,
                                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                                    ),
                                    color = if (isToday) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                )
                            }
                        }
                    }

                    // Trailing Analytics Summary
                    Text(
                        text = "${item.totalCompletionsAllTime} total logs",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = (-0.1).sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyHabitsCard(onAddClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Text("🌱", fontSize = 32.sp)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "No Habits Yet",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Track hydration, reading, stretching, or daily focus with clean gentle reminders.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onAddClick,
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create First Habit", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun HabitEditorBottomSheet(habit: Habit?, onDismiss: () -> Unit, onSave: (Habit, () -> Unit) -> Unit) {
    var reset by remember { mutableIntStateOf(0) }
    key(reset) { HabitEditorBottomSheetContent(habit, onDismiss, onSave, onReset = { reset++ }) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HabitEditorBottomSheetContent(
    habit: Habit?,
    onDismiss: () -> Unit,
    onSave: (Habit, () -> Unit) -> Unit,
    onReset: () -> Unit
) {
    val context = LocalContext.current
    val draftKey = habit?.let { "habit:${it.id}:${it.createdAt}" } ?: "habit:0:0"
    val legacyKey = habit?.let { "habit:${it.id}:${it.hashCode()}" }
    val draftStore = com.focusbyrj.app.ui.components.rememberEditorDraft(draftKey, previousKeys = listOfNotNull(legacyKey))
    val restored = remember(draftStore) { draftStore.read() }
    var title by remember(draftStore) { mutableStateOf(restored.optString("title", habit?.title ?: "")) }
    var description by remember(draftStore) { mutableStateOf(restored.optString("description", habit?.description ?: "")) }
    var iconEmoji by remember(draftStore) { mutableStateOf(restored.optString("iconEmoji", habit?.iconEmoji ?: "🥤")) }
    var colorHex by remember(draftStore) { mutableStateOf(restored.optString("colorHex", habit?.colorHex ?: "#0284C7")) }
    var type by remember(draftStore) { mutableStateOf(runCatching { HabitType.valueOf(restored.getString("type")) }.getOrDefault(habit?.type ?: HabitType.INTERVAL_WINDOW)) }
    var frequency by remember(draftStore) { mutableStateOf(com.focusbyrj.app.data.HabitFrequency.read(restored.optString("frequencyJson", habit?.frequencyJson.orEmpty()))) }
    var targetPerDay by remember(draftStore) { mutableIntStateOf(restored.optInt("targetPerDay", habit?.targetPerDay ?: 6)) }

    var windowStartHour by remember(draftStore) { mutableIntStateOf(restored.optInt("windowStartHour", habit?.windowStartHour ?: 8)) }
    var windowStartMinute by remember(draftStore) { mutableIntStateOf(restored.optInt("windowStartMinute", habit?.windowStartMinute ?: 0)) }
    var windowEndHour by remember(draftStore) { mutableIntStateOf(restored.optInt("windowEndHour", habit?.windowEndHour ?: 20)) }
    var windowEndMinute by remember(draftStore) { mutableIntStateOf(restored.optInt("windowEndMinute", habit?.windowEndMinute ?: 0)) }

    val activeWindowMinutes by remember {
        derivedStateOf {
            com.focusbyrj.app.data.HabitIntervalRules.windowMinutes(
                windowStartHour, windowStartMinute, windowEndHour, windowEndMinute
            )
        }
    }

    val initialIntervalMins = habit?.let { it.intervalHours * 60 + it.intervalMinutes }
        ?: ((if (20 > 8) (20 - 8) * 60 else 12 * 60) / 6) // default 120m = 2h

    var intervalHours by remember(draftStore) { mutableIntStateOf(restored.optInt("intervalHours", initialIntervalMins / 60)) }
    var intervalMinutes by remember(draftStore) { mutableIntStateOf(restored.optInt("intervalMinutes", initialIntervalMins % 60)) }

    var fixedHour by remember(draftStore) { mutableIntStateOf(restored.optInt("fixedHour", habit?.fixedReminderHour ?: 9)) }
    var fixedMinute by remember(draftStore) { mutableIntStateOf(restored.optInt("fixedMinute", habit?.fixedReminderMinute ?: 0)) }

    fun autoSplitInterval(target: Int) {
        val step = com.focusbyrj.app.data.HabitIntervalRules.intervalForTarget(activeWindowMinutes, target)
        intervalHours = step / 60
        intervalMinutes = step % 60
    }

    fun onTargetChanged(newTarget: Int) {
        val clamped = newTarget.coerceIn(1, 24)
        targetPerDay = clamped
        autoSplitInterval(clamped)
    }

    fun onIntervalStep(direction: Int) {
        val clamped = com.focusbyrj.app.data.HabitIntervalRules.stepInterval(
            intervalHours * 60 + intervalMinutes, direction, activeWindowMinutes
        )
        intervalHours = clamped / 60
        intervalMinutes = clamped % 60
        targetPerDay = com.focusbyrj.app.data.HabitIntervalRules.targetForInterval(activeWindowMinutes, clamped)
    }

    var selectedCategoryIndex by remember { mutableIntStateOf(0) }

    val activeColor = remember(colorHex) {
        try {
            Color(android.graphics.Color.parseColor(colorHex))
        } catch (_: Exception) {
            Color(0xFF0284C7)
        }
    }

    val emojiCategories = remember {
        listOf(
            "Popular" to listOf("🥤", "🧋", "🧊", "🌊", "💊", "🧘", "🏃", "🏋️", "⚡", "🧠", "🎯", "📖", "🌙", "😴", "☀️", "✨"),
            "🥤 Drinks" to listOf("🥤", "🧋", "🧊", "🌊", "🫖", "☕", "🍵", "🍶", "🥥", "🥑", "🫐", "🍓", "🥗", "🍎", "🥦", "🍳"),
            "🧘 Health" to listOf("🧘", "🏃", "🏋️", "🚴", "🚶", "🧗", "🏊", "🤸", "💪", "🛹", "💊", "🧪", "🩺", "🩹", "🫀"),
            "⚡ Focus" to listOf("⚡", "🧠", "🎯", "📖", "✍️", "💻", "🎧", "💡", "🚀", "♟️", "🎨", "🎸", "📚", "📝", "🔬"),
            "🌙 Daily" to listOf("🌙", "😴", "🛌", "🚿", "🪥", "🧴", "🪴", "🐕", "🐈", "☀️", "🌅", "🕯️", "🧹", "⏰", "✨")
        )
    }

    val displayedEmojis = remember(selectedCategoryIndex) {
        emojiCategories[selectedCategoryIndex].second
    }

    val colors = listOf(
        "#0284C7", "#3B82F6", "#6366F1", "#8B5CF6", "#A855F7",
        "#EC4899", "#F43F5E", "#F97316", "#EAB308", "#10B981", "#14B8A6", "#06B6D4"
    )

    com.focusbyrj.app.ui.components.PersistEditorDraft(draftStore, org.json.JSONObject().put("title", title).put("description", description).put("iconEmoji", iconEmoji).put("colorHex", colorHex).put("type", type.name).put("frequencyJson", frequency.json()).put("targetPerDay", targetPerDay).put("windowStartHour", windowStartHour).put("windowStartMinute", windowStartMinute).put("windowEndHour", windowEndHour).put("windowEndMinute", windowEndMinute).put("intervalHours", intervalHours).put("intervalMinutes", intervalMinutes).put("fixedHour", fixedHour).put("fixedMinute", fixedMinute))

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        com.focusbyrj.app.ui.components.KeyboardFirstBackHandler(onDismiss)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header Row: Title on Left, Action on Right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (habit == null) "New Habit" else "Edit Habit",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Button(
                    onClick = {
                        if (title.isNotBlank()) {
                            val newHabit = (habit ?: Habit(title = "")).copy(
                                title = title.trim(),
                                description = description.trim(),
                                iconEmoji = iconEmoji,
                                colorHex = colorHex,
                                type = type,
                                targetPerDay = targetPerDay,
                                frequencyJson = frequency.json(),
                                intervalHours = intervalHours,
                                intervalMinutes = intervalMinutes,
                                fixedReminderHour = fixedHour,
                                fixedReminderMinute = fixedMinute,
                                windowStartHour = windowStartHour,
                                windowStartMinute = windowStartMinute,
                                windowEndHour = windowEndHour,
                                windowEndMinute = windowEndMinute
                            )
                            onSave(newHabit, draftStore::discard)
                        }
                    },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = activeColor,
                        contentColor = Color.White,
                        disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (habit == null) "Create" else "Save",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (restored.length() > 0) com.focusbyrj.app.ui.components.DraftRestoredBanner(onDiscard = { draftStore.discard(); onReset() })
            // Title Input Field
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Title") },
                placeholder = { Text("e.g. Hydrate & Glow") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Details / Motivation Field
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Details (Optional)") },
                placeholder = { Text("Motivation or notes") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                maxLines = 2
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Icon & Category Section
            Text(
                text = "Icon & Category",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = activeColor
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                emojiCategories.forEachIndexed { idx, (catName, _) ->
                    FilterChip(
                        selected = selectedCategoryIndex == idx,
                        onClick = { selectedCategoryIndex = idx },
                        label = { Text(catName, style = MaterialTheme.typography.labelMedium) },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Selected Category Emoji Row
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(displayedEmojis) { emoji ->
                    val isSelected = iconEmoji == emoji
                    Surface(
                        onClick = { iconEmoji = emoji },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) activeColor.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 0.8.dp,
                            color = if (isSelected) activeColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f)
                        ),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(emoji, fontSize = 18.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Schedule Rhythm Category
            Text(
                text = "Schedule Rhythm",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = activeColor
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = type == HabitType.ONCE_DAILY,
                    onClick = {
                        type = HabitType.ONCE_DAILY
                        targetPerDay = 1
                    },
                    label = { Text("Once Daily") },
                    shape = RoundedCornerShape(12.dp)
                )

                FilterChip(
                    selected = type == HabitType.INTERVAL_WINDOW,
                    onClick = {
                        type = HabitType.INTERVAL_WINDOW
                        if (targetPerDay <= 1) targetPerDay = 6
                    },
                    label = { Text("Interval Window") },
                    shape = RoundedCornerShape(12.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Rhythm Settings Row (Matching Due Date & Time / Settings Row pattern)
            if (type == HabitType.ONCE_DAILY) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Reminder Time",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    TextButton(
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, h, m ->
                                    fixedHour = h
                                    fixedMinute = m
                                },
                                fixedHour,
                                fixedMinute,
                                false
                            ).show()
                        }
                    ) {
                        val hrStr = if (fixedHour % 12 == 0) "12" else "${fixedHour % 12}"
                        val amPm = if (fixedHour >= 12) "PM" else "AM"
                        Text(
                            text = "$hrStr:${String.format(Locale.US, "%02d", fixedMinute)} $amPm",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = activeColor
                            )
                        )
                    }
                }
            } else {
                val currentTotalMins = intervalHours * 60 + intervalMinutes
                val intervalDisplay = when {
                    intervalHours > 0 && intervalMinutes > 0 -> "Every ${intervalHours}h ${intervalMinutes}m"
                    intervalHours > 0 -> "Every ${intervalHours}h"
                    else -> "Every ${intervalMinutes}m"
                }

                val windowHours = activeWindowMinutes / 60
                val windowMinsRem = activeWindowMinutes % 60
                val windowDurationText = if (windowMinsRem > 0) "${windowHours}h ${windowMinsRem}m" else "${windowHours}h"

                val autoPartMins = (activeWindowMinutes / targetPerDay.coerceAtLeast(1)).coerceAtLeast(5)
                val autoH = autoPartMins / 60
                val autoM = autoPartMins % 60
                val autoPartText = when {
                    autoH > 0 && autoM > 0 -> "${autoH}h ${autoM}m"
                    autoH > 0 -> "${autoH}h"
                    else -> "${autoM}m"
                }
                val isAutoSynced = (currentTotalMins == autoPartMins)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Repeat Frequency",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            onClick = { onIntervalStep(-1) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Remove, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                        Text(
                            intervalDisplay,
                            modifier = Modifier.padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = activeColor
                            )
                        )
                        Surface(
                            onClick = { onIntervalStep(1) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Daily Target",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            onClick = { onTargetChanged(targetPerDay - 1) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Remove, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                        Text(
                            "$targetPerDay times",
                            modifier = Modifier.padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = activeColor
                            )
                        )
                        Surface(
                            onClick = { onTargetChanged(targetPerDay + 1) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Auto-cut calculation banner
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = activeColor.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, activeColor.copy(alpha = 0.22f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "⚡",
                                fontSize = 12.sp
                            )
                            Text(
                                text = "$windowDurationText window cut into $targetPerDay parts (~$autoPartText each)",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!isAutoSynced) {
                            Surface(
                                onClick = { autoSplitInterval(targetPerDay) },
                                shape = RoundedCornerShape(6.dp),
                                color = activeColor,
                                modifier = Modifier.padding(start = 6.dp)
                            ) {
                                Text(
                                    text = "Auto-Split",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    ),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Active Window",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                TimePickerDialog(
                                    context,
                                    { _, h, m ->
                                        windowStartHour = h
                                        windowStartMinute = m
                                        autoSplitInterval(targetPerDay)
                                    },
                                    windowStartHour,
                                    windowStartMinute,
                                    false
                                ).show()
                            }
                        ) {
                            val startHr = if (windowStartHour % 12 == 0) 12 else windowStartHour % 12
                            val startAmPm = if (windowStartHour >= 12) "PM" else "AM"
                            val startMin = String.format(Locale.US, "%02d", windowStartMinute)
                            Text(
                                text = "$startHr:$startMin $startAmPm",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = activeColor
                                )
                            )
                        }

                        Text(
                            "→",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )

                        TextButton(
                            onClick = {
                                TimePickerDialog(
                                    context,
                                    { _, h, m ->
                                        windowEndHour = h
                                        windowEndMinute = m
                                        autoSplitInterval(targetPerDay)
                                    },
                                    windowEndHour,
                                    windowEndMinute,
                                    false
                                ).show()
                            }
                        ) {
                            val endHr = if (windowEndHour % 12 == 0) 12 else windowEndHour % 12
                            val endAmPm = if (windowEndHour >= 12) "PM" else "AM"
                            val endMin = String.format(Locale.US, "%02d", windowEndMinute)
                            Text(
                                text = "$endHr:$endMin $endAmPm",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = activeColor
                                )
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Color Theme Palette
            Text(
                text = "Color Theme",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = activeColor
            )

            Spacer(modifier = Modifier.height(8.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(colors) { hex ->
                    val color = Color(android.graphics.Color.parseColor(hex))
                    val isSelected = colorHex.equals(hex, ignoreCase = true)

                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(
                                width = if (isSelected) 2.5.dp else 0.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                shape = CircleShape
                            )
                            .clickable { colorHex = hex },
                            contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                            )
                        }
                    }
                }
            }

            com.focusbyrj.app.ui.components.HabitFrequencyEditor(frequency) { frequency = it }
            Spacer(modifier = Modifier.height(28.dp))

            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        val newHabit = (habit ?: Habit(title = "")).copy(
                            title = title.trim(),
                            description = description.trim(),
                            iconEmoji = iconEmoji,
                            colorHex = colorHex,
                            type = type,
                            targetPerDay = targetPerDay,
                                frequencyJson = frequency.json(),
                            intervalHours = intervalHours,
                            intervalMinutes = intervalMinutes,
                            fixedReminderHour = fixedHour,
                            fixedReminderMinute = fixedMinute,
                            windowStartHour = windowStartHour,
                            windowStartMinute = windowStartMinute,
                            windowEndHour = windowEndHour,
                            windowEndMinute = windowEndMinute
                        )
                        onSave(newHabit, draftStore::discard)
                    }
                },
                enabled = title.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = activeColor,
                    contentColor = Color.White,
                    disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(
                    imageVector = if (habit == null) Icons.Filled.Add else Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (habit == null) "Create Habit" else "Save Changes",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}
