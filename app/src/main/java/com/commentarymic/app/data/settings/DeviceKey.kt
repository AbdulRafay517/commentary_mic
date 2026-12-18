package com.commentarymic.app.data.settings

import com.commentarymic.app.audio.AudioDeviceOption

/** A runtime device id changes on replug and reboot (HLD §5.4), so preferences remember what the device is. */
data class DeviceKey(val type: Int, val name: String, val address: String)

fun AudioDeviceOption.key(): DeviceKey = DeviceKey(type, productName, address)

fun matchDevice(key: DeviceKey?, options: List<AudioDeviceOption>): AudioDeviceOption? {
    if (key == null) return null
    return options.firstOrNull { it.key() == key }
        ?: options.firstOrNull { it.type == key.type && it.productName == key.name }
}
