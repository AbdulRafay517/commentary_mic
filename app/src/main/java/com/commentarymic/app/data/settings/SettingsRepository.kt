package com.commentarymic.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.session.InteractionMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private object K {
    val onboardingDone = booleanPreferencesKey("onboarding_done")
    val mode = stringPreferencesKey("interaction_mode")
    val folder = stringPreferencesKey("folder_uri")
    val bitrate = intPreferencesKey("bitrate")
    val ns = booleanPreferencesKey("fx_noise_suppression")
    val aec = booleanPreferencesKey("fx_echo_cancellation")
    val agc = booleanPreferencesKey("fx_auto_gain")
    val raw = booleanPreferencesKey("fx_raw")
    val gain = floatPreferencesKey("gain_db")
    val screenOn = booleanPreferencesKey("keep_screen_on")
    val hMaster = booleanPreferencesKey("haptics_master")
    val hOn = booleanPreferencesKey("haptics_activation")
    val hOff = booleanPreferencesKey("haptics_deactivation")
    val hWarn = booleanPreferencesKey("haptics_warnings")
    val hDone = booleanPreferencesKey("haptics_completion")
    val theme = stringPreferencesKey("theme")
}

private class DeviceKeys(prefix: String) {
    val type = intPreferencesKey("${prefix}_type")
    val name = stringPreferencesKey("${prefix}_name")
    val address = stringPreferencesKey("${prefix}_address")

    fun read(p: Preferences): DeviceKey? = p[type]?.let { DeviceKey(it, p[name].orEmpty(), p[address].orEmpty()) }

    fun write(p: MutablePreferences, key: DeviceKey?) {
        if (key == null) {
            p.remove(type); p.remove(name); p.remove(address)
        } else {
            p[type] = key.type; p[name] = key.name; p[address] = key.address
        }
    }
}

private val inputKeys = DeviceKeys("input")
private val outputKeys = DeviceKeys("output")

private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: default

private fun read(p: Preferences): AppSettings {
    val d = AppSettings()
    return AppSettings(
        onboardingDone = p[K.onboardingDone] ?: d.onboardingDone,
        interactionMode = enumOr(p[K.mode], d.interactionMode),
        folderUri = p[K.folder],
        bitrate = p[K.bitrate] ?: d.bitrate,
        processing = ProcessingConfig(
            noiseSuppression = p[K.ns] ?: false,
            echoCancellation = p[K.aec] ?: false,
            autoGain = p[K.agc] ?: false,
            raw = p[K.raw] ?: false,
            gainDb = p[K.gain] ?: 0f,
        ),
        keepScreenOn = p[K.screenOn] ?: d.keepScreenOn,
        haptics = HapticPrefs(
            master = p[K.hMaster] ?: true,
            activation = p[K.hOn] ?: true,
            deactivation = p[K.hOff] ?: true,
            warnings = p[K.hWarn] ?: true,
            completion = p[K.hDone] ?: true,
        ),
        theme = enumOr(p[K.theme], d.theme),
        preferredInput = inputKeys.read(p),
        preferredOutput = outputKeys.read(p),
    )
}

private fun write(p: MutablePreferences, s: AppSettings) {
    p[K.onboardingDone] = s.onboardingDone
    p[K.mode] = s.interactionMode.name
    if (s.folderUri == null) p.remove(K.folder) else p[K.folder] = s.folderUri
    p[K.bitrate] = s.bitrate
    p[K.ns] = s.processing.noiseSuppression
    p[K.aec] = s.processing.echoCancellation
    p[K.agc] = s.processing.autoGain
    p[K.raw] = s.processing.raw
    p[K.gain] = s.processing.gainDb
    p[K.screenOn] = s.keepScreenOn
    p[K.hMaster] = s.haptics.master
    p[K.hOn] = s.haptics.activation
    p[K.hOff] = s.haptics.deactivation
    p[K.hWarn] = s.haptics.warnings
    p[K.hDone] = s.haptics.completion
    p[K.theme] = s.theme.name
    inputKeys.write(p, s.preferredInput)
    outputKeys.write(p, s.preferredOutput)
}

class SettingsRepository(private val store: DataStore<Preferences>) {
    val settings: Flow<AppSettings> = store.data.map(::read)

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { p -> write(p, transform(read(p))) }
    }
}

fun settingsRepository(context: Context): SettingsRepository =
    SettingsRepository(PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") })
