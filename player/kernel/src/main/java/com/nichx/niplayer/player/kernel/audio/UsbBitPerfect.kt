package com.nichx.niplayer.player.kernel.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi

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
 * 纯逻辑状态判定：根据系统版本、开关、USB 设备与设备能力决定对外状态。
 *
 * 优先级：关闭 → 系统不支持 → 无 USB 输出 → 设备无 bit-perfect 属性 → 请求成功/失败。
 */
fun resolveUsbBitPerfectStatus(
    apiSupported: Boolean,
    enabled: Boolean,
    hasUsbDevice: Boolean,
    hasBitPerfectFormat: Boolean,
    requestSucceeded: Boolean,
): UsbBitPerfectStatus = when {
    !enabled -> UsbBitPerfectStatus.DISABLED
    !apiSupported -> UsbBitPerfectStatus.UNSUPPORTED_API
    !hasUsbDevice -> UsbBitPerfectStatus.NO_USB_DEVICE
    !hasBitPerfectFormat -> UsbBitPerfectStatus.NO_BIT_PERFECT
    requestSucceeded -> UsbBitPerfectStatus.ACTIVE
    else -> UsbBitPerfectStatus.FAILED
}

/** bit-perfect 使用限制/源格式告警（纯逻辑判定，UI 据此给出明确提示）。 */
enum class UsbBitPerfectWarning {
    /** 源采样率与设备 bit-perfect 混音属性不一致，系统会重采样。 */
    SAMPLE_RATE_MISMATCH,

    /** 源位深与设备 bit-perfect 混音属性不一致。 */
    BIT_DEPTH_MISMATCH,

    /** 源位深未知，无法确认是否严格匹配。 */
    SOURCE_BIT_DEPTH_UNKNOWN,

    /** DSD 无法通过当前 Android 公开链路 bit-perfect 直通，会先转为 PCM。 */
    DSD_NOT_BIT_PERFECT,

    /** MQA 无展开解码器，只按普通 PCM/FLAC 解码。 */
    MQA_NOT_SUPPORTED,
}

/** 设备声明的 bit-perfect 混音 PCM 格式。 */
data class UsbMixerFormat(
    val sampleRateHz: Int,
    val bitDepth: Int,
) {
    val displayLabel: String get() = "$sampleRateHz Hz · $bitDepth bit"
}

/**
 * 当前播放源音频格式（用于与设备 bit-perfect 混音格式严格比对）。
 *
 * 纯数据、无 Android 依赖，便于 JVM 单测。
 */
data class UsbSourceFormat(
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channels: Int? = null,
    val container: String? = null,
    val isDsd: Boolean = false,
    val isMqa: Boolean = false,
) {
    /** 供界面展示的源格式文案，如「44100 Hz · 16 bit · FLAC」。 */
    val displayLabel: String
        get() = buildList {
            if (isDsd) add("DSD")
            sampleRateHz?.let { add("$it Hz") }
            bitDepth?.let { add("$it bit") }
            container?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
        }.joinToString(" · ").ifEmpty { "未知格式" }

    companion object {
        /** 根据文件名后缀与播放器解析出的 PCM 信息推断源格式（DSD / MQA 标记来自后缀或标题）。 */
        fun forFile(
            fileName: String?,
            sampleRateHz: Int? = null,
            bitDepth: Int? = null,
            channels: Int? = null,
        ): UsbSourceFormat {
            val name = fileName.orEmpty()
            val lower = name.substringAfterLast('.', "").lowercase()
            val ext = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it != name }?.uppercase()
            val isDsd = lower in setOf("dsf", "dff", "dsd")
            val isMqa = lower == "mqa" || name.contains("(MQA)", ignoreCase = true) ||
                name.contains("[MQA]", ignoreCase = true)
            return UsbSourceFormat(
                sampleRateHz = sampleRateHz,
                bitDepth = bitDepth,
                channels = channels,
                container = ext,
                isDsd = isDsd,
                isMqa = isMqa,
            )
        }
    }
}

