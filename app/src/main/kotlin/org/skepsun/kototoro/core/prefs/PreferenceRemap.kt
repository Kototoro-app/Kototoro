package org.skepsun.kototoro.core.prefs

import android.content.SharedPreferences
import androidx.core.content.edit

/** Kept out of settings sync by its prefix, see `SettingsSyncMerger`. */
private const val KEY_LAST_REMAP = "sync_last_category_remap"

/** Rewrites stored ids once per [token], so that repeating an interrupted run does not move an id twice. */
internal fun SharedPreferences.remapOnce(token: String, block: SharedPreferences.Editor.() -> Unit) {
    if (getString(KEY_LAST_REMAP, null) == token) return
    edit(commit = true) {
        block()
        putString(KEY_LAST_REMAP, token)
    }
}
