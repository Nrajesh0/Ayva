package com.focusbyrj.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.R
import com.focusbyrj.app.data.RecurrencePattern
import com.focusbyrj.app.data.agendaAt
import com.focusbyrj.app.data.planning
import com.focusbyrj.app.data.isInTodayAgenda
import com.focusbyrj.app.data.isInUpcomingAgenda
import com.focusbyrj.app.data.Task
import com.focusbyrj.app.data.TaskType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class TodoWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return TodoWidgetRemoteViewsFactory(applicationContext, intent)
    }
}

class TodoWidgetRemoteViewsFactory(
    private val context: Context,
    private val intent: Intent
) : RemoteViewsService.RemoteViewsFactory {

    private val appWidgetId: Int = run {
        val idFromExtra = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (idFromExtra != AppWidgetManager.INVALID_APPWIDGET_ID && idFromExtra > 0) {
            idFromExtra
        } else {
            intent.data?.pathSegments?.getOrNull(0)?.toIntOrNull()
                ?: intent.data?.host?.toIntOrNull()
                ?: AppWidgetManager.INVALID_APPWIDGET_ID
        }
    }
    private var tasksList: List<Task> = emptyList()
    private var widgetConfig: WidgetConfig = WidgetConfig()

    override fun onCreate() {
        loadTasks()
    }

    override fun onDataSetChanged() {
        loadTasks()
    }

    private fun loadTasks() {
        try {
            widgetConfig = WidgetConfigHelper.getConfig(context, appWidgetId)
            val tabIndex = TodoWidgetProvider.getSelectedTab(context, appWidgetId)
            val app = context.applicationContext as? FocusApplication ?: return
            val allTasks = runBlocking {
                app.database.taskDao().getAllTasks().first()
            }

            val now = Calendar.getInstance()
            val todayStart = now.apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val todayEnd = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis

            val uncompleted = allTasks.filter { !it.isCompleted && !it.isTrashed }

            tasksList = when (tabIndex) {
                0 -> uncompleted.filter {
                    it.isInTodayAgenda(todayEnd)
                }
                1 -> uncompleted.filter {
                    it.isInUpcomingAgenda(todayEnd)
                }
                2 -> uncompleted
                else -> uncompleted
            }.sortedWith(compareBy<Task> { it.dueDate == null }.thenBy { it.dueDate })
        } catch (e: Exception) {
            e.printStackTrace()
            tasksList = emptyList()
        }
    }

    override fun onDestroy() {
        tasksList = emptyList()
    }

    override fun getCount(): Int = tasksList.size

    override fun getViewAt(position: Int): RemoteViews? {
        if (position < 0 || position >= tasksList.size) return null
        val task = tasksList[position]

        val views = RemoteViews(context.packageName, R.layout.widget_todo_item)
        
        // Item Background bitmap
        val itemBgBitmap = WidgetDrawableGenerator.createItemBackground(context, widgetConfig)
        views.setImageViewBitmap(R.id.widget_item_bg_image, itemBgBitmap)

        views.setTextViewText(R.id.widget_item_title, task.title)
        views.setTextColor(R.id.widget_item_title, widgetConfig.primaryTextColorInt)
        views.setTextViewTextSize(R.id.widget_item_title, TypedValue.COMPLEX_UNIT_SP, widgetConfig.textSize.spValue)

        val subtitleSizeSp = (widgetConfig.textSize.spValue * 0.8f).coerceAtLeast(10f)
        val badgeSizeSp = (widgetConfig.textSize.spValue * 0.72f).coerceAtLeast(9f)

        // Keep work sessions distinguishable from deadline reminders.
        val agendaAt = task.agendaAt
        val isWork = task.planning?.start == agendaAt && agendaAt != null
        if (agendaAt != null) {
            views.setViewVisibility(R.id.widget_item_due, View.VISIBLE)
            views.setTextViewTextSize(R.id.widget_item_due, TypedValue.COMPLEX_UNIT_SP, subtitleSizeSp)
            val dueCalendar = Calendar.getInstance().apply { timeInMillis = agendaAt }
            val now = Calendar.getInstance()

            val isToday = dueCalendar.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                    dueCalendar.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)

            val tomorrowCalendar = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
            val isTomorrow = dueCalendar.get(Calendar.YEAR) == tomorrowCalendar.get(Calendar.YEAR) &&
                    dueCalendar.get(Calendar.DAY_OF_YEAR) == tomorrowCalendar.get(Calendar.DAY_OF_YEAR)

            val isDifferentYear = dueCalendar.get(Calendar.YEAR) != now.get(Calendar.YEAR)
            val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(agendaAt))

            val dueText = when {
                isToday -> "Today, $timeFormat"
                isTomorrow -> "Tomorrow, $timeFormat"
                isDifferentYear -> SimpleDateFormat("MMM d, yyyy, h:mm a", Locale.getDefault()).format(Date(agendaAt))
                else -> SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(agendaAt))
            }
            views.setTextViewText(R.id.widget_item_due, if (isWork) "Work: $dueText" else dueText)

            val nowMs = System.currentTimeMillis()
            if (agendaAt < nowMs) {
                views.setTextColor(R.id.widget_item_due, Color.parseColor("#FF7043")) // Overdue Orange
            } else if (isToday) {
                views.setTextColor(R.id.widget_item_due, Color.parseColor("#B388FF")) // Today Purple
            } else {
                views.setTextColor(R.id.widget_item_due, widgetConfig.secondaryTextColorInt) // Future Neutral
            }
        } else {
            if (task.type != TaskType.TASK) {
                views.setViewVisibility(R.id.widget_item_due, View.VISIBLE)
                views.setTextViewTextSize(R.id.widget_item_due, TypedValue.COMPLEX_UNIT_SP, subtitleSizeSp)
                views.setTextViewText(R.id.widget_item_due, task.type.name.lowercase().replaceFirstChar { it.uppercase() })
                views.setTextColor(R.id.widget_item_due, widgetConfig.accentColorInt)
            } else {
                views.setViewVisibility(R.id.widget_item_due, View.GONE)
            }
        }

        // Recurrence badge
        if (task.recurrence != RecurrencePattern.NONE) {
            views.setViewVisibility(R.id.widget_item_badge, View.VISIBLE)
            views.setTextViewTextSize(R.id.widget_item_badge, TypedValue.COMPLEX_UNIT_SP, badgeSizeSp)
            views.setTextViewText(R.id.widget_item_badge, "↻ ${task.recurrence.name.lowercase()}")
            views.setTextColor(R.id.widget_item_badge, widgetConfig.secondaryTextColorInt)
        } else if (task.isPersistent) {
            views.setViewVisibility(R.id.widget_item_badge, View.VISIBLE)
            views.setTextViewTextSize(R.id.widget_item_badge, TypedValue.COMPLEX_UNIT_SP, badgeSizeSp)
            views.setTextViewText(R.id.widget_item_badge, "● persistent")
            views.setTextColor(R.id.widget_item_badge, widgetConfig.secondaryTextColorInt)
        } else {
            views.setViewVisibility(R.id.widget_item_badge, View.GONE)
        }

        // Checkbox icon
        val checkboxBitmap = WidgetDrawableGenerator.createCheckbox(context, widgetConfig, task.isCompleted)
        views.setImageViewBitmap(R.id.widget_item_checkbox, checkboxBitmap)

        // Fill-in Intent for Checkbox (Toggles task)
        val checkFillIntent = Intent().apply {
            putExtra(TodoWidgetProvider.EXTRA_TASK_ID, task.id)
            putExtra("action_type", "toggle")
        }
        views.setOnClickFillInIntent(R.id.widget_item_checkbox, checkFillIntent)

        // Fill-in Intent for Row Body (Opens App)
        val bodyFillIntent = Intent().apply {
            putExtra(TodoWidgetProvider.EXTRA_TASK_ID, task.id)
            putExtra("action_type", "open_app")
        }
        views.setOnClickFillInIntent(R.id.widget_item_text_container, bodyFillIntent)
        views.setOnClickFillInIntent(R.id.widget_item_root, bodyFillIntent)

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long {
        return if (position in tasksList.indices) tasksList[position].id else position.toLong()
    }

    override fun hasStableIds(): Boolean = true
}
