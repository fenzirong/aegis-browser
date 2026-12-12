package com.aegis.browser.ui.profiles

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.fingerprint.FingerprintPreset
import com.aegis.browser.fingerprint.FingerprintPresets
import kotlin.random.Random

/**
 * Full-screen editor for one [FingerprintProfile].
 *
 * Pure UDF: the dialog owns a private working copy ([draft]) and only reports
 * the finished profile through [onSave]. Nothing here knows about Room, a
 * repository or a ViewModel.
 *
 * @param onTestProxy invoked with the current draft; the host should probe the
 *   proxy and hand a `(ok, latencyMs, message)` triple back through the
 *   supplied callback. It is safe to call that callback off the main thread —
 *   it is marshalled back here.
 * @param onImportCookies the host may show a SAF picker and return the raw
 *   JSON/Netscape payload through the supplied callback.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileEditorDialog(
    profile: FingerprintProfile,
    onDismiss: () -> Unit,
    onSave: (FingerprintProfile) -> Unit,
    onTestProxy: (FingerprintProfile, (Boolean, Long, String) -> Unit) -> Unit,
    onImportCookies: (onLoaded: (String) -> Unit) -> Unit,
    onExportCookies: (FingerprintProfile) -> Unit,
) {
    var draft by remember(profile.id) { mutableStateOf(profile) }
    var testing by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<ProxyProbe?>(null) }
    var showPassword by remember { mutableStateOf(false) }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val directProxy = draft.proxyType.trim().uppercase() == PROXY_DIRECT
    val proxyReady = directProxy ||
        (draft.proxyHost.isNotBlank() && draft.proxyPort in 1..65535)
    val canSave = draft.name.isNotBlank() && draft.userAgent.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = if (profile.name.isBlank()) {
                                    "新建环境"
                                } else {
                                    "编辑环境"
                                },
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, contentDescription = "取消")
                            }
                        },
                        actions = {
                            TextButton(onClick = onDismiss) { Text("取消") }
                            Button(
                                onClick = { onSave(draft.normalised()) },
                                enabled = canSave,
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Text("保存")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ),
                    )
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // ------------------------------------------------ identity
                    EditorSection(title = "标识信息", subtitle = "该环境在列表中的名称与标注。") {
                        TextInput(
                            label = "名称",
                            value = draft.name,
                            onValueChange = { draft = draft.copy(name = it) },
                            singleLine = true,
                            isError = draft.name.isBlank(),
                            supportingText = if (draft.name.isBlank()) {
                                "名称为必填项。"
                            } else {
                                null
                            },
                        )
                        TextInput(
                            label = "分组",
                            value = draft.groupName,
                            onValueChange = { draft = draft.copy(groupName = it) },
                            singleLine = true,
                        )
                        TextInput(
                            label = "备注",
                            value = draft.notes,
                            onValueChange = { draft = draft.copy(notes = it) },
                            minLines = 2,
                            maxLines = 4,
                        )

                        Spacer(Modifier.height(2.dp))
                        Text("系统预设", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = "点击一个预设会同时重写 UA、平台、语言、时区、" +
                                "屏幕参数与 WebGL 字符串。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FingerprintPresets.all().forEach { preset ->
                                FilterChip(
                                    selected = FingerprintPresets.presetFor(draft.osPreset).key ==
                                        preset.key,
                                    onClick = { draft = draft.applyPreset(preset) },
                                    label = { Text(presetChipLabel(preset.key)) },
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SeedInput(
                                value = draft.seed,
                                onValueChange = { draft = draft.copy(seed = it) },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = { draft = draft.copy(seed = Random.nextLong()) },
                            ) {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("随机种子")
                            }
                        }
                        Text(
                            text = "种子派生全部噪声值：同一种子意味着跨会话完全一致的指纹。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // --------------------------------------- browser / device
                    EditorSection(
                        title = "浏览器与设备",
                        subtitle = "User-Agent、语言区域与硬件参数。",
                    ) {
                        TextInput(
                            label = "User-Agent",
                            value = draft.userAgent,
                            onValueChange = { draft = draft.copy(userAgent = it) },
                            minLines = 2,
                            maxLines = 4,
                            mono = true,
                            isError = draft.userAgent.isBlank(),
                        )
                        TextInput(
                            label = "平台（navigator.platform）",
                            value = draft.platform,
                            onValueChange = { draft = draft.copy(platform = it) },
                            singleLine = true,
                            mono = true,
                        )
                        TextInput(
                            label = "Accept-Language",
                            value = draft.acceptLanguage,
                            onValueChange = { draft = draft.copy(acceptLanguage = it) },
                            singleLine = true,
                            mono = true,
                        )
                        TextInput(
                            label = "时区",
                            value = draft.timezone,
                            onValueChange = { draft = draft.copy(timezone = it) },
                            singleLine = true,
                            mono = true,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IntInput(
                                label = "屏幕宽度",
                                value = draft.screenWidth,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(screenWidth = it) },
                            )
                            IntInput(
                                label = "屏幕高度",
                                value = draft.screenHeight,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(screenHeight = it) },
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FloatInput(
                                label = "像素比",
                                value = draft.devicePixelRatio,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(devicePixelRatio = it) },
                            )
                            IntInput(
                                label = "CPU 核心数",
                                value = draft.hardwareConcurrency,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(hardwareConcurrency = it) },
                            )
                            IntInput(
                                label = "内存（GB）",
                                value = draft.deviceMemory,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(deviceMemory = it) },
                            )
                        }
                    }

                    // ----------------------------------------- spoof controls
                    EditorSection(
                        title = "指纹伪装",
                        subtitle = "噪声让该特征保持稳定值，屏蔽则直接隐藏。",
                    ) {
                        ModeChips(
                            label = "Canvas",
                            options = listOf(MODE_NOISE, MODE_BLOCK, MODE_OFF),
                            selected = draft.canvasMode,
                            onSelect = { draft = draft.copy(canvasMode = it) },
                        )
                        ModeChips(
                            label = "WebGL",
                            options = listOf(MODE_NOISE, MODE_BLOCK, MODE_OFF),
                            selected = draft.webglMode,
                            onSelect = { draft = draft.copy(webglMode = it) },
                        )
                        TextInput(
                            label = "WebGL 厂商",
                            value = draft.webglVendor,
                            onValueChange = { draft = draft.copy(webglVendor = it) },
                            singleLine = true,
                            mono = true,
                        )
                        TextInput(
                            label = "WebGL 渲染器",
                            value = draft.webglRenderer,
                            onValueChange = { draft = draft.copy(webglRenderer = it) },
                            minLines = 2,
                            maxLines = 3,
                            mono = true,
                        )
                        HorizontalDivider()
                        ModeChips(
                            label = "音频",
                            options = listOf(MODE_NOISE, MODE_OFF),
                            selected = draft.audioMode,
                            onSelect = { draft = draft.copy(audioMode = it) },
                        )
                        ModeChips(
                            label = "WebRTC",
                            options = listOf(MODE_DISABLED, MODE_ALTERED, MODE_REAL),
                            selected = draft.webrtcMode,
                            onSelect = { draft = draft.copy(webrtcMode = it) },
                        )
                        TextInput(
                            label = "WebRTC 公网 IP",
                            value = draft.webrtcPublicIp,
                            onValueChange = { draft = draft.copy(webrtcPublicIp = it) },
                            singleLine = true,
                            mono = true,
                            enabled = draft.webrtcMode.trim().uppercase() != MODE_REAL,
                            supportingText = if (
                                draft.webrtcMode.trim().uppercase() == MODE_ALTERED
                            ) {
                                "仅在 WebRTC 为「改写」时生效；留空则由代理自动推导。"
                            } else {
                                null
                            },
                        )
                        HorizontalDivider()
                        SettingSwitch(
                            title = "ClientRects 噪声",
                            subtitle = "以亚像素级偏移扰动 getBoundingClientRect 的返回值。",
                            checked = draft.clientRectsNoise,
                            onCheckedChange = { draft = draft.copy(clientRectsNoise = it) },
                        )
                        SettingSwitch(
                            title = "字体伪装",
                            subtitle = "以预设的字体列表应答字体探测。",
                            checked = draft.fontsMasking,
                            onCheckedChange = { draft = draft.copy(fontsMasking = it) },
                        )
                        SettingSwitch(
                            title = "电池信息伪装",
                            subtitle = "上报稳定一致的充电状态与电量。",
                            checked = draft.batterySpoof,
                            onCheckedChange = { draft = draft.copy(batterySpoof = it) },
                        )
                        SettingSwitch(
                            title = "媒体设备伪装",
                            subtitle = "枚举与 UA 相匹配的设备列表。",
                            checked = draft.mediaDevicesSpoof,
                            onCheckedChange = { draft = draft.copy(mediaDevicesSpoof = it) },
                        )
                        SettingSwitch(
                            title = "禁止跟踪（DNT）",
                            subtitle = "发送 DNT: 1 请求头。",
                            checked = draft.doNotTrack,
                            onCheckedChange = { draft = draft.copy(doNotTrack = it) },
                        )
                    }

                    // ---------------------------------------- network proxy
                    EditorSection(
                        title = "网络代理",
                        subtitle = "该环境的出网流量统一走此代理。",
                    ) {
                        ModeChips(
                            label = "代理类型",
                            options = listOf(
                                PROXY_DIRECT,
                                PROXY_HTTP,
                                PROXY_HTTPS,
                                PROXY_SOCKS5,
                            ),
                            selected = draft.proxyType,
                            onSelect = { chosen ->
                                draft = draft.copy(proxyType = chosen.trim().uppercase())
                                probe = null
                            },
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextInput(
                                label = "主机",
                                value = draft.proxyHost,
                                onValueChange = { draft = draft.copy(proxyHost = it) },
                                singleLine = true,
                                mono = true,
                                enabled = !directProxy,
                                modifier = Modifier.weight(2f),
                            )
                            IntInput(
                                label = "端口",
                                value = draft.proxyPort,
                                onValueChange = { draft = draft.copy(proxyPort = it) },
                                enabled = !directProxy,
                                isError = !directProxy && draft.proxyPort !in 1..65535,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextInput(
                            label = "用户名",
                            value = draft.proxyUsername,
                            onValueChange = { draft = draft.copy(proxyUsername = it) },
                            singleLine = true,
                            enabled = !directProxy,
                        )
                        TextInput(
                            label = "密码",
                            value = draft.proxyPassword,
                            onValueChange = { draft = draft.copy(proxyPassword = it) },
                            singleLine = true,
                            enabled = !directProxy,
                            visualTransformation = if (showPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector = if (showPassword) {
                                            Icons.Filled.VisibilityOff
                                        } else {
                                            Icons.Filled.Visibility
                                        },
                                        contentDescription = if (showPassword) {
                                            "隐藏代理密码"
                                        } else {
                                            "显示代理密码"
                                        },
                                    )
                                }
                            },
                        )
                        if (!directProxy && draft.proxyUsername.isNotBlank()) {
                            Text(
                                text = "WebView 的代理设置没有独立凭据通道 —— 请改为 IP 白名单放行。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    testing = true
                                    probe = null
                                    onTestProxy(draft) { ok, latencyMs, message ->
                                        mainHandler.post {
                                            testing = false
                                            probe = ProxyProbe(ok, latencyMs, message)
                                        }
                                    }
                                },
                                enabled = proxyReady && !testing,
                            ) {
                                if (testing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("测试中…")
                                } else {
                                    Text("测试代理")
                                }
                            }
                            Text(
                                text = proxySummary(draft),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        probe?.let { result ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (result.ok) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                                contentColor = if (result.ok) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = if (result.ok) {
                                            "代理可用"
                                        } else {
                                            "代理不可达"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "${result.message} · ${result.latencyMs} ms",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }

                    // ---------------------------------------------- cookies
                    EditorSection(
                        title = "Cookie 管理",
                        subtitle = "该环境独立的 Cookie 存储快照。",
                    ) {
                        Text(
                            text = cookieSummary(draft.cookiesJson),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onImportCookies { raw ->
                                        if (raw.isNotBlank()) {
                                            draft = draft.copy(cookiesJson = raw)
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Filled.Upload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("导入 Cookie（JSON / Netscape）")
                            }
                            OutlinedButton(onClick = { onExportCookies(draft) }) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("导出 Cookie")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                            Text("取消")
                        }
                        Button(
                            onClick = { onSave(draft.normalised()) },
                            enabled = canSave,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("保存环境")
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Building blocks
// ---------------------------------------------------------------------------

private const val MODE_NOISE = "NOISE"
private const val MODE_BLOCK = "BLOCK"
private const val MODE_OFF = "OFF"
private const val MODE_DISABLED = "DISABLED"
private const val MODE_ALTERED = "ALTERED"
private const val MODE_REAL = "REAL"

private const val PROXY_DIRECT = "DIRECT"
private const val PROXY_HTTP = "HTTP"
private const val PROXY_HTTPS = "HTTPS"
private const val PROXY_SOCKS5 = "SOCKS5"

/** 仅用于展示的模式/代理类型中文标签；选项值本身保持原样。 */
private fun optionLabel(option: String): String = when (option.trim().uppercase()) {
    MODE_NOISE -> "噪声"
    MODE_BLOCK -> "屏蔽"
    MODE_OFF -> "关闭"
    MODE_DISABLED -> "禁用"
    MODE_ALTERED -> "改写"
    MODE_REAL -> "真实"
    "DIRECT" -> "直连"
    "HTTP" -> "HTTP"
    "HTTPS" -> "HTTPS"
    "SOCKS5" -> "SOCKS5"
    else -> option
}

