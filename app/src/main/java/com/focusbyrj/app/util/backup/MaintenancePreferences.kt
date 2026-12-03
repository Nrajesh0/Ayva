package com.focusbyrj.app.util.backup

import android.content.SharedPreferences

/** Application managers and workers share the same admission barrier as SQLite writes. */
internal class MaintenancePreferences(private val prefs: SharedPreferences) : SharedPreferences by prefs {
    override fun edit(): SharedPreferences.Editor = Editor(prefs.edit())
    private class Editor(private val editor: SharedPreferences.Editor) : SharedPreferences.Editor {
        override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
        override fun putStringSet(key: String, values: Set<String>?) = apply { editor.putStringSet(key, values) }
        override fun putInt(key: String, value: Int) = apply { editor.putInt(key, value) }
        override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
        override fun putFloat(key: String, value: Float) = apply { editor.putFloat(key, value) }
        override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
        override fun remove(key: String) = apply { editor.remove(key) }
        override fun clear() = apply { editor.clear() }
        override fun commit(): Boolean = MaintenanceGate.write { editor.commit() }
        override fun apply() {
            MaintenanceGate.write {
                if (MaintenanceGate.requiresDurableCommit) {
                    check(editor.commit()) { "Preference update was not durably saved" }
                } else {
                    // Android publishes the in-memory update before returning and orders disk
                    // writes. A later journal commit on these preferences waits for pending applies.
                    editor.apply()
                }
            }
        }
    }
}
