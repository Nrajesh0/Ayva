package com.focusbyrj.app.ui.components

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.focusbyrj.app.util.backup.MaintenanceGate

internal fun <T : Any> runUserDataWrite(context: Context, write: () -> T): T? =
    try {
        MaintenanceGate.write(write)
    } catch (error: Exception) {
        Log.w("DataMaintenance", "User change could not be saved", error)
        val message = when {
            MaintenanceGate.recoveryRequired -> "Restart Ayva to finish data recovery."
            MaintenanceGate.isBusy -> "This change couldn’t be saved during data maintenance. Try again."
            else -> "Couldn’t save your change. Try again."
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        null
    }
