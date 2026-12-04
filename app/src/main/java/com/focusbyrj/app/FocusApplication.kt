/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app

import android.app.Application
import androidx.room.Room
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.focusbyrj.app.data.AppRepository
import com.focusbyrj.app.data.FocusDatabase
import com.focusbyrj.app.data.TaskRepository
import com.focusbyrj.app.data.note.DatabaseKeyProvider
import com.focusbyrj.app.util.backup.AutoBackupScheduler
import com.focusbyrj.app.data.PreservingSqlCipherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

class FocusApplication : Application(), ImageLoaderFactory {
    
    internal val openedPreferenceNames = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
        openedPreferenceNames.add(name)
        return com.focusbyrj.app.util.backup.MaintenancePreferences(super.getSharedPreferences(name, mode))
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(com.focusbyrj.app.util.crypto.EncryptedMediaFetcher.Factory())
                add(com.focusbyrj.app.util.crypto.NoteThumbnailFetcher.Factory())
            }
            .respectCacheHeaders(false)
            .build()
    }
    
    private val startupRecoveryRetry = kotlinx.coroutines.sync.Mutex()
    @Volatile var startupRecoveryPending: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        runCatching { com.focusbyrj.app.data.note.CaptureCleanupWorker.clean(this) }
        com.focusbyrj.app.util.diagnostics.AppLogger.init(this)
        com.focusbyrj.app.util.diagnostics.CrashHandler.init(this)
        try {
            System.loadLibrary("sqlcipher")
        } catch (t: Throwable) {
            android.util.Log.e("FocusApplication", "Failed to load SQLCipher libs early", t)
        }
        // Complete or roll back an interrupted restore before managers or workers can write.
        try {
            kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                com.focusbyrj.app.util.backup.RestoreJournal.recover(this@FocusApplication)
                com.focusbyrj.app.util.backup.RestoreNotice.onStartup(this@FocusApplication)
            }
        } catch (error: Exception) {
            com.focusbyrj.app.util.backup.MaintenanceGate.requireRecovery()
            startupRecoveryPending = true
            android.util.Log.e("FocusApplication", "Startup recovery retained; normal initialization deferred", error)
            return
        }
        initializeAfterRecovery()
    }

    suspend fun retryStartupRecovery(): Boolean = startupRecoveryRetry.withLock {
        val initialize = startupRecoveryPending
        if (!initialize && !com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired) return@withLock true
        try {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                com.focusbyrj.app.util.backup.RestoreJournal.consistent(this@FocusApplication) {
                    com.focusbyrj.app.util.backup.RestoreNotice.onStartup(this@FocusApplication)
                }
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            com.focusbyrj.app.util.backup.MaintenanceGate.requireRecovery()
            return@withLock false
        }
        kotlinx.coroutines.withContext(Dispatchers.Main) {
            if (initialize) {
                initializeAfterRecovery()
                startupRecoveryPending = false
            }
        }
        true
    }

    private fun initializeAfterRecovery() {
        com.focusbyrj.app.util.AppThemeManager.init(this)
        com.focusbyrj.app.util.LicenseManager.init(this)
        com.focusbyrj.app.util.FocusEconomyManager.init(this)
        com.focusbyrj.app.util.FocusStatsManager.init(this)
        com.focusbyrj.app.util.FocusSessionManager.restore(this)
        com.focusbyrj.app.util.AptitudeManager.init(this)
        com.focusbyrj.app.util.DailyQuestManager.init(this)
        com.focusbyrj.app.util.CustomCategoryManager.init(this)
        com.focusbyrj.app.util.BubbleChatManager.init(this)
        com.focusbyrj.app.util.AppIconManager.init(this)
        com.focusbyrj.app.util.StreakManager.init(this)
        com.focusbyrj.app.data.drill.DrillSessionRepository.init(this)
        com.focusbyrj.app.service.HabitReceiver.createHabitNotificationChannel(this)
        com.focusbyrj.app.util.ReminderPrivacy.refreshActive(this)
        com.focusbyrj.app.util.AyvaAlertCategory.createNotificationChannels(this)
        com.focusbyrj.app.service.UnifiedOverlayCoordinator.restorePending(this)

        try {
            app.rive.runtime.kotlin.core.Rive.init(this)
        } catch (e: Throwable) {
            try {
                app.rive.runtime.kotlin.core.Rive.init(this, app.rive.runtime.kotlin.core.RendererType.Canvas)
            } catch (ex: Throwable) {
                ex.printStackTrace()
            }
        }

        // Warm up Ayva knowledge base and schedule daily rolling auto-backup (7-day retention, internal storage).
        val ioScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
        ioScope.launch {
            try { com.focusbyrj.app.util.RewardDelivery.reconcileRoutines(this@FocusApplication, startNewRuns = false) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("Rewards", "Pending rewards retained for retry", error) }
        }
        ioScope.launch {
            try {
                com.focusbyrj.app.util.LegacyDialogueCleanup.remove(this@FocusApplication)
                com.focusbyrj.app.util.AyvaTalkEngine.warmUp(this@FocusApplication)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("FocusApplication", "Assistant warm-up deferred", error)
            }
        }
        runCatching { com.focusbyrj.app.util.backup.ExportCleanupWorker.schedule(this) }
        AutoBackupScheduler.schedule(this, ioScope)
        runCatching { com.focusbyrj.app.util.backup.AutomaticBackups.schedule(this) }
        runCatching { com.focusbyrj.app.util.WorkSessionReminders.retry(this) }
        runCatching { com.focusbyrj.app.service.BillReminders.start(this) }
    }

    val database by lazy { 
        val instance = try {
            val passphrase = DatabaseKeyProvider.getOrCreatePassphrase(this)
            val factory = PreservingSqlCipherFactory(passphrase)
            Room.databaseBuilder(
                this,
                FocusDatabase::class.java,
                com.focusbyrj.app.data.SecureDatabaseNames.FOCUS
            )
            .openHelperFactory(com.focusbyrj.app.util.backup.MaintenanceOpenHelperFactory(factory))
            .addMigrations(
                FocusDatabase.MIGRATION_1_2,
                FocusDatabase.MIGRATION_2_3,
                FocusDatabase.MIGRATION_3_4,
                FocusDatabase.MIGRATION_1_4,
                FocusDatabase.MIGRATION_2_4,
                FocusDatabase.MIGRATION_4_5,
                FocusDatabase.MIGRATION_1_5,
                FocusDatabase.MIGRATION_5_6,
                FocusDatabase.MIGRATION_1_6,
                FocusDatabase.MIGRATION_6_7,
                FocusDatabase.MIGRATION_1_7,
                FocusDatabase.MIGRATION_7_8,
                FocusDatabase.MIGRATION_1_8,
                FocusDatabase.MIGRATION_8_9,
                FocusDatabase.MIGRATION_7_9,
                FocusDatabase.MIGRATION_1_9,
                FocusDatabase.MIGRATION_9_10,
                FocusDatabase.MIGRATION_8_10,
                FocusDatabase.MIGRATION_7_10,
                FocusDatabase.MIGRATION_1_10,
                FocusDatabase.MIGRATION_10_11,
                FocusDatabase.MIGRATION_9_11,
                FocusDatabase.MIGRATION_8_11,
                FocusDatabase.MIGRATION_7_11,
                FocusDatabase.MIGRATION_1_11,
                FocusDatabase.MIGRATION_11_12,
                FocusDatabase.MIGRATION_1_12,
                FocusDatabase.MIGRATION_12_13,
                FocusDatabase.MIGRATION_13_14,
                FocusDatabase.MIGRATION_14_15, FocusDatabase.MIGRATION_15_16, FocusDatabase.MIGRATION_16_17
            )
            .build()
        } catch (t: Throwable) {
            val isRobolectric = com.focusbyrj.app.util.crypto.TestRuntimeKeys.available
            if (isRobolectric) {
                android.util.Log.w("FocusApplication", "Robolectric test environment detected; utilizing in-memory test database", t)
                Room.inMemoryDatabaseBuilder(this, FocusDatabase::class.java)
                    .openHelperFactory(com.focusbyrj.app.util.backup.MaintenanceOpenHelperFactory())
                    .fallbackToDestructiveMigration()
                    .build()
            } else {
                android.util.Log.e("FocusApplication", "FATAL: Failed to securely initialize SQLCipher FocusDatabase", t)
                throw SecurityException("Database encryption failure: unable to securely initialize SQLCipher FocusDatabase. Fail-closed security enforced.", t)
            }
        }

        instance
    }
    
    val vocabDatabase by lazy { com.focusbyrj.app.data.VocabDatabase.create(this) }

    val repository by lazy { AppRepository(database) }
    val taskRepository by lazy { TaskRepository(database.taskDao()) }
    val habitRepository by lazy { com.focusbyrj.app.data.HabitRepository(database.habitDao()) }
    val vocabRepository by lazy { com.focusbyrj.app.data.VocabRepository(vocabDatabase.vocabDao()) }
}
