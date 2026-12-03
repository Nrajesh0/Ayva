/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focusbyrj.app.MainActivity
import com.focusbyrj.app.R
import com.focusbyrj.app.util.TaskReminderHelper

/**
 * Unexported BroadcastReceiver dedicated to handling internal interactive clicks
 * from the To-Do home screen widget. Segregating these actions from the exported
 * TodoWidgetProvider blocks arbitrary third-party apps from injecting unauthorized
 * task toggles or tab modifications.
 */
class TodoWidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (com.focusbyrj.app.util.backup.MaintenanceGate.isBusy ||
            com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired) {
            android.widget.Toast.makeText(context, "Data maintenance is in progress. Please try again shortly.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val appWidgetManager = AppWidgetManager.getInstance(context)

        when (intent.action) {
            TodoWidgetProvider.ACTION_SET_TAB -> {
                val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val tabIndex = intent.getIntExtra(TodoWidgetProvider.EXTRA_TAB_INDEX, 0)
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    TodoWidgetProvider.setSelectedTab(context, appWidgetId, tabIndex)
                    TodoWidgetProvider.updateWidget(context, appWidgetManager, appWidgetId)
                    kotlin.runCatching {
                        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list_view)
                    }
                }
            }

            TodoWidgetProvider.ACTION_REFRESH -> {
                val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    TodoWidgetProvider.updateWidget(context, appWidgetManager, appWidgetId)
                    kotlin.runCatching {
                        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list_view)
                    }
                } else {
                    TodoWidgetProvider.updateAllWidgets(context)
                }
            }

            TodoWidgetProvider.ACTION_TOGGLE_TASK -> {
                val taskId = intent.getLongExtra(TodoWidgetProvider.EXTRA_TASK_ID, -1L)
                val actionType = intent.getStringExtra("action_type") ?: "toggle"

                if (actionType == "open_app") {
                    val mainIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra("navigate_to", "todos")
                    }
                    val options = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    } else {
                        null
                    }
                    // Guard against SecurityException on Android 14+ when BAL exemption is denied (BATCH-9-P2-018)
                    runCatching {
                        context.startActivity(mainIntent, options?.toBundle())
                    }.onFailure { e ->
                        android.util.Log.w("TodoWidgetActionReceiver", "startActivity blocked by BAL restriction", e)
                    }
                    return
                }

                if (taskId != -1L) {
                    val pendingResult = goAsync()
                    TaskReminderHelper.toggleTaskById(context, taskId) {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}
