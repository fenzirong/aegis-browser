package com.aegis.browser.ui.extensions

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.extensions.ExtensionStore
import com.aegis.browser.extensions.ExtensionStoreClient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Outcome of the last install action, rendered as a banner. */
data class ExtensionUiStatus(
    val message: String,
    val isError: Boolean = false,
    /** `true` while a network/local install is in flight. */
    val busy: Boolean = false,
)

/**
 * Chrome / Edge extension manager.
 *
 * Stateless by design: everything is a parameter or a callback, so the host
 * (a ViewModel-backed route or a preview) owns every side effect — store
 * downloads, the SAF picker, enable/disable persistence and uninstall.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExtensionManagerScreen(
    extensions: List<InstalledExtension>,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onInstallFromInput: (String) -> Unit,
    onInstallLocalFile: () -> Unit,
    onToggleEnabled: (InstalledExtension, Boolean) -> Unit,
    onOpenPopup: (InstalledExtension) -> Unit,
    onOpenOptions: (InstalledExtension) -> Unit,
    onUninstall: (InstalledExtension) -> Unit,
    modifier: Modifier = Modifier,
    status: ExtensionUiStatus? = null,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var pendingUninstall by remember { mutableStateOf<InstalledExtension?>(null) }

    val busy = status?.busy == true
    val resolved = remember(input) { resolveInputPreview(input) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Extensions",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append("Chrome & Edge")
                                if (extensions.isNotEmpty()) {
                                    append(" · ")
                                    append(extensions.count { it.enabled })
                                    append("/")
                                    append(extensions.size)
                                    append(" enabled")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "stores") {
                StoreShortcuts(onOpenUrl = onOpenUrl)
            }

            item(key = "direct-install") {
                DirectInstallCard(
                    input = input,
                    onInputChange = { input = it },
                    resolved = resolved,
                    busy = busy,
                    onInstall = { onInstallFromInput(input.trim()) },
                )
            }

            item(key = "local-install") {
                OutlinedButton(
                    onClick = onInstallLocalFile,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                ) {
                    Icon(
                        Icons.Filled.FileOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Install Local .crx / .zip / .user.js")
                }
            }

            status?.let { current ->
                item(key = "status") {
                    StatusBanner(status = current)
                }
            }

            item(key = "installed-header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Installed",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = extensions.size.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (extensions.isEmpty()) {
                item(key = "empty") {
                    EmptyExtensionsCard()
                }
            }

            items(items = extensions, key = { it.id }) { extension ->
                ExtensionCard(
                    extension = extension,
                    onToggleEnabled = { enabled -> onToggleEnabled(extension, enabled) },
                    onOpenPopup = { onOpenPopup(extension) },
                    onOpenOptions = { onOpenOptions(extension) },
                    onUninstall = { pendingUninstall = extension },
                )
            }
        }
    }

    pendingUninstall?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("Uninstall extension?") },
            text = {
                Text(
                    "\"${target.name}\" and its extracted files will be removed. " +
                        "Anything it injected into open pages stops immediately.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUninstall = null
                        onUninstall(target)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("Uninstall")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) { Text("Cancel") }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Store shortcuts
// ---------------------------------------------------------------------------

@Composable
private fun StoreShortcuts(onOpenUrl: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StoreCard(
            title = "Chrome Web Store",
            subtitle = "chromewebstore.google.com",
            onClick = { onOpenUrl(CHROME_WEB_STORE_URL) },
            modifier = Modifier.weight(1f),
        )
        StoreCard(
            title = "Edge Add-ons",
            subtitle = "microsoftedge.microsoft.com",
            onClick = { onOpenUrl(EDGE_ADDONS_URL) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StoreCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Icon(
                Icons.Filled.Storefront,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "Open", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Direct install
// ---------------------------------------------------------------------------

@Composable
private fun DirectInstallCard(
    input: String,
    onInputChange: (String) -> Unit,
    resolved: ResolvedInput?,
    busy: Boolean,
    onInstall: () -> Unit,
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
                text = "Install Directly",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                label = { Text("Store URL or extension ID") },
                placeholder = { Text("https://chromewebstore.google.com/detail/…") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !busy,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                ),
                isError = input.isNotBlank() && resolved == null,
                supportingText = {
                    val hint = when {
                        input.isBlank() ->
                            "Accepts a Chrome Web Store URL, an Edge Add-ons URL, " +
                                "or a 32-character extension id."
                        resolved != null ->
                            "Resolved: ${resolved.storeLabel} · ${resolved.extensionId}"
                        else ->
                            "Unrecognised reference — paste a store URL or a 32-char id."
                    }
                    Text(hint)
                },
            )
            Button(
                onClick = onInstall,
                modifier = Modifier.fillMaxWidth(),
                enabled = input.isNotBlank() && resolved != null && !busy,
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Installing…")
                } else {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Install")
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(status: ExtensionUiStatus) {
    val container: Color
    val content: Color
    when {
        status.isError -> {
            container = MaterialTheme.colorScheme.errorContainer
            content = MaterialTheme.colorScheme.onErrorContainer
        }
        status.busy -> {
            container = MaterialTheme.colorScheme.surfaceVariant
            content = MaterialTheme.colorScheme.onSurfaceVariant
        }
        else -> {
            container = MaterialTheme.colorScheme.primaryContainer
            content = MaterialTheme.colorScheme.onPrimaryContainer
        }
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (status.busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = content,
                )
            } else {
                Icon(
                    imageVector = if (status.isError) {
                        Icons.Filled.ErrorOutline
                    } else {
                        Icons.Filled.CheckCircle
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = status.message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Installed extension card
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtensionCard(
    extension: InstalledExtension,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenPopup: () -> Unit,
    onOpenOptions: () -> Unit,
    onUninstall: () -> Unit,
) {
    var expanded by remember(extension.id) { mutableStateOf(false) }

    val permissions = remember(extension.permissionsJson) {
        parseStringList(extension.permissionsJson)
    }
    val hostPermissions = remember(extension.hostPermissionsJson) {
        parseStringList(extension.hostPermissionsJson)
    }
    val hasPermissions = permissions.isNotEmpty() || hostPermissions.isNotEmpty()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = extension.name.ifBlank { extension.id },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "v" + extension.version.ifBlank { "—" },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = extension.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }

            Spacer(Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ExtensionBadge(
                    text = sourceLabel(extension.source),
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    content = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                ExtensionBadge(
                    text = "MV${extension.manifestVersion}",
                    mono = true,
                    container = if (extension.manifestVersion >= 3) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    content = if (extension.manifestVersion >= 3) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    },
                )
                if (!extension.enabled) {
                    ExtensionBadge(text = "DISABLED")
                }
            }

            if (extension.description.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = extension.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) 8 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(4.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                if (extension.defaultPopup != null) {
                    TextButton(onClick = onOpenPopup) {
                        Icon(
                            Icons.Filled.Extension,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Popup")
                    }
                }
                if (extension.optionsPage != null) {
                    TextButton(onClick = onOpenOptions) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Options")
                    }
                }
                if (hasPermissions) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Icon(
                            imageVector = if (expanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.KeyboardArrowDown
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Permissions (" +
                                (permissions.size + hostPermissions.size) + ")",
                        )
                    }
                }
                TextButton(
                    onClick = onUninstall,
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
                    Text("Uninstall")
                }
            }

            if (expanded && hasPermissions) {
                Spacer(Modifier.height(4.dp))
                PermissionGroup(title = "API", values = permissions)
                PermissionGroup(title = "Hosts", values = hostPermissions)
            }
        }
    }
}

@Composable
private fun PermissionGroup(title: String, values: List<String>) {
    if (values.isEmpty()) return

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        values.forEach { value ->
            Text(
                text = "• $value",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ExtensionBadge(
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

@Composable
private fun EmptyExtensionsCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No extensions installed", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Install from the Chrome Web Store, Microsoft Edge Add-ons, " +
                "or a local .crx / .zip / .user.js file.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

internal const val CHROME_WEB_STORE_URL = "https://chromewebstore.google.com/"
internal const val EDGE_ADDONS_URL = "https://microsoftedge.microsoft.com/addons/"

/** A user-typed reference that [ExtensionStoreClient] has successfully parsed. */
internal data class ResolvedInput(
    val extensionId: String,
    val storeLabel: String,
)

