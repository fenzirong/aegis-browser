package com.aegis.browser.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aegis.browser.data.model.BrowserSettings

/** Engine ids must match `SearchEngineManager.BUILTIN_ENGINES`. */
private val SEARCH_ENGINES: List<Pair<String, String>> = listOf(
    "google" to "Google",
    "bing" to "Bing",
    "duckduckgo" to "DuckDuckGo",
    "baidu" to "\u767e\u5ea6",
    "yandex" to "Yandex",
    "brave" to "Brave Search",
    "custom" to "Custom\u2026",
)

private const val CUSTOM_ENGINE_ID = "custom"

/**
 * Global browser preferences.
 *
 * Everything is driven by the immutable [settings] snapshot and reported back
 * through [onSettingsChange], so the screen stays a pure function of state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: BrowserSettings,
    modifier: Modifier = Modifier,
    appVersion: String = "0.1.0",
    onSettingsChange: (BrowserSettings) -> Unit = {},
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { SectionHeader("Search engine") }
            item {
                SearchEnginePicker(
                    settings = settings,
                    onSettingsChange = onSettingsChange,
                )
            }

            item { SectionHeader("Privacy & Shield") }
            item {
                SwitchRow(
                    title = "AdBlock",
                    subtitle = "Block ad and tracking network requests.",
                    checked = settings.adBlockEnabled,
                    onCheckedChange = { onSettingsChange(settings.copy(adBlockEnabled = it)) },
                )
            }
            item {
                SwitchRow(
                    title = "Tracker Shield",
                    subtitle = "Strip known analytics and fingerprint beacons.",
                    checked = settings.blockTrackers,
                    onCheckedChange = { onSettingsChange(settings.copy(blockTrackers = it)) },
                )
            }
            item {
                SwitchRow(
                    title = "DNS over HTTPS",
                    subtitle = "Resolve domains through an encrypted DNS endpoint.",
                    checked = settings.dohEnabled,
                    onCheckedChange = { onSettingsChange(settings.copy(dohEnabled = it)) },
                )
            }
            item {
                SwitchRow(
                    title = "Force Dark Mode",
                    subtitle = "Apply a dark theme to sites that lack one.",
                    checked = settings.forceDarkMode,
                    onCheckedChange = { onSettingsChange(settings.copy(forceDarkMode = it)) },
                )
            }
            item {
                SwitchRow(
                    title = "Desktop Mode by Default",
                    subtitle = "Request desktop viewports for new tabs.",
                    checked = settings.desktopModeDefault,
                    onCheckedChange = { onSettingsChange(settings.copy(desktopModeDefault = it)) },
                )
            }
            item {
                SwitchRow(
                    title = "Restore Tabs on Startup",
                    subtitle = "Reopen the tabs that were active when you left.",
                    checked = settings.restoreTabsOnStartup,
                    onCheckedChange = {
                        onSettingsChange(settings.copy(restoreTabsOnStartup = it))
                    },
                )
            }

            item { SectionHeader("Appearance") }
            item {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        text = "Toolbar Position",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val positions = listOf("BOTTOM" to "Bottom", "TOP" to "Top")
                    val selectedIndex = if (settings.toolbarPosition.uppercase() == "TOP") 1 else 0
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        positions.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = selectedIndex == index,
                                onClick = {
                                    onSettingsChange(
                                        settings.copy(toolbarPosition = option.first),
                                    )
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = positions.size,
                                ),
                                label = { Text(option.second) },
                            )
                        }
                    }
                }
            }

            item { SectionHeader("Data & Backup") }
            item {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onExportBackup,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FileUpload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Full Backup (JSON)")
                    }
                    OutlinedButton(
                        onClick = onImportBackup,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Import Full Backup (JSON)")
                    }
                    Text(
                        text = "Backups include profiles, bookmarks and settings. " +
                            "Passwords are never exported.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            item { SectionHeader("About") }
            item { AboutCard(appVersion = appVersion) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchEnginePicker(
    settings: BrowserSettings,
    onSettingsChange: (BrowserSettings) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedId = settings.searchEngineId.lowercase()
    val selectedLabel = SEARCH_ENGINES.firstOrNull { it.first == selectedId }?.second
        ?: settings.searchEngineId

    Column {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = selectedLabel,
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text("Default search engine") },
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                SEARCH_ENGINES.forEach { (id, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            expanded = false
                            onSettingsChange(settings.copy(searchEngineId = id))
                        },
                    )
                }
            }
        }

        if (selectedId == CUSTOM_ENGINE_ID) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.customSearchUrl,
                onValueChange = { onSettingsChange(settings.copy(customSearchUrl = it)) },
                label = { Text("Custom search URL") },
                placeholder = { Text("https://example.com/search?q=%s") },
                singleLine = true,
                supportingText = {
                    Text("Use %s (or {query}) where the query belongs.")
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AboutCard(appVersion: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Aegis Browser",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Version $appVersion",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))
            AboutLine(
                label = "Kernel",
                value = "Custom Chromium-WebView compatibility kernel",
            )
            AboutLine(
                label = "Extensions",
                value = "CRX2 / CRX3 (MV2 + MV3) installer",
            )
            AboutLine(
                label = "Fingerprint",
                value = "Antidetect fingerprint engine",
            )
            AboutLine(
                label = "Privacy",
                value = "On-device AdBlock, tracker shield, DoH",
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Built for isolated browsing profiles on Android.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun AboutLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodySmall)
    }
}