/** 源格式与设备 bit-perfect 能力的兼容性评估结果。 */
data class UsbBitPerfectCompatibility(
    /** true=严格匹配；false=不匹配；null=信息不足无法判定。 */
    val formatMatched: Boolean?,
    val warnings: Set<UsbBitPerfectWarning>,
)

/**
 * 严格评估源格式是否与设备 bit-perfect 混音格式一致。
 *
 * 不修改任何系统状态，仅输出是否匹配与限制提示；DSD 必然需要转 PCM，不能算 bit-perfect 直通。
 */
fun evaluateUsbBitPerfectCompatibility(
    source: UsbSourceFormat?,
    device: UsbMixerFormat?,
): UsbBitPerfectCompatibility {
    if (source == null || device == null) {
        return UsbBitPerfectCompatibility(formatMatched = null, warnings = emptySet())
    }
    val warnings = linkedSetOf<UsbBitPerfectWarning>()
    var known = true
    var matched = true

    if (source.isDsd) {
        warnings += UsbBitPerfectWarning.DSD_NOT_BIT_PERFECT
        matched = false
    }
    if (source.isMqa) {
        warnings += UsbBitPerfectWarning.MQA_NOT_SUPPORTED
    }
    val srcRate = source.sampleRateHz
    if (srcRate != null) {
        if (srcRate != device.sampleRateHz) {
            warnings += UsbBitPerfectWarning.SAMPLE_RATE_MISMATCH
            matched = false
        }
    } else {
        known = false
    }
    val srcBits = source.bitDepth
    if (srcBits != null) {
        if (srcBits != device.bitDepth) {
            warnings += UsbBitPerfectWarning.BIT_DEPTH_MISMATCH
            matched = false
        }
    } else if (!source.isDsd) {
        warnings += UsbBitPerfectWarning.SOURCE_BIT_DEPTH_UNKNOWN
        known = false
    }
    return UsbBitPerfectCompatibility(
        formatMatched = when {
            matched && known -> true
            !matched -> false
            else -> null
        },
        warnings = warnings,
    )
}

/** 控制器对外暴露的完整状态：状态机 + 当前设备/混音格式 + 源格式与限制提示。 */
data class UsbBitPerfectState(
    val status: UsbBitPerfectStatus = UsbBitPerfectStatus.DISABLED,
    val deviceName: String? = null,
    val mixerFormat: String? = null,
    val sourceFormat: String? = null,
    val formatMatched: Boolean? = null,
    val warnings: Set<UsbBitPerfectWarning> = emptySet(),
)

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

/**
 * 把系统给出的 [AudioMixerAttributes] 转成可比较的 [UsbMixerFormat]。
 *
 * 编码无法识别时位深返回 null，供上层展示为未知。
 */
@RequiresApi(34)
fun mixerFormatOf(attributes: AudioMixerAttributes): UsbMixerFormat? {
    val format = attributes.format
    if (format.sampleRate <= 0) return null
    val bits = bitDepthOfAudioEncoding(format.encoding) ?: return null
    return UsbMixerFormat(sampleRateHz = format.sampleRate, bitDepth = bits)
}

/** 把 `android.media.AudioFormat` 编码换算成位深。 */
fun bitDepthOfAudioEncoding(encoding: Int): Int? = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT -> 8
    AudioFormat.ENCODING_PCM_16BIT -> 16
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
    AudioFormat.ENCODING_PCM_32BIT -> 32
    AudioFormat.ENCODING_PCM_FLOAT -> 32
    else -> null
}

/** 把 bit-perfect 混音属性格式化成「44100 Hz · 16 bit」供设置页展示。 */
@RequiresApi(34)
fun formatUsbMixerAttributes(attributes: AudioMixerAttributes): String {
    val format = attributes.format
    val bits = bitDepthOfAudioEncoding(format.encoding)
    val bitText = if (bits != null) "$bits bit" else "PCM"
    return "${format.sampleRate} Hz · $bitText"
}
