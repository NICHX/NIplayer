package com.nichx.niplayer.player.kernel.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi

/** USB 音频输出设备类型（外接 DAC / USB 耳机 / USB 配件）。 */
fun isUsbAudioDevice(device: AudioDeviceInfo): Boolean = device.isSink && device.type in USB_OUTPUT_TYPES

private val USB_OUTPUT_TYPES = setOf(
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_ACCESSORY,
)

/**
 * USB 独占 / bit-perfect 的可用性快照（纯查询，不改系统状态）。
 *
 * Android 14（API 34）起提供 `AudioManager.setPreferredMixerAttributes` +
 * `AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT`：当 USB 输出设备声明支持时，
 * 播放器可请求绕过系统混音/重采样；更早的系统没有对应公开 API。
 */
data class UsbBitPerfectSupport(
    val apiSupported: Boolean,
    val usbDeviceName: String?,
    val bitPerfectFormat: String?,
    val supported: Boolean,
)

/** 查询当前是否具备 USB bit-perfect 条件（系统版本 / USB 设备 / 设备声明的 bit-perfect 属性）。 */
fun queryUsbBitPerfectSupport(context: Context): UsbBitPerfectSupport {
    val apiSupported = Build.VERSION.SDK_INT >= 34
    if (!apiSupported) return UsbBitPerfectSupport(false, null, null, false)
    return runCatching {
        val manager = context.getSystemService(AudioManager::class.java)
            ?: return UsbBitPerfectSupport(true, null, null, false)
        val device = findUsbOutputDevice(manager)
            ?: return UsbBitPerfectSupport(true, null, null, false)
        val attrs = findBitPerfectMixerAttributes(manager, device)
        UsbBitPerfectSupport(
            apiSupported = true,
            usbDeviceName = device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "USB Audio",
            bitPerfectFormat = attrs?.let(::formatUsbMixerAttributes),
            supported = attrs != null,
        )
    }.getOrDefault(UsbBitPerfectSupport(true, null, null, false))
}

/** 找到当前连接的 USB 音频输出设备（优先 USB DAC / 耳机）。 */
fun findUsbOutputDevice(manager: AudioManager): AudioDeviceInfo? =
    runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
        .orEmpty()
        .firstOrNull(::isUsbAudioDevice)

/** 在设备声明的混音属性中挑选 bit-perfect 档位；设备不支持时返回 null。 */
@RequiresApi(34)
fun findBitPerfectMixerAttributes(
    manager: AudioManager,
    device: AudioDeviceInfo,
): AudioMixerAttributes? =
    runCatching { manager.getSupportedMixerAttributes(device) }.getOrNull()
        .orEmpty()
        .firstOrNull { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }

/** 把 bit-perfect 混音属性格式化成「44100 Hz · 16 bit」供设置页展示。 */
@RequiresApi(34)
fun formatUsbMixerAttributes(attributes: AudioMixerAttributes): String {
    val format = attributes.format
    val bits = when (format.encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 8
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_32BIT -> 32
        AudioFormat.ENCODING_PCM_FLOAT -> 32
        else -> -1
    }
    val bitText = if (bits > 0) "$bits bit" else "PCM"
    return "${format.sampleRate} Hz · $bitText"
}
