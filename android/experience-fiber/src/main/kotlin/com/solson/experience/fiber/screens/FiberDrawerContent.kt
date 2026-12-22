package com.solson.experience.fiber.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solson.core.localization.R
import com.solson.core.model.Conversation
import com.solson.experience.fiber.icons.FiberOpticIcons
import com.solson.experience.fiber.primitives.FiberAnchorButton
import com.solson.experience.fiber.primitives.FiberDialog
import com.solson.experience.fiber.primitives.FiberRecessedTextField
import com.solson.experience.fiber.primitives.fiberPlate
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberTypography
import java.util.Calendar

@Composable
fun FiberDrawerContent(
    conversations: List<Conversation>,
    activeConversationId: String?,
    activeModelShortCode: String,
    isBusy: Boolean,
    onNewChat: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onNavigateModels: () -> Unit,
    onNavigateMemory: () -> Unit,
    onNavigateMedia: () -> Unit,
    onNavigateSettings: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    var query by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Conversation?>(null) }
    var deleteTarget by remember { mutableStateOf<Conversation?>(null) }
    var busyHintVisible by remember { mutableStateOf(false) }

    val filtered = remember(conversations, query) {
        if (query.isBlank()) conversations
        else conversations.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }

    val (todayStartMs, weekStartMs) = remember {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val today = cal.timeInMillis
        val week = today - 6L * 24L * 60L * 60L * 1000L
        today to week
    }

    val todayItems = remember(filtered, todayStartMs) { filtered.filter { it.updatedAtMillis >= todayStartMs } }
    val weekItems = remember(filtered, todayStartMs, weekStartMs) {
        filtered.filter { it.updatedAtMillis < todayStartMs && it.updatedAtMillis >= weekStartMs }
    }
    val olderItems = remember(filtered, weekStartMs) { filtered.filter { it.updatedAtMillis < weekStartMs } }

    Column(
        modifier = Modifier
            .width(308.dp)
            .fillMaxHeight()
            .background(palette.m1Inset)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = typography.titlePage,
                    color = palette.inkPrimary
                )
                Text(
                    text = stringResource(R.string.brand_subtitle),
                    style = typography.captionMicro,
                    color = palette.inkTertiary
                )
            }
            Text(
                text = activeModelShortCode,
                style = typography.monoTelemetry,
                color = palette.dispersionCyan,
                modifier = Modifier
                    .fiberPlate(cornerRadius = 8.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        FiberAnchorButton(
            text = stringResource(R.string.nav_new_chat),
            onClick = {
                if (isBusy) {
                    busyHintVisible = true
                } else {
                    onNewChat()
                }
            },
            leadingIcon = FiberOpticIcons.NewChat,
            modifier = Modifier.fillMaxWidth()
        )

        if (busyHintVisible && isBusy) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberPlate(cornerRadius = 10.dp, accentRim = palette.statusWarn)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = FiberOpticIcons.WarningShard,
                    contentDescription = null,
                    tint = palette.statusWarn,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.fiber_busy_switch_hint),
                    style = typography.captionMicro,
                    color = palette.statusWarn
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = stringResource(R.string.nav_main_section),
            style = typography.captionMicro,
            color = palette.inkTertiary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))

        DrawerRouteRow(
            icon = FiberOpticIcons.Models,
            label = stringResource(R.string.nav_models),
            onClick = onNavigateModels
        )
        DrawerRouteRow(
            icon = FiberOpticIcons.Memory,
            label = stringResource(R.string.nav_memory),
            onClick = onNavigateMemory
        )
        DrawerRouteRow(
            icon = FiberOpticIcons.MediaLibrary,
            label = stringResource(R.string.nav_media_library),
            onClick = onNavigateMedia
        )
        DrawerRouteRow(
            icon = FiberOpticIcons.Settings,
            label = stringResource(R.string.nav_settings),
            onClick = onNavigateSettings
        )

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = palette.dividerHairline)
        Spacer(modifier = Modifier.height(12.dp))

        FiberRecessedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.fiber_search_history),
            singleLine = true
        )

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (filtered.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.nav_no_history),
                        style = typography.bodyCompact,
                        color = palette.inkTertiary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp)
                    )
                }
            }

            if (todayItems.isNotEmpty()) {
                item(key = "hdr_today") {
                    GroupHeader(stringResource(R.string.fiber_group_today))
                }
                items(todayItems, key = { it.id }) { convo ->
                    ConversationRow(
                        conversation = convo,
                        selected = convo.id == activeConversationId,
                        onSelect = {
                            if (isBusy && convo.id != activeConversationId) {
                                busyHintVisible = true
                            } else {
                                onSelectConversation(convo.id)
                            }
                        },
                        onRename = { renameTarget = convo },
                        onDelete = { deleteTarget = convo }
                    )
                }
            }

            if (weekItems.isNotEmpty()) {
                item(key = "hdr_week") {
                    GroupHeader(stringResource(R.string.fiber_group_week))
                }
                items(weekItems, key = { it.id }) { convo ->
                    ConversationRow(
                        conversation = convo,
                        selected = convo.id == activeConversationId,
                        onSelect = {
                            if (isBusy && convo.id != activeConversationId) {
                                busyHintVisible = true
                            } else {
                                onSelectConversation(convo.id)
                            }
                        },
                        onRename = { renameTarget = convo },
                        onDelete = { deleteTarget = convo }
                    )
                }
            }

            if (olderItems.isNotEmpty()) {
                item(key = "hdr_older") {
                    GroupHeader(stringResource(R.string.fiber_group_older))
                }
                items(olderItems, key = { it.id }) { convo ->
                    ConversationRow(
                        conversation = convo,
                        selected = convo.id == activeConversationId,
                        onSelect = {
                            if (isBusy && convo.id != activeConversationId) {
                                busyHintVisible = true
                            } else {
                                onSelectConversation(convo.id)
                            }
                        },
                        onRename = { renameTarget = convo },
                        onDelete = { deleteTarget = convo }
                    )
                }
            }
        }
    }

    renameTarget?.let { target ->
        var draftTitle by remember(target.id) { mutableStateOf(target.title) }
        FiberDialog(
            title = stringResource(R.string.chat_rename_title),
            onDismiss = { renameTarget = null },
            body = {
                FiberRecessedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    placeholder = target.title,
                    singleLine = true
                )
            },
            confirmText = stringResource(R.string.chat_save),
            onConfirm = {
                val cleaned = draftTitle.trim()
                if (cleaned.isNotEmpty()) {
                    onRenameConversation(target.id, cleaned)
                }
                renameTarget = null
            },
            dismissText = stringResource(R.string.chat_cancel)
        )
    }

    deleteTarget?.let { target ->
        FiberDialog(
            title = stringResource(R.string.chat_delete),
            onDismiss = { deleteTarget = null },
            body = {
                Text(
                    text = stringResource(R.string.chat_confirm_delete),
                    style = typography.bodyCompact,
                    color = palette.inkSecondary
                )
            },
            confirmText = stringResource(R.string.chat_delete),
            onConfirm = {
                onDeleteConversation(target.id)
                deleteTarget = null
            },
            dismissText = stringResource(R.string.chat_cancel),
            destructive = true
        )
    }
}

@Composable
private fun GroupHeader(label: String) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    Text(
        text = label,
        style = typography.captionMicro,
        color = palette.inkTertiary,
        modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 4.dp)
    )
}

@Composable
private fun DrawerRouteRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.inkSecondary,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = typography.bodyCompact,
            color = palette.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ConversationRow(
    conversation: Conversation,
    selected: Boolean,
    onSelect: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val renameDesc = stringResource(R.string.chat_rename)
    val deleteDesc = stringResource(R.string.chat_delete)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (selected) {
                    Modifier.fiberPlate(cornerRadius = 10.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.5f))
                } else {
                    Modifier
                }
            )
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = conversation.title,
            style = typography.bodyCompact,
            color = if (selected) palette.inkPrimary else palette.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(9.dp))
                .clickable(role = Role.Button, onClick = onRename)
                .semantics { contentDescription = renameDesc },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = FiberOpticIcons.Edit,
                contentDescription = null,
                tint = palette.inkTertiary,
                modifier = Modifier.size(16.dp)
            )
        }
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(9.dp))
                .clickable(role = Role.Button, onClick = onDelete)
                .semantics { contentDescription = deleteDesc },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = FiberOpticIcons.Delete,
                contentDescription = null,
                tint = palette.statusDanger.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
