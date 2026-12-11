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
                                    "New Profile"
                                } else {
                                    "Edit Profile"
                                },
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, contentDescription = "Cancel")
                            }
                        },
                        actions = {
                            TextButton(onClick = onDismiss) { Text("Cancel") }
                            Button(
                                onClick = { onSave(draft.normalised()) },
                                enabled = canSave,
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Text("Save")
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
                    EditorSection(title = "Identity", subtitle = "How this profile is labelled.") {
                        TextInput(
                            label = "Name",
                            value = draft.name,
                            onValueChange = { draft = draft.copy(name = it) },
                            singleLine = true,
                            isError = draft.name.isBlank(),
                            supportingText = if (draft.name.isBlank()) {
                                "A name is required."
                            } else {
                                null
                            },
                        )
                        TextInput(
                            label = "Group",
                            value = draft.groupName,
                            onValueChange = { draft = draft.copy(groupName = it) },
                            singleLine = true,
                        )
                        TextInput(
                            label = "Notes",
                            value = draft.notes,
                            onValueChange = { draft = draft.copy(notes = it) },
                            minLines = 2,
                            maxLines = 4,
                        )

                        Spacer(Modifier.height(2.dp))
                        Text("OS preset", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = "Tapping a preset rewrites the UA, platform, locale, " +
                                "timezone, screen metrics and WebGL strings together.",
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
                                Text("Randomize Seed")
                            }
                        }
                        Text(
                            text = "The seed drives every generated noise value: same seed " +
                                "means an identical fingerprint across sessions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // --------------------------------------- browser / device
                    EditorSection(
                        title = "Browser & Device",
                        subtitle = "User agent, locale and hardware surface.",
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
                            label = "Platform (navigator.platform)",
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
                            label = "Timezone",
                            value = draft.timezone,
                            onValueChange = { draft = draft.copy(timezone = it) },
                            singleLine = true,
                            mono = true,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IntInput(
                                label = "Screen width",
                                value = draft.screenWidth,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(screenWidth = it) },
                            )
                            IntInput(
                                label = "Screen height",
                                value = draft.screenHeight,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(screenHeight = it) },
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FloatInput(
                                label = "Pixel ratio",
                                value = draft.devicePixelRatio,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(devicePixelRatio = it) },
                            )
                            IntInput(
                                label = "CPU cores",
                                value = draft.hardwareConcurrency,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(hardwareConcurrency = it) },
                            )
                            IntInput(
                                label = "Memory (GB)",
                                value = draft.deviceMemory,
                                modifier = Modifier.weight(1f),
                                onValueChange = { draft = draft.copy(deviceMemory = it) },
                            )
                        }
                    }

                    // ----------------------------------------- spoof controls
                    EditorSection(
                        title = "Spoof Controls",
                        subtitle = "Noise keeps a surface stable; block hides it.",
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
                            label = "WebGL vendor",
                            value = draft.webglVendor,
                            onValueChange = { draft = draft.copy(webglVendor = it) },
                            singleLine = true,
                            mono = true,
                        )
                        TextInput(
                            label = "WebGL renderer",
                            value = draft.webglRenderer,
                            onValueChange = { draft = draft.copy(webglRenderer = it) },
                            minLines = 2,
                            maxLines = 3,
                            mono = true,
                        )
                        HorizontalDivider()
                        ModeChips(
                            label = "Audio",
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
                            label = "WebRTC public IP",
                            value = draft.webrtcPublicIp,
                            onValueChange = { draft = draft.copy(webrtcPublicIp = it) },
                            singleLine = true,
                            mono = true,
                            enabled = draft.webrtcMode.trim().uppercase() != MODE_REAL,
                            supportingText = if (
                                draft.webrtcMode.trim().uppercase() == MODE_ALTERED
                            ) {
                                "Used when WebRTC is ALTERED; leave empty to derive it from " +
                                    "the proxy."
                            } else {
                                null
                            },
                        )
                        HorizontalDivider()
                        SettingSwitch(
                            title = "ClientRects noise",
                            subtitle = "Perturb getBoundingClientRect by sub-pixel amounts.",
                            checked = draft.clientRectsNoise,
                            onCheckedChange = { draft = draft.copy(clientRectsNoise = it) },
                        )
                        SettingSwitch(
                            title = "Fonts masking",
                            subtitle = "Answer font probing with the preset's font list.",
                            checked = draft.fontsMasking,
                            onCheckedChange = { draft = draft.copy(fontsMasking = it) },
                        )
                        SettingSwitch(
                            title = "Battery spoof",
                            subtitle = "Report a stable charging state and level.",
                            checked = draft.batterySpoof,
                            onCheckedChange = { draft = draft.copy(batterySpoof = it) },
                        )
                        SettingSwitch(
                            title = "MediaDevices spoof",
                            subtitle = "Enumerate a device set that matches the UA.",
                            checked = draft.mediaDevicesSpoof,
                            onCheckedChange = { draft = draft.copy(mediaDevicesSpoof = it) },
                        )
                        SettingSwitch(
                            title = "Do Not Track",
                            subtitle = "Send a DNT: 1 request header.",
                            checked = draft.doNotTrack,
                            onCheckedChange = { draft = draft.copy(doNotTrack = it) },
                        )
                    }

                    // ---------------------------------------- network proxy
                    EditorSection(
                        title = "Network Proxy",
                        subtitle = "Egress is bound to this profile.",
                    ) {
                        ModeChips(
                            label = "Proxy type",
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
                                label = "Host",
                                value = draft.proxyHost,
                                onValueChange = { draft = draft.copy(proxyHost = it) },
                                singleLine = true,
                                mono = true,
                                enabled = !directProxy,
                                modifier = Modifier.weight(2f),
                            )
                            IntInput(
                                label = "Port",
                                value = draft.proxyPort,
                                onValueChange = { draft = draft.copy(proxyPort = it) },
                                enabled = !directProxy,
                                isError = !directProxy && draft.proxyPort !in 1..65535,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextInput(
                            label = "Username",
                            value = draft.proxyUsername,
                            onValueChange = { draft = draft.copy(proxyUsername = it) },
                            singleLine = true,
                            enabled = !directProxy,
                        )
                        TextInput(
                            label = "Password",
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
                                            "Hide proxy password"
                                        } else {
                                            "Show proxy password"
                                        },
                                    )
                                }
                            },
                        )
                        if (!directProxy && draft.proxyUsername.isNotBlank()) {
                            Text(
                                text = "WebView's proxy override has no credential channel - " +
                                    "front the proxy with an IP allow-list.",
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
                                    Text("Testing…")
                                } else {
                                    Text("Test Proxy")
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
                                            "Proxy reachable"
                                        } else {
                                            "Proxy unreachable"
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
                        title = "Cookies",
                        subtitle = "Per-profile cookie jar snapshot.",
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
                                Text("Import Cookies (JSON/Netscape)")
                            }
                            OutlinedButton(onClick = { onExportCookies(draft) }) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Export Cookies")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = { onSave(draft.normalised()) },
                            enabled = canSave,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save Profile")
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
        label = { Text("Seed") },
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
                    label = { Text(option) },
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
    if (host.isBlank()) return "$type · no endpoint"
    return "$type · $host:${profile.proxyPort}"
}

private fun cookieSummary(cookiesJson: String): String {
    val trimmed = cookiesJson.trim()
    return when {
        trimmed.isEmpty() || trimmed == "[]" -> "No cookies stored for this profile."
        trimmed.startsWith("[") -> "JSON payload · ${trimmed.length} chars"
        else -> "Netscape payload · ${trimmed.length} chars"
    }
}
