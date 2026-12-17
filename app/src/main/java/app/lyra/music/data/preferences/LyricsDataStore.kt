package app.lyra.music.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore

internal fun lyricsDataStoreCorruptionHandler(): ReplaceFileCorruptionHandler<Preferences> =
    ReplaceFileCorruptionHandler { emptyPreferences() }

/** Display options of the lyrics screen, resetting safely to defaults if the DataStore file corrupts. */
val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "lyrics_display",
    corruptionHandler = lyricsDataStoreCorruptionHandler(),
)
