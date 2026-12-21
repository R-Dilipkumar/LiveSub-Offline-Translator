package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

enum class InterfacePalette(val key: String, val accentHue: Float, val neutralHue: Float) {
    SAND("sand", 27f, 35f),
    SAGE("sage", 155f, 147f),
    SLATE("slate", 213f, 216f),
    LAVENDER("lavender", 270f, 266f),
    ORIGINAL("original", 0f, 0f);

    val allowsTuning: Boolean get() = this != ORIGINAL

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: SAND
    }
}

data class InterfaceAppearance(
    val palette: InterfacePalette = InterfacePalette.SAND,
    val warmth: Int = 0,
    val hue: Int = 0,
    val compact: Boolean = false
)

private val Context.interfaceAppearanceStore by preferencesDataStore("interface_appearance")

/** Activity appearance only; never reads or writes the floating subtitle settings. */
class AppearanceRepository(context: Context) {
    private val store = context.applicationContext.interfaceAppearanceStore
    private companion object {
        val PALETTE = stringPreferencesKey("palette")
        val WARMTH = intPreferencesKey("warmth")
        val HUE = intPreferencesKey("hue")
        val COMPACT = booleanPreferencesKey("compact")
    }

    val appearance = store.data.map { preferences ->
        InterfaceAppearance(
            palette = InterfacePalette.fromKey(preferences[PALETTE]),
            warmth = (preferences[WARMTH] ?: 0).coerceIn(-10, 10),
            hue = (preferences[HUE] ?: 0).coerceIn(-10, 10),
            compact = preferences[COMPACT] ?: false
        )
    }

    suspend fun selectPalette(palette: InterfacePalette) {
        store.edit {
            it[PALETTE] = palette.key
            it.remove(WARMTH)
            it.remove(HUE)
        }
    }

    suspend fun setWarmth(value: Int) { store.edit { it[WARMTH] = value.coerceIn(-10, 10) } }
    suspend fun setHue(value: Int) { store.edit { it[HUE] = value.coerceIn(-10, 10) } }
    suspend fun setCompact(value: Boolean) { store.edit { it[COMPACT] = value } }
    suspend fun reset() { store.edit { it.clear() } }
}
