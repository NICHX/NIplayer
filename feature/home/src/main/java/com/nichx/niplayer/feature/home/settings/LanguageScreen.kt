package com.nichx.niplayer.feature.home.settings

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nichx.niplayer.datastore.LanguageSettings
import com.nichx.niplayer.feature.home.R

/**
 * 语言设置页：选择应用界面语言（跟随系统 / 简体中文 / 英文）。
 *
 * 切换后立即持久化，并通过 [Activity.recreate] 重建 Activity 让新 Locale 生效。
 *
 * @param onBack 返回回调
 */
@Composable
fun LanguageScreen(
    onBack: () -> Unit = {},
) {
    SettingsPage(
        title = stringResource(R.string.language_title),
        onBack = onBack,
    ) {
        LanguageSettingsContent()
    }
}

/** 语言选择内容（设置大类页与独立页共用）。 */
@Composable
internal fun LanguageSettingsContent() {
    val context = LocalContext.current
    val currentMode by LanguageSettings.languageFlow.collectAsStateWithLifecycle()

    SettingsGroupSection(title = stringResource(R.string.language_mode)) {
        LanguageSettings.Mode.entries.forEachIndexed { index, mode ->
            LanguageOption(
                mode = mode,
                isSelected = currentMode == mode,
                onClick = {
                    if (mode != currentMode) {
                        LanguageSettings.setLanguageMode(mode)
                        (context as? Activity)?.recreate()
                    }
                },
            )
            if (index < LanguageSettings.Mode.entries.size - 1) {
                SettingsRowDivider()
            }
        }
    }
    SettingsCard(modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = stringResource(R.string.language_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun LanguageOption(
    mode: LanguageSettings.Mode,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconTile(icon = mode.icon())
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(
                text = stringResource(mode.labelRes()),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = stringResource(R.string.selected),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun LanguageSettings.Mode.icon(): ImageVector = when (this) {
    LanguageSettings.Mode.SYSTEM -> Icons.Filled.Settings
    LanguageSettings.Mode.SIMPLIFIED_CHINESE -> Icons.Filled.Translate
    LanguageSettings.Mode.ENGLISH -> Icons.Filled.Language
}

private fun LanguageSettings.Mode.labelRes(): Int = when (this) {
    LanguageSettings.Mode.SYSTEM -> R.string.language_mode_system
    LanguageSettings.Mode.SIMPLIFIED_CHINESE -> R.string.language_mode_chinese
    LanguageSettings.Mode.ENGLISH -> R.string.language_mode_english
}
