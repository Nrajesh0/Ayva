/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.data

import kotlinx.coroutines.flow.Flow
import androidx.room.withTransaction

class AppRepository(private val database: FocusDatabase) {
    private val appRestrictionDao = database.appRestrictionDao()
    private val scheduleDao = database.scheduleDao()
    val allRestrictions: Flow<List<AppRestriction>> = appRestrictionDao.getAllRestrictions()
    fun observeSchedule(id: Int) = scheduleDao.observeSchedule(id)
    suspend fun updateScheduleChecked(schedule: FocusSchedule, expected: FocusSchedule) = scheduleDao.updateChecked(schedule, expected)
    suspend fun deleteScheduleChecked(schedule: FocusSchedule) = scheduleDao.deleteChecked(schedule)

    val allSchedules: Flow<List<FocusSchedule>> = scheduleDao.getAllSchedules()

    suspend fun getRestriction(packageName: String): AppRestriction? {
        return appRestrictionDao.getRestriction(packageName)
    }

    suspend fun toggleRestriction(app: AppRestriction) {
        appRestrictionDao.insertRestriction(app.copy(isRestricted = !app.isRestricted))
    }
    
    suspend fun updateMode(app: AppRestriction, mode: String) {
        appRestrictionDao.insertRestriction(app.copy(mode = mode))
    }
    
    suspend fun saveApp(app: AppRestriction) {
         appRestrictionDao.insertRestriction(app)
    }

    suspend fun deleteRestriction(app: AppRestriction) {
        appRestrictionDao.deleteRestriction(app.packageName)
    }

    suspend fun removeBoundaryPackages(packages: Set<String>) {
        if (packages.isEmpty()) return
        database.withTransaction {
            val schedules = scheduleDao.getAllSchedulesSync()
            for (schedule in schedules) {
                val entries = schedule.appsToBlock.split(",").filter { it.isNotBlank() }
                val kept = entries.filter { it.substringBefore("|").trim() !in packages }
                if (kept.size != entries.size) scheduleDao.insertSchedule(schedule.copy(appsToBlock = kept.joinToString(",")))
            }
            appRestrictionDao.deleteRestrictions(packages.toList())
        }
    }

    suspend fun getScheduleById(id: Int): FocusSchedule? {
        return scheduleDao.getScheduleById(id)
    }

    suspend fun insertSchedule(schedule: FocusSchedule) {
        scheduleDao.insertSchedule(schedule)
    }

    suspend fun updateSchedule(schedule: FocusSchedule) {
        scheduleDao.insertSchedule(schedule)
    }

    suspend fun deleteSchedule(schedule: FocusSchedule) {
        scheduleDao.deleteSchedule(schedule)
    }

    suspend fun cleanUninstalledPackages(pm: android.content.pm.PackageManager) {
        try {
            database.withTransaction {
                val packages = appRestrictionDao.getAllRestrictionsSync().map { it.packageName } +
                    scheduleDao.getAllSchedulesSync().flatMap { schedule ->
                        schedule.appsToBlock.split(',').map { it.substringBefore('|').trim() }.filter { it.isNotEmpty() }
                    }
                val uninstalled = packages.toSet().filterTo(mutableSetOf()) { packageName ->
                    try {
                        pm.getApplicationInfo(packageName, 0)
                        false
                    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                        true
                    }
                }
                removeBoundaryPackages(uninstalled)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("AppRepository", "Package cleanup deferred", error)
        }
    }
}