/** Result of a proxy probe, as handed back by the host. */
private data class ProxyProbe(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
)

/** A titled group of related fields. */
@Composable
private fun EditorSection(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun TextInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 5,
    mono: Boolean = false,
    isError: Boolean = false,
    enabled: Boolean = true,
    supportingText: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    // The hint is a sibling Text rather than OutlinedTextField's slot so the
    // nullable-composable-lambda plumbing stays trivial.
    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            enabled = enabled,
            isError = isError,
            textStyle = if (mono) {
                MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            visualTransformation = visualTransformation,
            trailingIcon = trailingIcon,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        )
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(start = 16.dp, top = 2.dp),
            )
        }
    }
}

/**
 * Integer field that tolerates transient empty/invalid text.
 *
 * The displayed text is local so a half-typed value is never clobbered; it is
 * re-synced whenever [value] changes from the outside (e.g. a preset tap).
 */
@Composable
private fun IntInput(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
) {
    var text by remember { mutableStateOf(value.toString()) }

    LaunchedEffect(value) {
        if (text.trim().toIntOrNull() != value) text = value.toString()
    }

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val digits = raw.filter { it.isDigit() }.take(7)
            text = digits
            if (digits.isNotEmpty()) digits.toIntOrNull()?.let(onValueChange)
        },
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        enabled = enabled,
        isError = isError,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

