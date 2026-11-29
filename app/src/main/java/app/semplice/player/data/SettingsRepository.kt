package app.semplice.player.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "semplice_settings")

data class AppSettings(val glass: Boolean = true, val dynamicColor: Boolean = false)

class SettingsRepository(context: Context) {
    private val store = context.settingsStore
    private val glassKey = booleanPreferencesKey("glass")
    private val dynamicKey = booleanPreferencesKey("dynamic_color")
    val settings = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { AppSettings(it[glassKey] ?: true, it[dynamicKey] ?: false) }

    suspend fun setGlass(enabled: Boolean) { store.edit { it[glassKey] = enabled } }
    suspend fun setDynamicColor(enabled: Boolean) { store.edit { it[dynamicKey] = enabled } }
}
