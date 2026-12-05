package com.focusbyrj.app.ui.navigation

import android.content.Intent
import com.focusbyrj.app.data.bills.BillCycle

/** The launch picker, dock and external entry points share the same destinations. */
internal object MainNavigation {
    val tabs = listOf(Screen.Dashboard, Screen.Todos, Screen.Empty, Screen.Bills, Screen.Account)
    private val routes =
        tabs.map { it.route }.toSet() +
            SettingsRoutes.all +
            setOf(Screen.Schedules.route, Screen.AddRestriction.route, Screen.Habits.route)

    private val billDetail = Regex("bills/item/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    const val BILL_ITEM = "bills/item/{id}?cycle={cycle}"

    fun billItem(id: String, cycle: BillCycle? = null): String =
        "bills/item/$id" + (cycle?.let { "?cycle=${it.token}" } ?: "")

    fun isBillDetail(route: String): Boolean {
        val query = route.indexOf('?')
        if (query == -1) return billDetail.matches(route)
        return billDetail.matches(route.substring(0, query)) &&
            route.startsWith("?cycle=", query) && BillCycle.parse(route.substring(query + "?cycle=".length)) != null
    }

    fun destination(route: String?): String? = when {
        route == "empty_tab" || route == "time" -> Screen.Bills.route
        route != null && (route in routes || isBillDetail(route)) -> route
        else -> null
    }

    fun launchTab(saved: String?): String =
        destination(saved)?.takeIf { route -> tabs.any { it.route == route } }
            ?: Screen.Dashboard.route

    fun isSensitive(route: String?): Boolean =
        route == Screen.Empty.route || route == Screen.Bills.route || route?.startsWith("bills/") == true ||
            route in SettingsRoutes.sensitive
}

/** One user request, consumed before dispatch so recreation cannot repeat an editor action. */
internal data class MainLaunchRequest(
    val route: String,
    val openEditor: Boolean = false,
    val noteId: Long? = null,
    val newNote: Boolean? = null,
    val voiceNote: Boolean = false,
    val invalidDestination: Boolean = false,
) {
    companion object {
        private val extras =
            listOf(
                "navigate_to",
                "NAV_DESTINATION",
                "open_add_dialog",
                "open_note_id",
                "open_new_note",
                "as_checklist",
                "open_voice_note",
            )

        fun consume(intent: Intent?): MainLaunchRequest? {
            if (intent == null || extras.none(intent::hasExtra)) return null
            val rawRoute =
                runCatching {
                        intent.getStringExtra("navigate_to")
                            ?: intent.getStringExtra("NAV_DESTINATION")
                    }
                    .getOrNull()
            fun flag(key: String) =
                runCatching { intent.getBooleanExtra(key, false) }.getOrDefault(false)
            val id =
                runCatching { intent.getLongExtra("open_note_id", -1) }
                    .getOrDefault(-1)
                    .takeIf { it > 0 }
            val newNote = flag("open_new_note")
            val checklist = flag("as_checklist")
            val voice = flag("open_voice_note")
            val add = flag("open_add_dialog")
            extras.forEach(intent::removeExtra)
            val route = MainNavigation.destination(rawRoute)
            return when {
                id != null -> MainLaunchRequest(Screen.Empty.route, noteId = id)
                newNote -> MainLaunchRequest(Screen.Empty.route, newNote = checklist)
                voice -> MainLaunchRequest(Screen.Empty.route, voiceNote = true)
                add ->
                    MainLaunchRequest(
                        if (route == Screen.Habits.route) route else Screen.Todos.route,
                        openEditor = true,
                    )
                else ->
                    MainLaunchRequest(
                        route ?: Screen.Dashboard.route,
                        invalidDestination = rawRoute != null && route == null,
                    )
            }
        }
    }
}