/** Float variant of [IntInput]; collapses extra separators instead of fighting the user. */
@Composable
private fun FloatInput(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var text by remember { mutableStateOf(trimFloat(value)) }

    LaunchedEffect(value) {
        if (text.trim().toFloatOrNull() != value) text = trimFloat(value)
    }

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val cleaned = raw
                .filter { it.isDigit() || it == '.' || it == ',' }
                .replace(',', '.')
                .let { candidate ->
                    var result = StringBuilder(candidate.length)
                    var dotSeen = false
                    candidate.forEach { ch ->
                        if (ch == '.') {
                            if (!dotSeen) {
                                dotSeen = true
                                result.append(ch)
                            }
                        } else {
                            result.append(ch)
                        }
                    }
                    result.toString()
                }
                .take(7)
            text = cleaned
            if (cleaned.isNotEmpty() && cleaned != ".") {
                cleaned.toFloatOrNull()?.let(onValueChange)
            }
        },
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

/** 64-bit seed field; a leading `-` is allowed because `Random.nextLong()` can be negative. */
@Composable
private fun SeedInput(
    value: Long,
    onValueChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember { mutableStateOf(value.toString()) }

    LaunchedEffect(value) {
        if (text.trim().toLongOrNull() != value) text = value.toString()
    }

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val cleaned = buildString {
                raw.forEachIndexed { index, ch ->
                    if (ch.isDigit()) append(ch)
                    if (ch == '-' && index == 0) append(ch)
                }
            }.take(20)
            text = cleaned
            if (cleaned.isNotEmpty() && cleaned != "-") {
                cleaned.toLongOrNull()?.let(onValueChange)
            }
        },
        label = { Text("种子") },
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

