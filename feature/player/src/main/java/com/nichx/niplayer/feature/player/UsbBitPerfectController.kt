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
import com.nichx.niplayer.player.kernel.audio.UsbBitPerfectState
import com.nichx.niplayer.player.kernel.audio.UsbBitPerfectStatus
import com.nichx.niplayer.player.kernel.audio.UsbSourceFormat
import com.nichx.niplayer.player.kernel.audio.evaluateUsbBitPerfectCompatibility
import com.nichx.niplayer.player.kernel.audio.findBitPerfectMixerAttributes
import com.nichx.niplayer.player.kernel.audio.findUsbOutputDevice
import com.nichx.niplayer.player.kernel.audio.formatUsbMixerAttributes
import com.nichx.niplayer.player.kernel.audio.mixerFormatOf
import com.nichx.niplayer.player.kernel.audio.resolveUsbBitPerfectStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * USB 独占 / bit-perfect 输出控制器。
 *
 * Android 14+ 通过 [AudioManager.setPreferredMixerAttributes] 为当前 USB 输出设备请求
 * `MIXER_BEHAVIOR_BIT_PERFECT` 混音属性：该调用同时把媒体输出绑定到指定 USB 设备（API 允许的
 * 强制路由方式），尽量避免系统重采样/混音；系统版本更低或设备未声明支持时只更新状态，
 * 不影响正常播放。
 *
 * 进阶能力：
 * - 实时输出 [UsbBitPerfectState]（状态 + 设备名 + 混音格式 + 源格式 + 严格匹配结果与限制提示）；
 * - 源采样率/位深与设备混音格式严格比对，DSD / MQA 给出明确限制告警；
 * - USB 设备插拔、切歌（[updateSourceFormat]）、暂停恢复（[refresh]）都会重新应用/复核；
 * - 所有系统调用均 `runCatching` 兜底，避免 OEM 实现差异导致崩溃。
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
    private var sourceFormat: UsbSourceFormat? = null

    @Volatile
    private var appliedDeviceId: Int? = null

    @Volatile
    private var appliedFormatKey: String? = null

    private val _state = MutableStateFlow(UsbBitPerfectState())
    val state: StateFlow<UsbBitPerfectState> = _state.asStateFlow()

    private var callbackRegistered = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            apply(forceRequest = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            apply(forceRequest = true)
        }
    }

    fun start(initialEnabled: Boolean) {
        enabled = initialEnabled
        val manager = audioManager
        if (manager != null && !callbackRegistered) {
            runCatching { manager.registerAudioDeviceCallback(deviceCallback, handler) }
            callbackRegistered = true
        }
        apply(forceRequest = true)
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        apply(forceRequest = true)
    }

    /** 切歌 / 播放器解析出音频格式后更新源格式，并立即复核匹配情况。 */
    fun updateSourceFormat(format: UsbSourceFormat?) {
        sourceFormat = format
        apply(forceRequest = false)
    }

    /** 暂停恢复、切歌开始等时机重新向系统请求 bit-perfect 属性（设备不变也会重设）。 */
    fun refresh() {
        apply(forceRequest = true)
    }

    fun release() {
        if (callbackRegistered) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(deviceCallback) }
            callbackRegistered = false
        }
        audioManager?.let { clearApplied(it) }
        sourceFormat = null
        _state.value = UsbBitPerfectState(status = UsbBitPerfectStatus.DISABLED)
    }

    private fun apply(forceRequest: Boolean) {
        if (Build.VERSION.SDK_INT < 34) {
            _state.value = baseState(
                resolveUsbBitPerfectStatus(
                    apiSupported = false,
                    enabled = enabled,
                    hasUsbDevice = false,
                    hasBitPerfectFormat = false,
                    requestSucceeded = false,
                ),
            )
            return
        }
        val manager = audioManager
        if (manager == null) {
            _state.value = baseState(UsbBitPerfectStatus.FAILED)
            return
        }
        if (!enabled) {
            clearApplied(manager)
            _state.value = baseState(
                resolveUsbBitPerfectStatus(
                    apiSupported = true,
                    enabled = false,
                    hasUsbDevice = false,
                    hasBitPerfectFormat = false,
                    requestSucceeded = false,
                ),
            )
            return
        }
        val device = findUsbOutputDevice(manager)
        if (device == null) {
            clearApplied(manager)
            _state.value = baseState(
                resolveUsbBitPerfectStatus(
                    apiSupported = true,
                    enabled = true,
                    hasUsbDevice = false,
                    hasBitPerfectFormat = false,
                    requestSucceeded = false,
                ),
            )
            return
        }
        val deviceName = usbDeviceName(device)
        val attrs = findBitPerfectMixerAttributes(manager, device)
        if (attrs == null) {
            clearApplied(manager)
            _state.value = baseState(
                resolveUsbBitPerfectStatus(
                    apiSupported = true,
                    enabled = true,
                    hasUsbDevice = true,
                    hasBitPerfectFormat = false,
                    requestSucceeded = false,
                ),
                deviceName = deviceName,
            )
            return
        }
        val formatKey = attributeKey(attrs)
        val alreadyApplied = appliedDeviceId == device.id && appliedFormatKey == formatKey
        val needRequest = forceRequest || !alreadyApplied
        if (!needRequest) {
            publishActive(deviceName, attrs)
            return
        }
        if (!alreadyApplied) {
            // 路由设备或格式发生变化：先清掉旧设备上的请求，再绑定到当前 USB 设备
            clearApplied(manager)
        }
        if (requestBitPerfect(manager, device, attrs)) {
            appliedDeviceId = device.id
            appliedFormatKey = formatKey
            publishActive(deviceName, attrs)
        } else {
            appliedDeviceId = null
            appliedFormatKey = null
            _state.value = baseState(
                resolveUsbBitPerfectStatus(
                    apiSupported = true,
                    enabled = true,
                    hasUsbDevice = true,
                    hasBitPerfectFormat = true,
                    requestSucceeded = false,
                ),
                deviceName = deviceName,
            )
        }
    }

    @RequiresApi(34)
    private fun publishActive(
        deviceName: String,
        attrs: AudioMixerAttributes,
    ) {
        val mixer = mixerFormatOf(attrs)
        val source = sourceFormat
        val compat = evaluateUsbBitPerfectCompatibility(source, mixer)
        _state.value = UsbBitPerfectState(
            status = UsbBitPerfectStatus.ACTIVE,
            deviceName = deviceName,
            mixerFormat = formatUsbMixerAttributes(attrs),
            sourceFormat = source?.displayLabel,
            formatMatched = compat.formatMatched,
            warnings = compat.warnings,
        )
    }

    private fun baseState(
        status: UsbBitPerfectStatus,
        deviceName: String? = null,
    ): UsbBitPerfectState {
        val source = sourceFormat
        return UsbBitPerfectState(
            status = status,
            deviceName = deviceName,
            mixerFormat = null,
            sourceFormat = source?.displayLabel,
            formatMatched = null,
            warnings = emptySet(),
        )
    }

    private fun usbDeviceName(device: AudioDeviceInfo): String =
        device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "USB Audio"

    @RequiresApi(34)
    private fun attributeKey(attrs: AudioMixerAttributes): String =
        "${attrs.format.sampleRate}:${attrs.format.encoding}:${attrs.mixerBehavior}"

    private fun clearApplied(manager: AudioManager) {
        if (Build.VERSION.SDK_INT < 34) return
        val devices = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            .orEmpty()
        val targetId = appliedDeviceId
        val targets = buildList {
            if (targetId != null) addAll(devices.filter { it.id == targetId })
            addAll(devices.filter { com.nichx.niplayer.player.kernel.audio.isUsbAudioDevice(it) })
        }.distinctBy { it.id }
        appliedDeviceId = null
        appliedFormatKey = null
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
