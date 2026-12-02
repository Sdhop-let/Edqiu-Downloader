package com.ed.edqiu.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ed.edqiu.data.database.media.DeletedMediaEntity
import com.ed.edqiu.data.database.media.MediaCollectionEntity
import com.ed.edqiu.data.database.media.TagEntity
import com.ed.edqiu.ui.components.EdqiuTextField
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.components.SmoothAlertDialog
import com.ed.edqiu.ui.components.ThumbnailWithFallback
import com.ed.edqiu.ui.util.pressableNoRipple
import com.ed.edqiu.viewmodel.MediaLibViewModel
import com.ed.edqiu.data.repository.SmartCollection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 阶段4 S3/S4/S5 管理组件：合集/智能合集面板、标签面板、回收站视图、批量操作栏。
 * 最小可用实现，风格对齐现有 Liquid Glass 组件（GlassSurface/SmoothAlertDialog）。
 */

private fun manageFormatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / 1024f / 1024f
    return if (mb >= 1024f) String.format(Locale.getDefault(), "%.1f GB", mb / 1024f)
    else String.format(Locale.getDefault(), "%.1f MB", mb)
}

private val TRASH_DATE_FORMAT = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

/** 智能合集 2 列网格行数据（8 类；重复媒体走查重 Sheet，不在本面板列出点开动作）。 */
@Composable
private fun SmartChipGrid(
    onPick: (SmartCollection) -> Unit
) {
    val entries = remember { SmartCollection.entries.toList() }
    // 2 列排布
    entries.chunked(2).forEach { rowEntries ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            rowEntries.forEach { smart ->
                GlassSurface(
                    tier = GlassTier.L1,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .pressableNoRipple { onPick(smart) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = smart.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "→",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            if (rowEntries.size == 1) Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * 合集/智能合集面板（S3 + S4 入口）。
 * @param pickMode 非空时处于「批量加入合集」模式：点击合集执行回调而非浏览。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionsManageSheet(
    vm: MediaLibViewModel,
    collections: List<MediaCollectionEntity>,
    memberCounts: Map<Long, Int>,
    covers: Map<Long, String>,
    onDismiss: () -> Unit,
    onOpenCollection: (MediaCollectionEntity) -> Unit,
    onOpenSmart: (SmartCollection) -> Unit,
    pickMode: ((MediaCollectionEntity) -> Unit)? = null
) {
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<MediaCollectionEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<MediaCollectionEntity?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = if (pickMode != null) "加入合集（选择目标）" else "合集与智能合集",
                fontSize = 17.sp,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))

            // ── 智能合集（S4，纯查询不落表）──
            Text(
                text = "智能合集",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            SmartChipGrid(onPick = { smart ->
                onDismiss()
                onOpenSmart(smart)
            })

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (pickMode != null) "我的合集" else "我的合集（${collections.size}）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (pickMode == null) {
                    TextButton(onClick = { showCreate = true }) {
                        Icon(Icons.Outlined.Add, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建", fontSize = 12.sp)
                    }
                }
            }
            if (collections.isEmpty()) {
                Text(
                    text = "还没有合集。新建后可在媒体卡片菜单「加入合集」收纳媒体。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            collections.forEach { collection ->
                GlassSurface(
                    tier = GlassTier.L1,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .pressableNoRipple {
                            if (pickMode != null) {
                                onDismiss()
                                pickMode(collection)
                            } else {
                                onDismiss()
                                onOpenCollection(collection)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 封面缩略图（用户设置优先，缺省最新成员；空合集字母块占位）
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            val cover = covers[collection.id].orEmpty()
                            if (cover.isNotBlank()) {
                                ThumbnailWithFallback(
                                    thumbnailUrl = cover,
                                    videoFilePath = "",
                                    modifier = Modifier.fillMaxWidth().height(38.dp),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                )
                            } else {
                                Text(
                                    text = collection.name.firstOrNull()?.toString() ?: "#",
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = collection.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${memberCounts[collection.id] ?: 0} 个媒体",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (pickMode == null) {
                            IconButton(
                                onClick = { renameTarget = collection },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Edit,
                                    contentDescription = "重命名",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            IconButton(
                                onClick = { deleteTarget = collection },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = "删除合集",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        NamePromptDialog(
            title = "新建合集",
            placeholder = "合集名称",
            onDismiss = { showCreate = false }
        ) { name ->
            showCreate = false
            vm.createCollection(name)
        }
    }
    renameTarget?.let { target ->
        NamePromptDialog(
            title = "重命名合集",
            placeholder = "合集名称",
            initialText = target.name,
            onDismiss = { renameTarget = null }
        ) { name ->
            renameTarget = null
            vm.renameCollection(target.id, name)
        }
    }
    deleteTarget?.let { target ->
        SmoothAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除合集") },
            text = {
                Text("删除合集「${target.name}」？合集内 ${memberCounts[target.id] ?: 0} 个媒体不受影响，仅解除归属。")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    vm.deleteCollection(target.id)
                }) { Text("删除合集", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

/** 单行文本输入弹窗（新建/重命名合集与标签共用）。 */
@Composable
private fun NamePromptDialog(
    title: String,
    placeholder: String,
    initialText: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialText) }
    SmoothAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                EdqiuTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = placeholder,
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text.trim()) }
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 标签面板（S3）。
 * @param manageMediaId 非空 = 对该媒体打标/摘标（勾选交互）；null = 筛选浏览模式。
 * @param pickMode 非空 = 批量打标选择模式（S5）：点击标签执行回调。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsManageSheet(
    vm: MediaLibViewModel,
    tags: List<TagEntity>,
    tagCounts: Map<Long, Int>,
    manageMediaId: String?,
    onDismiss: () -> Unit,
    onFilterTag: (TagEntity) -> Unit,
    pickMode: ((TagEntity) -> Unit)? = null
) {
    var showCreate by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<TagEntity?>(null) }
    var checkedTagIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    LaunchedEffect(manageMediaId) {
        manageMediaId?.let { id -> checkedTagIds = vm.repositoryTagIds(id) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Label,
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (manageMediaId != null) "标签管理（打标/摘标）" else "标签筛选",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { showCreate = true }) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建", fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (tags.isEmpty()) {
                Text(
                    text = "还没有标签。新建后在媒体卡片菜单「标签」打标。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            tags.forEach { tag ->
                val checked = manageMediaId != null && pickMode == null && tag.id in checkedTagIds
                GlassSurface(
                    tier = GlassTier.L1,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .pressableNoRipple {
                            when {
                                pickMode != null -> {
                                    onDismiss()
                                    pickMode(tag)
                                }
                                manageMediaId != null -> {
                                    val next = if (checked) checkedTagIds - tag.id else checkedTagIds + tag.id
                                    checkedTagIds = next
                                    vm.setTagForMedia(tag.id, manageMediaId, !checked)
                                }
                                else -> {
                                    onDismiss()
                                    onFilterTag(tag)
                                }
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = tag.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (manageMediaId == null && pickMode == null) {
                            Text(
                                text = "${tagCounts[tag.id] ?: 0}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            IconButton(
                                onClick = { deleteTarget = tag },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = "删除标签",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else if (checked) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = "已打标",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        NamePromptDialog(
            title = "新建标签",
            placeholder = "标签名称",
            onDismiss = { showCreate = false }
        ) { name ->
            showCreate = false
            vm.createTag(name)
        }
    }
    deleteTarget?.let { target ->
        SmoothAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除标签") },
            text = { Text("删除标签「${target.name}」？所有媒体的该标签将被移除（媒体不受影响）。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    vm.deleteTag(target.id)
                }) { Text("删除标签", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

/** 智能合集「指定作者」选择弹窗（S4；候选来自最近下载的 uploader）。 */
@Composable
fun AuthorPickerDialog(
    authors: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    SmoothAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择作者") },
        text = {
            if (authors.isEmpty()) {
                Text("暂无作者数据")
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(authors) { author ->
                        GlassSurface(
                            tier = GlassTier.L1,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressableNoRipple {
                                    onDismiss()
                                    onPick(author)
                                }
                        ) {
                            Text(
                                text = author,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 智能合集「时间范围」预设弹窗（S4；闭区间，from 起算）。 */
@Composable
fun TimeRangePickerDialog(
    onDismiss: () -> Unit,
    onPick: (fromMs: Long, label: String) -> Unit
) {
    val now = System.currentTimeMillis()
    val day = 24L * 60 * 60 * 1000
    SmoothAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("时间范围") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "最近 7 天" to now - 7 * day,
                    "最近 30 天" to now - 30 * day,
                    "最近 90 天" to now - 90 * day
                ).forEach { (label, from) ->
                    GlassSurface(
                        tier = GlassTier.L1,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressableNoRipple {
                                onDismiss()
                                onPick(from, label)
                            }
                    ) {
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 回收站视图（S5）：查看 / 恢复 / 彻底删除。全屏覆盖层，入口在媒体库操作行。
 * 彻底删除必须二次确认（真删不可恢复）；恢复零确认（安全操作）。
 */
@Composable
fun TrashOverlay(
    entries: List<DeletedMediaEntity>,
    onBack: () -> Unit,
    onRestore: (DeletedMediaEntity) -> Unit,
    onPurge: (DeletedMediaEntity) -> Unit
) {
    var purgeTarget by remember { mutableStateOf<DeletedMediaEntity?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        // 头部
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "关闭回收站",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "回收站",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${entries.size} 个文件 · 30 天后自动清除",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (entries.isEmpty()) {
            Text(
                text = "回收站为空。删除媒体会先移入这里，30 天内可随时恢复。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 24.dp)
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 14.dp, end = 14.dp, bottom = 120.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(entries, key = { it.id }) { entry ->
                GlassSurface(
                    tier = GlassTier.L1,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.fileName,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${manageFormatFileSize(entry.fileSize)} · 删除于 ${TRASH_DATE_FORMAT.format(Date(entry.deletedAt))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { onRestore(entry) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Outlined.RestoreFromTrash,
                                contentDescription = "恢复",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { purgeTarget = entry },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = "彻底删除",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // 彻底删除二次确认（真删不可恢复）
    purgeTarget?.let { entry ->
        SmoothAlertDialog(
            onDismissRequest = { purgeTarget = null },
            title = { Text("彻底删除") },
            text = {
                Text("彻底删除「${entry.fileName}」（${manageFormatFileSize(entry.fileSize)}）？文件将从磁盘真删，不可恢复。")
            },
            confirmButton = {
                TextButton(onClick = {
                    purgeTarget = null
                    onPurge(entry)
                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { purgeTarget = null }) { Text("取消") }
            }
        )
    }
}

/**
 * 批量操作底栏（S5 多选模式）：全选 / 收藏 / 合集 / 删除 / 退出。
 * 删除按钮触发上层二次确认弹窗（显数量与总大小）。
 */
@Composable
fun SelectionBottomBar(
    selectedCount: Int,
    totalCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onFavorite: () -> Unit,
    onOpenCollections: () -> Unit,
    onOpenTags: () -> Unit,
    onDelete: () -> Unit,
    onExit: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "已选 $selectedCount",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp)
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onToggleSelectAll) {
                Text(if (allSelected && selectedCount == totalCount) "取消全选" else "全选", fontSize = 12.sp)
            }
            TextButton(onClick = onFavorite) { Text("收藏", fontSize = 12.sp) }
            TextButton(onClick = onOpenCollections) { Text("合集", fontSize = 12.sp) }
            TextButton(onClick = onOpenTags) { Text("标签", fontSize = 12.sp) }
            TextButton(onClick = onDelete) {
                Text("删除", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = onExit) { Text("退出", fontSize = 12.sp) }
        }
    }
}