/** Row of mutually exclusive chips for a string-valued mode. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeChips(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val current = selected.trim().uppercase().ifBlank { options.first() }
    // Surface an unknown persisted value rather than showing nothing selected.
    val values = if (current in options) options else options + current

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            values.forEach { option ->
                FilterChip(
                    selected = option == current,
                    onClick = { onSelect(option) },
                    label = { Text(optionLabel(option)) },
                )
            }
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

/** Rewrites every preset-owned field, leaving identity, seed and proxy alone. */
private fun FingerprintProfile.applyPreset(preset: FingerprintPreset): FingerprintProfile = copy(
    osPreset = preset.key,
    userAgent = preset.userAgent,
    platform = preset.platform,
    acceptLanguage = preset.acceptLanguage,
    timezone = preset.timezone,
    screenWidth = preset.screenWidth,
    screenHeight = preset.screenHeight,
    devicePixelRatio = preset.devicePixelRatio,
    hardwareConcurrency = preset.hardwareConcurrency,
    deviceMemory = preset.deviceMemory,
    webglVendor = preset.webglVendor,
    webglRenderer = preset.webglRenderer,
)

/** Trimmed, group-normalised copy that is safe to persist. */
private fun FingerprintProfile.normalised(): FingerprintProfile = copy(
    name = name.trim(),
    groupName = groupName.trim().ifBlank { DEFAULT_GROUP },
    notes = notes.trim(),
    proxyHost = proxyHost.trim(),
    proxyUsername = proxyUsername.trim(),
    proxyType = proxyType.trim().uppercase().ifBlank { PROXY_DIRECT },
    updatedAt = System.currentTimeMillis(),
)

