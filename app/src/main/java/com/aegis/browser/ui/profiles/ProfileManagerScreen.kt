package com.aegis.browser.ui.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.browser.data.model.FingerprintProfile

/**
 * Fingerprint profile roster.
 *
 * Stateless by design: every read is a parameter, every mutation is a callback,
 * so a `ProfileViewModel`, a preview harness or a test can drive it without
 * touching the real [com.aegis.browser.fingerprint.ProfileManager].
 *
 * @param profiles every persisted profile, in whatever order the host prefers.
 * @param activeProfileId id of the profile the browser is currently running as.
 * @param onOpenUrl asks the host to navigate an in-app tab to a URL.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileManagerScreen(
    profiles: List<FingerprintProfile>,
    activeProfileId: String,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSwitchProfile: (FingerprintProfile) -> Unit,
    onLaunchProfile: (FingerprintProfile) -> Unit,
    onCreateRandomProfile: (groupName: String) -> Unit,
    onEditProfile: (FingerprintProfile) -> Unit,
    onCloneProfile: (FingerprintProfile) -> Unit,
    onDeleteProfile: (FingerprintProfile) -> Unit,
    onExportProfiles: () -> Unit,
    onImportProfiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // `All` is a pseudo-group; everything else is a real `groupName`.
    var selectedGroup by rememberSaveable { mutableStateOf(ALL_GROUPS) }
    var pendingDelete by remember { mutableStateOf<FingerprintProfile?>(null) }

    val groups = remember(profiles) {
        listOf(ALL_GROUPS) +
            profiles.map { it.normalisedGroup() }.distinct().sortedBy { group -> group.lowercase() }
    }

    // A group can disappear when its last profile is deleted or renamed away.
    LaunchedEffect(groups) {
        if (selectedGroup !in groups) selectedGroup = ALL_GROUPS
    }

    val visible = remember(profiles, selectedGroup) {
        if (selectedGroup == ALL_GROUPS) {
            profiles
        } else {
            profiles.filter { it.normalisedGroup() == selectedGroup }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "指纹环境",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append("共 ")
                                append(profiles.size)
                                append(" 个环境")
                                if (selectedGroup != ALL_GROUPS) {
                                    append(" · 当前显示 ")
                                    append(visible.size)
                                    append(" 个")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = onExportProfiles) {
                        Icon(
                            Icons.Filled.FileDownload,
                            contentDescription = "导出环境为 JSON",
                        )
                    }
                    IconButton(onClick = onImportProfiles) {
                        Icon(
                            Icons.Filled.FileUpload,
                            contentDescription = "从 JSON 导入环境",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    onCreateRandomProfile(
                        if (selectedGroup == ALL_GROUPS) DEFAULT_GROUP else selectedGroup,
                    )
                },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("随机新建环境") },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "self-test") {
                SelfTestCard(onOpenUrl = onOpenUrl)
            }

            item(key = "group-filter") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    groups.forEach { group ->
                        FilterChip(
                            selected = selectedGroup == group,
                            onClick = { selectedGroup = group },
                            label = {
                                Text(
                                    text = if (group == ALL_GROUPS) {
                                        "${groupDisplayLabel(group)} (${profiles.size})"
                                    } else {
                                        "$group (${profiles.count { it.normalisedGroup() == group }})"
                                    },
                                )
                            },
                        )
                    }
                }
            }

            if (visible.isEmpty()) {
                item(key = "empty") {
                    EmptyProfilesCard(
                        onCreateRandomProfile = {
                            onCreateRandomProfile(
                                if (selectedGroup == ALL_GROUPS) DEFAULT_GROUP else selectedGroup,
                            )
                        },
                    )
                }
            }

            items(items = visible, key = { it.id }) { profile ->
                ProfileCard(
                    profile = profile,
                    isActive = profile.id == activeProfileId,
                    onSwitchProfile = onSwitchProfile,
                    onLaunchProfile = onLaunchProfile,
                    onEditProfile = onEditProfile,
                    onCloneProfile = onCloneProfile,
                    onDeleteProfile = { pendingDelete = profile },
                )
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除该环境？") },
            text = {
                Text(
                    "「${target.name}」及其已保存的 Cookie 都将被移除，" +
                        "此操作无法撤销。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteProfile(target)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Self test
// ---------------------------------------------------------------------------

/** A public fingerprint-consistency checker the user can open in one tap. */
private data class SelfTestSite(
    val title: String,
    val subtitle: String,
    val url: String,
)

