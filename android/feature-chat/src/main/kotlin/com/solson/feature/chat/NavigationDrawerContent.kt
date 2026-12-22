package com.solson.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solson.core.localization.R
import com.solson.core.model.Conversation
import com.solson.core.ui.LocalSolSonPalette
import com.solson.core.ui.SolSonIcons

@Composable
fun SolSonDrawerContent(
    conversations: List<Conversation>,
    activeConversationId: String?,
    onNewChatClick: () -> Unit,
    onMediaClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onModelsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onDeleteConversation: (String) -> Unit
) {
    val palette = LocalSolSonPalette.current
    var renamingConv by remember { mutableStateOf<Conversation?>(null) }
    var deletingConv by remember { mutableStateOf<Conversation?>(null) }

    ModalDrawerSheet(
        drawerContainerColor = palette.platePrimary,
        drawerContentColor = palette.inkPrimary,
        modifier = Modifier.fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = palette.inkPrimary,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            Text(
                text = stringResource(R.string.brand_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.nav_main_section),
                style = MaterialTheme.typography.labelMedium,
                color = palette.chromeHighlight,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )

            DrawerActionRow(
                icon = SolSonIcons.NewChat,
                label = stringResource(R.string.nav_new_chat),
                selected = activeConversationId == null,
                onClick = onNewChatClick
            )
            DrawerActionRow(
                icon = SolSonIcons.MediaLibrary,
                label = stringResource(R.string.nav_media_library),
                selected = false,
                onClick = onMediaClick
            )
            DrawerActionRow(
                icon = SolSonIcons.Memory,
                label = stringResource(R.string.nav_memory),
                selected = false,
                onClick = onMemoryClick
            )
            DrawerActionRow(
                icon = SolSonIcons.ModelChip,
                label = stringResource(R.string.nav_models),
                selected = false,
                onClick = onModelsClick
            )
            DrawerActionRow(
                icon = SolSonIcons.Settings,
                label = stringResource(R.string.nav_settings),
                selected = false,
                onClick = onSettingsClick
            )

            HorizontalDivider(
                color = palette.hairlineBorder,
                modifier = Modifier.padding(vertical = 10.dp)
            )

            Text(
                text = stringResource(R.string.nav_history_section),
                style = MaterialTheme.typography.labelMedium,
                color = palette.chromeHighlight,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )

            if (conversations.isEmpty()) {
                Text(
                    text = stringResource(R.string.nav_no_history),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(conversations, key = { it.id }) { conv ->
                        val isSelected = conv.id == activeConversationId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSelected) palette.plateElevated else palette.platePrimary
                                )
                                .clickable { onSelectConversation(conv.id) }
                                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = conv.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { renamingConv = conv }) {
                                Icon(
                                    imageVector = SolSonIcons.Edit,
                                    contentDescription = stringResource(R.string.chat_rename),
                                    tint = palette.inkSecondary
                                )
                            }
                            IconButton(onClick = { deletingConv = conv }) {
                                Icon(
                                    imageVector = SolSonIcons.Delete,
                                    contentDescription = stringResource(R.string.chat_delete),
                                    tint = palette.dangerInk
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renamingConv?.let { target ->
        var draft by remember(target) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renamingConv = null },
            title = { Text(stringResource(R.string.chat_rename_title)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameConversation(target.id, draft)
                        renamingConv = null
                    }
                ) {
                    Text(stringResource(R.string.chat_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingConv = null }) {
                    Text(stringResource(R.string.chat_cancel))
                }
            }
        )
    }

    deletingConv?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingConv = null },
            title = { Text(target.title) },
            text = { Text(stringResource(R.string.chat_confirm_delete)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteConversation(target.id)
                        deletingConv = null
                    }
                ) {
                    Text(stringResource(R.string.chat_delete), color = palette.dangerInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingConv = null }) {
                    Text(stringResource(R.string.chat_cancel))
                }
            }
        )
    }
}

@Composable
private fun DrawerActionRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.plateElevated else palette.platePrimary)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) palette.inkPrimary else palette.chromeHighlight
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.inkPrimary
        )
    }
}
