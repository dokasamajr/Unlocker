package com.unlocker.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unlocker.app.data.NetworkAutoBind
import com.unlocker.app.data.ProfileIcon
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.UnlockerProfile
import com.unlocker.app.ui.components.StatusPill
import com.unlocker.app.ui.components.UnlockerSegmentedRow
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.theme.LocalStatusColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSheet(
    profiles: List<UnlockerProfile>,
    activeProfileId: String?,
    config: UnlockerConfig,
    onDismiss: () -> Unit,
    onSelectProfile: (UnlockerProfile) -> Unit,
    onCreateProfile: (name: String, icon: ProfileIcon, autoBind: NetworkAutoBind) -> Unit,
    onEditMeta: (id: String, name: String, icon: ProfileIcon, autoBind: NetworkAutoBind) -> Unit,
    onOverwrite: (UnlockerProfile) -> Unit,
    onDuplicate: (UnlockerProfile) -> Unit,
    onDelete: (UnlockerProfile) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<UnlockerProfile?>(null) }
    var deletingProfile by remember { mutableStateOf<UnlockerProfile?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Мои профили (${profiles.size})",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Сохраняйте любые комбинации настроек YT и TG",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                FilledIconButton(
                    onClick = { showCreateDialog = true },
                ) {
                    Icon(
                        imageVector = UnlockerIcons.Add,
                        contentDescription = "Создать новый профиль",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            if (profiles.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Профилей пока нет. Сохраните текущую конфигурацию YouTube и Telegram в первый профиль.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = { showCreateDialog = true },
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(UnlockerIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Создать профиль")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(profiles, key = { it.id }) { profile ->
                        val isActive = profile.id == activeProfileId
                        val isDirty = isActive && !profile.matchesConfig(config)
                        var menuExpanded by remember { mutableStateOf(false) }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectProfile(profile) },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isActive) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                }
                            ),
                            shape = MaterialTheme.shapes.medium,
                            border = if (isActive) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                            } else null,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                ) {
                                    Icon(
                                        imageVector = UnlockerIcons.forProfileIcon(profile.icon),
                                        contentDescription = null,
                                        tint = if (isActive) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier
                                            .padding(8.dp)
                                            .size(20.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = profile.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (isActive) {
                                            Icon(
                                                imageVector = UnlockerIcons.Check,
                                                contentDescription = "Активный",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        if (isDirty) {
                                            StatusPill(
                                                text = "Изменён",
                                                containerColor = statusColors.warnContainer,
                                                contentColor = statusColors.onWarnContainer,
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        profile.autoBind.badge?.let { badge ->
                                            MiniBadge(text = badge)
                                        }
                                        if (profile.enableYouTube) {
                                            MiniBadge(text = "YT: ${profile.yt.strategy.shortName}")
                                        }
                                        if (profile.enableTelegram) {
                                            MiniBadge(text = "TG: ${profile.tg.channelMode.label}")
                                        }
                                    }
                                }

                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(
                                            imageVector = UnlockerIcons.MoreVert,
                                            contentDescription = "Действия профиля",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Перезаписать текущими") },
                                            onClick = {
                                                menuExpanded = false
                                                onOverwrite(profile)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Переименовать / Значок / Сеть") },
                                            onClick = {
                                                menuExpanded = false
                                                editingProfile = profile
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Дублировать") },
                                            onClick = {
                                                menuExpanded = false
                                                onDuplicate(profile)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Удалить", color = statusColors.error) },
                                            onClick = {
                                                menuExpanded = false
                                                deletingProfile = profile
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onExportJson,
                    enabled = profiles.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(UnlockerIcons.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Экспорт (.json)")
                }
                OutlinedButton(
                    onClick = onImportJson,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(UnlockerIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Импорт (.json)")
                }
            }
        }
    }

    if (showCreateDialog) {
        ProfileEditorDialog(
            title = "Новый профиль из текущих",
            initialName = "Профиль ${profiles.size + 1}",
            initialIcon = ProfileIcon.HOME,
            initialAutoBind = NetworkAutoBind.MANUAL,
            onDismiss = { showCreateDialog = false },
            onSave = { name, icon, bind ->
                showCreateDialog = false
                onCreateProfile(name, icon, bind)
            },
        )
    }

    editingProfile?.let { prof ->
        ProfileEditorDialog(
            title = "Настройка профиля",
            initialName = prof.name,
            initialIcon = prof.icon,
            initialAutoBind = prof.autoBind,
            onDismiss = { editingProfile = null },
            onSave = { name, icon, bind ->
                editingProfile = null
                onEditMeta(prof.id, name, icon, bind)
            },
        )
    }

    deletingProfile?.let { prof ->
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            title = { Text("Удалить профиль?") },
            text = {
                Text("Профиль «${prof.name}» будет удалён. При необходимости его можно сразу восстановить через кнопку отмены.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        deletingProfile = null
                        onDelete(prof)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = statusColors.error,
                        contentColor = statusColors.onError,
                    ),
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProfile = null }) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun MiniBadge(text: String) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun ProfileEditorDialog(
    title: String,
    initialName: String,
    initialIcon: ProfileIcon,
    initialAutoBind: NetworkAutoBind,
    onDismiss: () -> Unit,
    onSave: (String, ProfileIcon, NetworkAutoBind) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var icon by remember { mutableStateOf(initialIcon) }
    var autoBind by remember { mutableStateOf(initialAutoBind) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Значок", style = MaterialTheme.typography.labelMedium)
                ProfileIconRow(selected = icon, onSelect = { icon = it })
                Text("Автопривязка к сети", style = MaterialTheme.typography.labelMedium)
                UnlockerSegmentedRow(
                    options = NetworkAutoBind.entries.map { bind ->
                        bind to when (bind) {
                            NetworkAutoBind.MANUAL -> "Вручную"
                            NetworkAutoBind.WIFI -> "Wi-Fi"
                            NetworkAutoBind.MOBILE -> "Моб. сеть"
                        }
                    },
                    selected = autoBind,
                    onSelect = { autoBind = it },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name.ifBlank { initialName }, icon, autoBind) },
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        },
    )
}