/**
 * Offline validation for the install box.
 *
 * [ExtensionStoreClient.resolveInput] is a pure parser (no network, no I/O), so
 * previewing the resolved id here keeps the Install button honest without
 * touching the install path.
 */
internal fun resolveInputPreview(input: String): ResolvedInput? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val ref = runCatching { ExtensionStoreClient.resolveInput(trimmed) }.getOrNull() ?: return null
    val label = when (ref.store) {
        ExtensionStore.CHROME_WEB_STORE -> "Chrome"
        ExtensionStore.EDGE_ADDONS -> "Edge"
        ExtensionStore.LOCAL -> "Local"
    }
    return ResolvedInput(extensionId = ref.extensionId, storeLabel = label)
}

/** `CHROME_WEB_STORE` / `EDGE_ADDONS` / `LOCAL` / `USERSCRIPT` → a short badge label. */
internal fun sourceLabel(source: String): String = when (source.trim().uppercase()) {
    "CHROME_WEB_STORE", "CHROME", "CWS" -> "Chrome"
    "EDGE_ADDONS", "EDGE", "EDGE_ADDON" -> "Edge"
    "USERSCRIPT", "USER_SCRIPT", "TAMPERMONKEY" -> "Userscript"
    else -> "Local"
}

private val jsonCodec = Json { ignoreUnknownKeys = true }

/** Reused non-reified serializer; `manifest *Json` columns are `["a","b"]` arrays. */
private val stringListSerializer = ListSerializer(String.serializer())

/**
 * Decodes one of the manifest `*Json` columns.
 *
 * The columns are plain JSON arrays of strings; a malformed or legacy value
 * degrades to an empty list instead of crashing the list.
 */
internal fun parseStringList(raw: String): List<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
    return runCatching {
        jsonCodec.decodeFromString(stringListSerializer, trimmed)
    }.getOrDefault(emptyList()).filter { it.isNotBlank() }
}
