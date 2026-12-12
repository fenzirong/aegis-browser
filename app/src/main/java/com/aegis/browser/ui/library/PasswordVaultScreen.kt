package com.aegis.browser.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.browser.data.model.SavedCredential
import com.aegis.browser.features.PasswordVaultManager

/** Bullet mask for an unrevealed password. */
private const val PASSWORD_MASK = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"

/**
 * Encrypted password vault.
 *
 * The screen never sees plaintext until the user taps reveal: decryption is
 * delegated to [onDecryptPassword], and the returned value is cached only for
 * the lifetime of the composition.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordVaultScreen(
    credentials: List<SavedCredential>,
    onDecryptPassword: (SavedCredential) -> String,
    modifier: Modifier = Modifier,
    onSaveCredential: (origin: String, username: String, password: String) -> Unit = { _, _, _ -> },
    onDeleteCredential: (SavedCredential) -> Unit = {},
    onCopyText: (String) -> Unit = {},
    generatePassword: () -> String = { PasswordVaultManager.generateStrongPassword(16) },
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SavedCredential?>(null) }
    val revealedIds = remember { mutableStateMapOf<String, String>() }
    val decryptFailed = remember { mutableStateMapOf<String, Boolean>() }

    val visibleCredentials = remember(credentials, searchQuery) {
        val query = searchQuery.trim()
        credentials
            .asSequence()
            .filter { credential ->
                query.isEmpty() ||
                    credential.origin.contains(query, ignoreCase = true) ||
                    credential.username.contains(query, ignoreCase = true)
            }
            .sortedWith(compareBy({ it.origin.lowercase() }, { it.username.lowercase() }))
            .toList()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("密码库") },
                actions = {
                    IconButton(onClick = { showEditor = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "添加账号密码")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("按网站或用户名搜索") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "清除搜索")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                ),
            )

            if (visibleCredentials.isEmpty()) {
                EmptyVaultState(
                    hasFilters = searchQuery.isNotBlank(),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visibleCredentials, key = { it.id }) { credential ->
                        CredentialCard(
                            credential = credential,
                            revealedPassword = revealedIds[credential.id],
                            revealFailed = decryptFailed[credential.id] == true,
                            onToggleReveal = {
                                if (revealedIds.containsKey(credential.id)) {
                                    revealedIds.remove(credential.id)
                                } else {
                                    val decrypted = runCatching {
                                        onDecryptPassword(credential)
                                    }.getOrNull()
                                    if (decrypted.isNullOrEmpty()) {
                                        decryptFailed[credential.id] = true
                                    } else {
                                        decryptFailed[credential.id] = false
                                        revealedIds[credential.id] = decrypted
                                    }
                                }
                            },
                            onCopy = {
                                val decrypted = revealedIds[credential.id]
                                    ?: runCatching { onDecryptPassword(credential) }.getOrNull()
                                if (decrypted.isNullOrEmpty()) {
                                    decryptFailed[credential.id] = true
                                } else {
                                    onCopyText(decrypted)
                                }
                            },
                            onDelete = { pendingDelete = credential },
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        AddCredentialDialog(
            generatePassword = generatePassword,
            onDismiss = { showEditor = false },
            onConfirm = { origin, username, password ->
                showEditor = false
                onSaveCredential(origin, username, password)
            },
        )
    }

    pendingDelete?.let { credential ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除该账号密码？") },
            text = {
                Text(
                    "已保存的 ${credential.origin} " +
                        "(${credential.username}) 密码将被移除。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        revealedIds.remove(credential.id)
                        onDeleteCredential(credential)
                    },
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

@Composable
private fun CredentialCard(
    credential: SavedCredential,
    revealedPassword: String?,
    revealFailed: Boolean,
    onToggleReveal: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = credential.origin,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = credential.username,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "删除账号密码",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = revealedPassword ?: PASSWORD_MASK,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (revealFailed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onToggleReveal) {
                    Icon(
                        imageVector = if (revealedPassword == null) {
                            Icons.Filled.Visibility
                        } else {
                            Icons.Filled.VisibilityOff
                        },
                        contentDescription = if (revealedPassword == null) {
                            "显示密码"
                        } else {
                            "隐藏密码"
                        },
                    )
                }
                IconButton(onClick = onCopy) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "复制密码",
                    )
                }
            }

            if (revealFailed) {
                Text(
                    text = "密码不可用 —— 密码库密钥可能已被重置。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun EmptyVaultState(hasFilters: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.outline,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = if (hasFilters) "没有匹配的账号密码" else "密码库还是空的",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!hasFilters) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "已保存的登录信息使用 Android keystore 加密。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun AddCredentialDialog(
    generatePassword: () -> String,
    onDismiss: () -> Unit,
    onConfirm: (origin: String, username: String, password: String) -> Unit,
) {
    var origin by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(true) }

    val canSave = origin.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加账号密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = origin,
                    onValueChange = { origin = it },
                    label = { Text("网站") },
                    placeholder = { Text("example.com") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Filled.VisibilityOff
                                } else {
                                    Icons.Filled.Visibility
                                },
                                contentDescription = if (passwordVisible) {
                                    "隐藏密码"
                                } else {
                                    "显示密码"
                                },
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = {
                        password = generatePassword()
                        passwordVisible = true
                    },
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("生成强密码")
                }
                Text(
                    text = "仅保存在本机，并使用 AES-256-GCM 加密。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = { onConfirm(origin.trim(), username.trim(), password) },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
