package com.nichx.niplayer.feature.home.settings

import com.nichx.niplayer.feature.home.R
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nichx.niplayer.datastore.AudioSettings
import com.nichx.niplayer.player.kernel.audio.EqualizerResponse
import com.nichx.niplayer.designsystem.components.NiGlassSwitch
import com.nichx.niplayer.designsystem.components.NiScaffold
import com.nichx.niplayer.designsystem.components.NiSlider
import com.nichx.niplayer.designsystem.components.NiTopBar
import com.nichx.niplayer.designsystem.components.NiVerticalSlider
import com.nichx.niplayer.designsystem.theme.NiExtraColors
import java.util.Locale
import kotlin.math.abs

private const val EQ_MIN_MB = AudioSettings.MIN_BAND_MB
private const val EQ_MAX_MB = AudioSettings.MAX_BAND_MB
private const val EQ_RANGE = EQ_MAX_MB - EQ_MIN_MB

private data class EqPreset(@StringRes val nameRes: Int, val gains: IntArray) {
    override fun equals(other: Any?) = other is EqPreset && nameRes == other.nameRes
    override fun hashCode() = nameRes.hashCode()
}

private val BUILTIN_PRESETS: List<EqPreset> = listOf(
    EqPreset(R.string.equalizer_preset_flat, intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
    EqPreset(R.string.equalizer_preset_pop, intArrayOf(-100, 100, 300, 500, 400, 300, 200, 200, 300, 300)),
    EqPreset(R.string.equalizer_preset_rock, intArrayOf(500, 400, 200, -100, -100, 100, 300, 500, 600, 600)),
    EqPreset(R.string.equalizer_preset_jazz, intArrayOf(300, 200, 100, 200, -100, -100, 0, 200, 300, 400)),
    EqPreset(R.string.equalizer_preset_classical, intArrayOf(400, 300, 200, 0, -100, -100, 0, 200, 300, 400)),
    EqPreset(R.string.equalizer_preset_bass, intArrayOf(900, 700, 500, 200, 0, -100, -200, -200, -300, -300)),
    EqPreset(R.string.equalizer_preset_treble, intArrayOf(-300, -200, -100, 0, 0, 200, 500, 700, 800, 800)),
)

@Composable
fun EqualizerSettingsScreen(
    onBack: () -> Unit = {},
    onApplyToPlayer: () -> Unit = {},
    onApplyLiveToPlayer: () -> Unit = {},
) {
    var enabled by remember { mutableStateOf(AudioSettings.equalizerEnabled) }
    var selectedPreset by remember { mutableStateOf(matchBuiltinPreset(readCurrentGains())) }
    // 用于触发预设切换后各控件刷新
    var refreshKey by remember { mutableStateOf(0) }
    var curveTick by remember { mutableStateOf(0) }
    val applyEqualizer: () -> Unit = onApplyToPlayer
    val applyEqualizerLive: () -> Unit = onApplyLiveToPlayer

    NiScaffold(
        topBar = {
            NiTopBar(
                title = stringResource(R.string.equalizer_title),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(padding.calculateTopPadding()))
            // 总开关
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
                        Text(
                            text = stringResource(R.string.equalizer_enable),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.equalizer_enable_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    NiGlassSwitch(checked = enabled, onCheckedChange = {
                        enabled = it
                        AudioSettings.equalizerEnabled = it
                        applyEqualizer()
                    })
                }
            }

            // 预设（横向滚动卡片）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(NiExtraColors.current.surfaceLevel2)
                    .padding(vertical = 16.dp),
            ) {
                Text(
                    text = stringResource(R.string.equalizer_presets),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 18.dp),
                )
                Spacer(Modifier.size(12.dp))
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        PresetCard(
                            name = stringResource(R.string.equalizer_preset_custom),
                            isSelected = selectedPreset == -1,
                            enabled = enabled,
                            onClick = {
                                selectedPreset = -1
                                AudioSettings.equalizerPresetIndex = -1
                            },
                        )
                    }
                    itemsIndexed(BUILTIN_PRESETS) { index, preset ->
                        val isSelected = selectedPreset == index
                        PresetCard(
                            name = stringResource(preset.nameRes),
                            isSelected = isSelected,
                            enabled = enabled,
                            onClick = {
                                selectedPreset = index
                                preset.gains.forEachIndexed { band, gain ->
                                    AudioSettings.setBandLevel(band, gain)
                                }
                                AudioSettings.equalizerPresetIndex = index
                                refreshKey++
                                applyEqualizerLive()
                            },
                        )
                    }
                }
            }

            // 频响曲线：实时显示 10 段 + 前级叠加后的响应
            SectionCard {
                Text(
                    text = stringResource(R.string.equalizer_response_curve),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.equalizer_response_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.size(12.dp))
                val curve = remember(refreshKey, curveTick) {
                    val levels = IntArray(AudioSettings.BAND_COUNT) { AudioSettings.getBandLevel(it) }
                    EqualizerResponse.computeCurveDb(levels, AudioSettings.equalizerPreampMb)
                }
                val lineColor = if (enabled) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp),
                ) {
                    val w = size.width
                    val h = size.height
                    val centerY = h / 2f
                    val maxDb = 18f
                    // 0dB 与 ±12dB 参考线
                    drawLine(gridColor, Offset(0f, centerY), Offset(w, centerY), strokeWidth = 1.dp.toPx())
                    listOf(-12f, 12f).forEach { db ->
                        val y = centerY - db / maxDb * (h / 2f) * 0.92f
                        drawLine(
                            gridColor.copy(alpha = 0.55f),
                            Offset(0f, y),
                            Offset(w, y),
                            strokeWidth = 0.5.dp.toPx(),
                        )
                    }
                    val path = Path()
                    curve.forEachIndexed { index, db ->
                        val x = if (curve.size <= 1) 0f else index.toFloat() / (curve.size - 1) * w
                        val y = centerY - db / maxDb * (h / 2f) * 0.92f
                        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path = path,
                        color = lineColor,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("20 Hz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("1 kHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("20 kHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // 10 段频段调节（横向滚动的纵向滑块）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(NiExtraColors.current.surfaceLevel2)
                    .padding(horizontal = 12.dp, vertical = 20.dp),
            ) {
                Text(
                    text = stringResource(R.string.equalizer_bands),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Spacer(Modifier.size(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    AudioSettings.BAND_FREQUENCIES_HZ.forEachIndexed { index, freq ->
                        VerticalEqBandSlider(
                            label = formatFrequency(freq),
                            levelMb = AudioSettings.getBandLevel(index),
                            enabled = enabled,
                            refreshKey = refreshKey,
                            onLevelChange = { newLevel ->
                                AudioSettings.setBandLevel(index, newLevel)
                                if (selectedPreset != -1) selectedPreset = -1
                                curveTick++
                                applyEqualizerLive()
                            },
                            modifier = Modifier.width(40.dp),
                        )
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )

                Text(
                    text = if (enabled) {
                        stringResource(R.string.equalizer_custom_hint)
                    } else {
                        stringResource(R.string.equalizer_disabled_hint)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }

            // 前级增益
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.equalizer_preamp),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.equalizer_preamp_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Text(
                        text = formatGain(AudioSettings.equalizerPreampMb),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.size(8.dp))
                var preampMb by remember(refreshKey) { mutableStateOf(AudioSettings.equalizerPreampMb) }
                NiSlider(
                    value = preampMb.toFloat(),
                    onValueChange = { value ->
                        val snapped = value.toInt()
                        preampMb = snapped
                        AudioSettings.equalizerPreampMb = snapped
                        curveTick++
                        applyEqualizerLive()
                    },
                    valueRange = AudioSettings.MIN_PREAMP_MB.toFloat()..AudioSettings.MAX_PREAMP_MB.toFloat(),
                    enabled = enabled,
                    modifier = Modifier.alpha(if (enabled) 1f else 0.5f),
                )
            }

            // 声道平衡
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.equalizer_balance),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.equalizer_balance_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Text(
                        text = formatBalance(AudioSettings.balance),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.size(8.dp))
                var balance by remember(refreshKey) { mutableStateOf(AudioSettings.balance) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.equalizer_balance_left),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NiSlider(
                        value = balance,
                        onValueChange = { value ->
                            val snapped = if (abs(value) < 0.05f) 0f else value
                            balance = snapped
                            AudioSettings.balance = snapped
                            applyEqualizerLive()
                        },
                        valueRange = -1f..1f,
                        enabled = enabled,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                            .alpha(if (enabled) 1f else 0.5f),
                    )
                    Text(
                        text = stringResource(R.string.equalizer_balance_right),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 单声道
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
                        Text(
                            text = stringResource(R.string.equalizer_mono),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.equalizer_mono_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    var mono by remember { mutableStateOf(AudioSettings.mono) }
                    NiGlassSwitch(checked = mono, enabled = enabled, onCheckedChange = {
                        mono = it
                        AudioSettings.mono = it
                        applyEqualizerLive()
                    })
                }
            }

            Spacer(Modifier.height(padding.calculateBottomPadding()))
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(NiExtraColors.current.surfaceLevel2)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        content()
    }
}

/** 将预设卡片。选中：primary 描边 + 淡背景 + 勾；未选中：淡描边。 */
@Composable
private fun PresetCard(
    name: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    val backgroundColor = if (isSelected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .background(backgroundColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isSelected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 纵向均衡器频段滑块：增益值在滑块上方，频率标签在下方，0 dB 中线由参考线标示。
 */
@Composable
private fun VerticalEqBandSlider(
    label: String,
    levelMb: Int,
    enabled: Boolean,
    refreshKey: Int,
    onLevelChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sliderValue by remember(levelMb, refreshKey) { mutableStateOf(levelMb.toFloat()) }
    val displayValue = sliderValue

    val sliderHeight = 240.dp
    val sliderWidth = 36.dp

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = formatGain(displayValue.toInt()),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (enabled) {
                when {
                    displayValue > 0 -> MaterialTheme.colorScheme.primary
                    displayValue < 0 -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurface
                }
            } else {
                MaterialTheme.colorScheme.outline
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
        )

        Spacer(Modifier.size(8.dp))

        Box(
            modifier = Modifier
                .width(sliderWidth)
                .height(sliderHeight),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val midY = size.height * (EQ_MAX_MB.toFloat() / EQ_RANGE)
                        drawLine(
                            color = Color.Gray.copy(alpha = 0.3f),
                            start = Offset(0f, midY),
                            end = Offset(size.width, midY),
                            strokeWidth = 1f,
                        )
                    },
            )
            NiVerticalSlider(
                value = sliderValue,
                onValueChange = {
                    sliderValue = it
                    onLevelChange(it.toInt())
                },
                valueRange = EQ_MIN_MB.toFloat()..EQ_MAX_MB.toFloat(),
                enabled = enabled,
                modifier = Modifier
                    .width(sliderWidth)
                    .height(sliderHeight),
            )
        }

        Spacer(Modifier.size(8.dp))

        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.7f else 0.4f),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** 将 mB 增益格式化为 dB 字符串。 */
private fun formatGain(levelMb: Int): String {
    val db = levelMb / 100.0
    return when {
        db > 0 -> String.format(Locale.ROOT, "+%.1f", db)
        db < 0 -> String.format(Locale.ROOT, "%.1f", db)
        else -> "0"
    }
}

/** 频率标签：1000 Hz 以上以 kHz 记。 */
private fun formatFrequency(hz: Int): String =
    if (hz >= 1000) "${hz / 1000}k" else hz.toString()

/** 声道平衡标签：居中 / 左 xx% / 右 xx%。 */
@Composable
private fun formatBalance(balance: Float): String {
    val percent = (abs(balance) * 100).toInt()
    return when {
        percent == 0 -> stringResource(R.string.equalizer_balance_center)
        balance < 0f -> stringResource(R.string.equalizer_balance_left_value, percent)
        else -> stringResource(R.string.equalizer_balance_right_value, percent)
    }
}

private fun readCurrentGains(): IntArray =
    IntArray(AudioSettings.BAND_COUNT) { AudioSettings.getBandLevel(it) }

private fun matchBuiltinPreset(gains: IntArray): Int {
    for ((index, preset) in BUILTIN_PRESETS.withIndex()) {
        if (preset.gains.contentEquals(gains)) return index
    }
    return -1
}
