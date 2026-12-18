package com.commentarymic.app.data.settings

import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.session.InteractionMode

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class HapticPrefs(
    val master: Boolean = true,
    val activation: Boolean = true,
    val deactivation: Boolean = true,
    val warnings: Boolean = true,
    val completion: Boolean = true,
)

val BITRATE_CHOICES = listOf(128_000, 192_000, 256_000)

data class AppSettings(
    val onboardingDone: Boolean = false,
    val interactionMode: InteractionMode = InteractionMode.HOLD,
    val folderUri: String? = null,
    val bitrate: Int = 192_000,
    val processing: ProcessingConfig = ProcessingConfig(),
    val keepScreenOn: Boolean = true,
    val haptics: HapticPrefs = HapticPrefs(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val preferredInput: DeviceKey? = null,
    val preferredOutput: DeviceKey? = null,
)
