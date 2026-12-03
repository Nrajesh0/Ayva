package com.focusbyrj.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focusbyrj.app.util.FocusSessionManager
import kotlinx.coroutines.*

class FocusSessionEndReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                com.focusbyrj.app.util.backup.MaintenanceGate.shared {
                    FocusSessionManager.restore(context.applicationContext)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("FocusSessionEnd", "Scheduling another attempt to reconcile the timer", error)
                ReminderReconcileWorker.enqueue(context, restoreAbsolute = true)
            } finally { result.finish() }
        }
    }
}