private val SELF_TEST_SITES = listOf(
    SelfTestSite(
        title = "BrowserLeaks",
        subtitle = "Canvas / WebGL / 字体",
        url = "https://browserleaks.com/canvas",
    ),
    SelfTestSite(
        title = "Pixelscan",
        subtitle = "一致性与 IP 检测",
        url = "https://pixelscan.net",
    ),
    SelfTestSite(
        title = "CreepJS",
        subtitle = "伪装破绽检测",
        url = "https://abrahamjuliot.github.io/creepjs/",
    ),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelfTestCard(onOpenUrl: (String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "指纹快速自测",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "在浏览器中打开在线检测站，确认当前激活环境的 Canvas、WebGL、" +
                    "WebRTC 与字体特征彼此一致。",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SELF_TEST_SITES.forEach { site ->
                    OutlinedButton(onClick = { onOpenUrl(site.url) }) {
                        Icon(
                            imageVector = Icons.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(text = site.title, style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = site.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Profile card
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileCard(
    profile: FingerprintProfile,
    isActive: Boolean,
    onSwitchProfile: (FingerprintProfile) -> Unit,
    onLaunchProfile: (FingerprintProfile) -> Unit,
    onEditProfile: (FingerprintProfile) -> Unit,
    onCloneProfile: (FingerprintProfile) -> Unit,
    onDeleteProfile: (FingerprintProfile) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = profile.name.ifBlank { "未命名环境" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isActive) {
                    AegisBadge(
                        text = "当前激活",
                        container = MaterialTheme.colorScheme.primary,
                        content = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AegisBadge(
                    text = presetLabel(profile.osPreset),
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    content = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                AegisBadge(text = groupDisplayLabel(profile.normalisedGroup()))
                AegisBadge(
                    text = proxyLabel(profile),
                    mono = true,
                    container = if (profile.isDirectProxy()) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    },
                    content = if (profile.isDirectProxy()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                )
            }

            Spacer(Modifier.height(10.dp))

            // Spoof surface: one badge per layer so a disabled layer is obvious.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                spoofBadges(profile).forEach { (layer, mode) ->
                    val alarmed = mode == MODE_OFF || mode == MODE_BLOCK
                    AegisBadge(
                        text = "${layerLabel(layer)} ${modeLabel(mode)}",
                        mono = true,
                        container = if (alarmed) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        content = if (alarmed) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            if (profile.notes.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = profile.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(4.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                if (isActive) {
                    TextButton(onClick = { onLaunchProfile(profile) }) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("启动")
                    }
                } else {
                    TextButton(onClick = { onSwitchProfile(profile) }) {
                        Icon(
                            Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("切换")
                    }
                }
                TextButton(onClick = { onEditProfile(profile) }) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("编辑")
                }
                TextButton(onClick = { onCloneProfile(profile) }) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("克隆")
                }
                TextButton(
                    onClick = { onDeleteProfile(profile) },
                    enabled = !profile.isDefault,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("删除")
                }
            }

            if (profile.isDefault) {
                Text(
                    text = "内置默认环境 — 始终保留作为兜底方案。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyProfilesCard(onCreateRandomProfile: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "该分组暂无环境",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "新建一个随机化虚拟设备，用一套独立指纹开始浏览。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onCreateRandomProfile) { Text("随机新建环境") }
    }
}

/** Small pill used for every status token on this screen. */
@Composable
private fun AegisBadge(
    text: String,
    container: Color = MaterialTheme.colorScheme.surfaceVariant,
    content: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    mono: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = container,
        contentColor = content,
    ) {
        Text(
            text = text,
            style = if (mono) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.labelSmall
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------------------
// Presentation helpers (pure, reusable by previews and tests)
// ---------------------------------------------------------------------------

internal const val ALL_GROUPS = "All"
internal const val DEFAULT_GROUP = "Default"
private const val MODE_OFF = "OFF"
private const val MODE_BLOCK = "BLOCK"

/** Blank group names are normalised once, here, so filtering and display agree. */
internal fun FingerprintProfile.normalisedGroup(): String =
    groupName.trim().ifBlank { DEFAULT_GROUP }

internal fun FingerprintProfile.isDirectProxy(): Boolean =
    proxyType.trim().uppercase() == "DIRECT" || proxyHost.isBlank()

/** 仅用于展示的分组中文名；持久化值本身保持不变。 */
internal fun groupDisplayLabel(group: String): String = when (group) {
    ALL_GROUPS -> "全部"
    DEFAULT_GROUP -> "默认"
    else -> group
}

/** 仅用于展示的伪装模式 / 代理类型中文标签；数据值本身保持不变。 */
internal fun modeLabel(mode: String): String = when (mode.trim().uppercase()) {
    "NOISE" -> "噪声"
    "BLOCK" -> "屏蔽"
    "OFF" -> "关闭"
    "MASK" -> "伪装"
    "DISABLED" -> "禁用"
    "ALTERED" -> "改写"
    "REAL" -> "真实"
    "DIRECT" -> "直连"
    else -> mode
}

/** 仅用于展示的指纹层中文名称。 */
internal fun layerLabel(layer: String): String = when (layer) {
    "Fonts" -> "字体"
    "Audio" -> "音频"
    else -> layer
}

/** `DIRECT`, or `HTTP 10.0.0.2:8080` for a configured proxy. */
internal fun proxyLabel(profile: FingerprintProfile): String {
    val type = profile.proxyType.trim().uppercase().ifBlank { "DIRECT" }
    if (type == "DIRECT") return "DIRECT"
    val host = profile.proxyHost.trim()
    if (host.isBlank()) return "$type（未填写主机）"
    val port = profile.proxyPort
    return if (port in 1..65535) "$type $host:$port" else "$type $host"
}

/** Human labels for the persisted `osPreset` enum keys. */
internal fun presetLabel(osPreset: String): String = when (osPreset.trim().uppercase()) {
    "ANDROID_CHROME" -> "Android"
    "IOS_SAFARI" -> "iOS Safari"
    "WINDOWS_CHROME" -> "Windows"
    "WINDOWS_EDGE" -> "Windows Edge"
    "MACOS_CHROME" -> "macOS"
    "LINUX_CHROME" -> "Linux"
    else -> osPreset.trim().replace('_', ' ').ifBlank { "未知" }
}

/**
 * The five layers the card shows, in a stable order, paired with their mode.
 *
 * Fonts has no mode column in the model, so masking collapses it to `MASK`/`OFF`.
 */
internal fun spoofBadges(profile: FingerprintProfile): List<Pair<String, String>> = listOf(
    "Canvas" to profile.canvasMode.trim().uppercase().ifBlank { MODE_OFF },
    "WebGL" to profile.webglMode.trim().uppercase().ifBlank { MODE_OFF },
    "WebRTC" to profile.webrtcMode.trim().uppercase().ifBlank { MODE_OFF },
    "Audio" to profile.audioMode.trim().uppercase().ifBlank { MODE_OFF },
    "Fonts" to if (profile.fontsMasking) "MASK" else MODE_OFF,
)
