/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.util.backup.MaintenanceGate
import kotlinx.coroutines.CancellationException

class PackageChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_REMOVED && intent.action != Intent.ACTION_PACKAGE_FULLY_REMOVED) return
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
        val packageName = intent.data?.schemeSpecificPart
        if (packageName.isNullOrBlank() || packageName == context.packageName) return
        val request = OneTimeWorkRequestBuilder<RemovedPackageWorker>()
            .setInputData(workDataOf("package" to packageName))
            .build()
        val broadcast = goAsync()
        try {
            val enqueued = WorkManager.getInstance(context)
                .enqueueUniqueWork("removed-package:$packageName", ExistingWorkPolicy.REPLACE, request)
                .result
            enqueued.addListener({
                try {
                    enqueued.get()
                } catch (error: Exception) {
                    android.util.Log.w("PackageChangeReceiver", "Could not queue package cleanup", error)
                } finally {
                    broadcast?.finish()
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (error: IllegalStateException) {
            broadcast?.finish()
            android.util.Log.w("PackageChangeReceiver", "Could not queue package cleanup", error)
        }
    }
}

class RemovedPackageWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? FocusApplication ?: return Result.failure()
        val packageName = inputData.getString("package") ?: return Result.failure()
        return try {
            MaintenanceGate.shared {
                val removed = try {
                    app.packageManager.getApplicationInfo(packageName, 0)
                    false
                } catch (_: PackageManager.NameNotFoundException) {
                    true
                }
                if (removed) app.repository.removeBoundaryPackages(setOf(packageName))
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("PackageChangeReceiver", "Package cleanup deferred", error)
            Result.retry()
        }
    }
}
