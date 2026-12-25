package com.nichx.niplayer.feature.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.media3.common.AudioAttributes
import com.nichx.niplayer.player.kernel.audio.findBitPerfectMixerAttributes
import com.nichx.niplayer.player.kernel.audio.findUsbOutputDevice
import com.nichx.niplayer.player.kernel.audio.isUsbAudioDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** USB 独占 / bit-perfect 当前状态。 */
enum class UsbBitPerfectStatus {
    /** 开关关闭。 */
    DISABLED,

    /** 系统低于 Android 14，缺少公开的 bit-perfect 混音 API。 */
    UNSUPPORTED_API,

    /** 未检测到 USB 音频输出设备。 */
    NO_USB_DEVICE,

    /** USB 设备未声明 bit-perfect 混音属性。 */
    NO_BIT_PERFECT,

    /** 已向系统请求 bit-perfect 混音属性。 */
    ACTIVE,

    /** 系统拒绝或调用失败。 */
    FAILED,
}

/**
 * USB 独占 / bit-perfect 输出控制器。
 *
 * Android 14+ 通过 [AudioManager.setPreferredMixerAttributes] 为当前 USB 输出设备请求
 * `MIXER_BEHAVIOR_BIT_PERFECT` 混音属性，尽量避免系统重采样/混音；系统版本更低或设备
 * 未声明支持时只更新 [status]，不影响正常播放。
 *
 * 监听 USB 设备插拔自动重新应用；所有系统调用均 `runCatching` 兜底，避免 OEM 实现差异导致崩溃。
 */
internal class UsbBitPerfectController(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    /** 与 ExoPlayer 音频属性保持一致（usage=MEDIA 的默认属性）。 */
    private val platformAudioAttributes: android.media.AudioAttributes =
        AudioAttributes.DEFAULT.platformAudioAttributes

    @Volatile
    private var enabled = false

    @Volatile
    private var appliedDeviceId: Int? = null

    private val _status = MutableStateFlow(UsbBitPerfectStatus.DISABLED)
    val status: StateFlow<UsbBitPerfectStatus> = _status.asStateFlow()

    private var callbackRegistered = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            apply()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            apply()
        }
    }

    fun start(initialEnabled: Boolean) {
        enabled = initialEnabled
        val manager = audioManager
        if (manager != null && !callbackRegistered) {
            runCatching { manager.registerAudioDeviceCallback(deviceCallback, handler) }
            callbackRegistered = true
        }
        apply()
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        apply()
    }

    fun release() {
        if (callbackRegistered) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(deviceCallback) }
            callbackRegistered = false
        }
        audioManager?.let { clearApplied(it) }
    }

    private fun apply() {
        if (Build.VERSION.SDK_INT < 34) {
            _status.value =
                if (enabled) UsbBitPerfectStatus.UNSUPPORTED_API else UsbBitPerfectStatus.DISABLED
            return
        }
        val manager = audioManager
        if (manager == null) {
            _status.value = UsbBitPerfectStatus.FAILED
            return
        }
        clearApplied(manager)
        if (!enabled) {
            _status.value = UsbBitPerfectStatus.DISABLED
            return
        }
        val device = findUsbOutputDevice(manager)
        if (device == null) {
            _status.value = UsbBitPerfectStatus.NO_USB_DEVICE
            return
        }
        val attrs = findBitPerfectMixerAttributes(manager, device)
        if (attrs == null) {
            _status.value = UsbBitPerfectStatus.NO_BIT_PERFECT
            return
        }
        if (requestBitPerfect(manager, device, attrs)) {
            appliedDeviceId = device.id
            _status.value = UsbBitPerfectStatus.ACTIVE
        } else {
            _status.value = UsbBitPerfectStatus.FAILED
        }
    }

    private fun clearApplied(manager: AudioManager) {
        if (Build.VERSION.SDK_INT < 34) return
        val devices = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            .orEmpty()
        val targets = buildList {
            val id = appliedDeviceId
            if (id != null) addAll(devices.filter { it.id == id })
            addAll(devices.filter(::isUsbAudioDevice))
        }.distinctBy { it.id }
        appliedDeviceId = null
        targets.forEach { device -> clearBitPerfect(manager, device) }
    }

    @RequiresApi(34)
    private fun requestBitPerfect(
        manager: AudioManager,
        device: AudioDeviceInfo,
        attrs: AudioMixerAttributes,
    ): Boolean = runCatching {
        manager.setPreferredMixerAttributes(platformAudioAttributes, device, attrs)
    }.getOrDefault(false)

    @RequiresApi(34)
    private fun clearBitPerfect(manager: AudioManager, device: AudioDeviceInfo) {
        runCatching { manager.clearPreferredMixerAttributes(platformAudioAttributes, device) }
    }
}
