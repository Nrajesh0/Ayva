/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.util

import android.content.Context
import android.widget.Toast
import com.focusbyrj.app.util.backup.MaintenanceGate

object TemporaryUnlockManager {
    private const val PREF_NAME = "temporary_unlock_prefs"

    private fun boot(context: Context) = android.provider.Settings.Global.getInt(
        context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0)

    /** A single admission covers the penalty and unlock so maintenance cannot split them. */
    internal fun grantSoftUnlock(context: Context, packageName: String, minutes: Int): Boolean {
        if (packageName.isBlank() || packageName == "Unknown") return false
        return try {
            MaintenanceGate.write {
                FocusEconomyManager.applySoftUnlockPenalty()
                grantUnlock(context.applicationContext, packageName, minutes)
            }
            true
        } catch (error: Exception) {
            android.util.Log.w("TemporaryUnlock", "Could not apply soft unlock", error)
            val message = if (MaintenanceGate.recoveryRequired) "Restart Ayva to finish data recovery."
                else if (MaintenanceGate.isBusy) "Try unlocking again after data maintenance."
                else "Could not unlock this app. Try again."
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            false
        }
    }

    @Synchronized
    fun grantUnlock(context: Context, packageName: String, minutes: Int = 5) {
        if (packageName.isBlank() || packageName == "Unknown") return
        val safeMinutes = minutes.coerceIn(1, 1440)
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val expiryTime = android.os.SystemClock.elapsedRealtime() + (safeMinutes * 60 * 1000L)
        prefs.edit().remove("unlock_$packageName").putInt("boot_$packageName", boot(context))
            .putLong("elapsed_$packageName", expiryTime).apply()
    }

    @Synchronized
    fun isUnlocked(context: Context, packageName: String): Boolean {
        if (packageName.isBlank() || packageName == "Unknown") return false
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("elapsed_$packageName")) {
            return prefs.getInt("boot_$packageName", -1) == boot(context) &&
                android.os.SystemClock.elapsedRealtime() < prefs.getSafeLong("elapsed_$packageName", 0L)
        }
        // Old versions stored only a wall-clock deadline. Honor the remaining interval once.
        val remaining = prefs.getSafeLong("unlock_$packageName", 0L) - System.currentTimeMillis()
        if (remaining !in 1..86_400_000L) return false
        prefs.edit().remove("unlock_$packageName").putInt("boot_$packageName", boot(context))
            .putLong("elapsed_$packageName", android.os.SystemClock.elapsedRealtime() + remaining).apply()
        return true
    }

    @Synchronized
    fun revokeUnlock(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove("unlock_$packageName").remove("elapsed_$packageName").remove("boot_$packageName").apply()
    }

    @Synchronized
    fun pruneExpiredUnlocks(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val currentBoot = boot(context)
        val editor = prefs.edit()
        var changed = false
        for ((key, value) in prefs.all) {
            if (key.startsWith("elapsed_") && value is Long) {
                val bootKey = "boot_" + key.removePrefix("elapsed_")
                if (value <= elapsed || prefs.getInt(bootKey, -1) != currentBoot) {
                    editor.remove(key).remove(bootKey)
                    changed = true
                }
            }
            if (key.startsWith("unlock_") && value is Long && value < now) {
                editor.remove(key)
                changed = true
            }
        }
        if (changed) {
            editor.apply()
        }
    }
}
