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
                            text = "Fingerprint Profiles",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(profiles.size)
                                append(if (profiles.size == 1) " profile" else " profiles")
                                if (selectedGroup != ALL_GROUPS) {
                                    append(" · ")
                                    append(visible.size)
                                    append(" shown")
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
                actions = {
                    IconButton(onClick = onExportProfiles) {
                        Icon(
                            Icons.Filled.FileDownload,
                            contentDescription = "Export profiles as JSON",
                        )
                    }
                    IconButton(onClick = onImportProfiles) {
                        Icon(
                            Icons.Filled.FileUpload,
                            contentDescription = "Import profiles from JSON",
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
                text = { Text("Random Profile") },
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
                                        "$ALL_GROUPS (${profiles.size})"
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
            title = { Text("Delete profile?") },
            text = {
                Text(
                    "\"${target.name}\" and its stored cookies will be removed. " +
                        "This cannot be undone.",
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
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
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
        subtitle = "Canvas / WebGL / fonts",
        url = "https://browserleaks.com/canvas",
    ),
    SelfTestSite(
        title = "Pixelscan",
        subtitle = "Consistency & IP check",
        url = "https://pixelscan.net",
    ),
    SelfTestSite(
        title = "CreepJS",
        subtitle = "Lie detection",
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
                text = "Quick Fingerprint Self-Test",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Open a live detector in the browser to confirm the active " +
                    "profile's canvas, WebGL, WebRTC and font surfaces agree.",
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
                    text = profile.name.ifBlank { "Unnamed profile" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isActive) {
                    AegisBadge(
                        text = "ACTIVE",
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
                AegisBadge(text = profile.normalisedGroup())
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
                        text = "$layer $mode",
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
                        Text("Launch")
                    }
                } else {
                    TextButton(onClick = { onSwitchProfile(profile) }) {
                        Icon(
                            Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Switch")
                    }
                }
                TextButton(onClick = { onEditProfile(profile) }) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(onClick = { onCloneProfile(profile) }) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Clone")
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
                    Text("Delete")
                }
            }

            if (profile.isDefault) {
                Text(
                    text = "Built-in default profile — always kept as a fallback.",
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
            text = "No profiles in this group",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Create a randomised virtual device to start browsing with a " +
                "distinct fingerprint.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onCreateRandomProfile) { Text("Add Random Profile") }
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

/** `DIRECT`, or `HTTP 10.0.0.2:8080` for a configured proxy. */
internal fun proxyLabel(profile: FingerprintProfile): String {
    val type = profile.proxyType.trim().uppercase().ifBlank { "DIRECT" }
    if (type == "DIRECT") return "DIRECT"
    val host = profile.proxyHost.trim()
    if (host.isBlank()) return "$type (no host)"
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
    else -> osPreset.trim().replace('_', ' ').ifBlank { "Unknown" }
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
