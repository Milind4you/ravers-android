package com.ravers.app.features.party

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.storage.LocalPrefs

/** Saved (bookmarked) event ids, shared by the Party feed and event detail and kept on-device. */
class BookmarkStore(private val prefs: LocalPrefs? = null) {
    var ids by mutableStateOf(prefs?.stringList(KEY)?.toSet() ?: emptySet())
        private set

    fun isSaved(eventID: String) = eventID in ids

    fun toggle(eventID: String) {
        ids = if (eventID in ids) ids - eventID else ids + eventID
        prefs?.putStringList(KEY, ids.toList())
    }

    private companion object { const val KEY = "bookmarked_events" }
}