private fun presetChipLabel(key: String): String = when (key.uppercase()) {
    "ANDROID_CHROME" -> "Android"
    "IOS_SAFARI" -> "iOS Safari"
    "WINDOWS_CHROME" -> "Windows"
    "WINDOWS_EDGE" -> "Win Edge"
    "MACOS_CHROME" -> "macOS"
    "LINUX_CHROME" -> "Linux"
    else -> key.replace('_', ' ')
}

/** `2.625` rather than `2.6250001`, and `2` rather than `2.0`. */
private fun trimFloat(value: Float): String {
    val asInt = value.toInt()
    return if (value == asInt.toFloat()) asInt.toString() else value.toString()
}

private fun proxySummary(profile: FingerprintProfile): String {
    val type = profile.proxyType.trim().uppercase().ifBlank { PROXY_DIRECT }
    if (type == PROXY_DIRECT) return "DIRECT"
    val host = profile.proxyHost.trim()
    if (host.isBlank()) return "$type · 未填写地址"
    return "$type · $host:${profile.proxyPort}"
}

private fun cookieSummary(cookiesJson: String): String {
    val trimmed = cookiesJson.trim()
    return when {
        trimmed.isEmpty() || trimmed == "[]" -> "该环境暂无 Cookie。"
        trimmed.startsWith("[") -> "JSON 数据 · ${trimmed.length} 字符"
        else -> "Netscape 数据 · ${trimmed.length} 字符"
    }
}
