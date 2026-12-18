package com.commentarymic.app.audio

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class AudioDeviceOption(
    val id: Int,
    val type: Int,
    val label: String,
    val isInput: Boolean,
    val productName: String = "",
    val address: String = "",
)

private val typeNames = mapOf(
    AudioDeviceInfo.TYPE_BUILTIN_MIC to "Built-in mic",
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to "Built-in speaker",
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE to "Earpiece",
    AudioDeviceInfo.TYPE_WIRED_HEADSET to "Wired headset",
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES to "Wired headphones",
    AudioDeviceInfo.TYPE_LINE_ANALOG to "Line out (analog)",
    AudioDeviceInfo.TYPE_LINE_DIGITAL to "Line out (digital)",
    AudioDeviceInfo.TYPE_USB_DEVICE to "USB audio",
    AudioDeviceInfo.TYPE_USB_HEADSET to "USB headset",
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "Bluetooth (call/SCO)",
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to "Bluetooth (media/A2DP)",
    AudioDeviceInfo.TYPE_BLE_HEADSET to "BLE audio headset",
    AudioDeviceInfo.TYPE_BLE_SPEAKER to "BLE audio speaker",
    AudioDeviceInfo.TYPE_HDMI to "HDMI",
)

private val inputTypes = setOf(
    AudioDeviceInfo.TYPE_BUILTIN_MIC,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
)

private val outputTypes = setOf(
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_HDMI,
)

fun deviceTypeName(type: Int): String = typeNames[type] ?: "Other (type $type)"

fun isSupportedInputType(type: Int): Boolean = type in inputTypes

fun isSupportedOutputType(type: Int): Boolean = type in outputTypes

fun listDevices(audioManager: AudioManager, inputs: Boolean): List<AudioDeviceOption> {
    val flag = if (inputs) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS
    val supported = if (inputs) ::isSupportedInputType else ::isSupportedOutputType
    val options = audioManager.getDevices(flag)
        .filter { supported(it.type) }
        .map { AudioDeviceOption(it.id, it.type, baseLabel(it), inputs, it.productName?.toString().orEmpty(), it.address.orEmpty()) }
    val counts = options.groupingBy { it.label }.eachCount()
    return options.map { if (counts.getValue(it.label) > 1) it.copy(label = "${it.label} #${it.id}") else it }
}

private fun baseLabel(device: AudioDeviceInfo): String {
    val product = device.productName?.toString().orEmpty()
    val typeName = deviceTypeName(device.type)
    return if (product.isBlank() || product == Build.MODEL) typeName else "$product · $typeName"
}

private fun deviceCallbacks(audioManager: AudioManager, onRemoved: (Set<Int>) -> Unit, onAny: () -> Unit) =
    object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = onAny()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            onRemoved(removedDevices.map { it.id }.toSet())
            onAny()
        }
    }.also { audioManager.registerAudioDeviceCallback(it, Handler(Looper.getMainLooper())) }

fun deviceChanges(audioManager: AudioManager): Flow<Unit> = callbackFlow {
    val cb = deviceCallbacks(audioManager, onRemoved = {}, onAny = { trySend(Unit) })
    awaitClose { audioManager.unregisterAudioDeviceCallback(cb) }
}

fun removedDeviceIds(audioManager: AudioManager): Flow<Set<Int>> = callbackFlow {
    val cb = deviceCallbacks(audioManager, onRemoved = { trySend(it) }, onAny = {})
    awaitClose { audioManager.unregisterAudioDeviceCallback(cb) }
}
