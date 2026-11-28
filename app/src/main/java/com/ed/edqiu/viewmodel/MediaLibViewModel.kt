package com.ed.edqiu.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.database.media.DeletedMediaEntity
import com.ed.edqiu.data.database.media.MediaCollectionEntity
import com.ed.edqiu.data.database.media.RefCount
import com.ed.edqiu.data.database.media.TagEntity
import com.ed.edqiu.data.repository.MediaLibQuery
import com.ed.edqiu.data.repository.MediaLibRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 媒体资源管理中心 ViewModel（阶段4 S3/S4/S5）。
 * 手动 DI：直接构造 MediaLibRepository（与 HistoryRepository 同模式），无需容器注册。
 * 查询模型（SmartCollection/MediaSort/MediaLibQuery）定义在 data.repository 层。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MediaLibViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MediaLibRepository(application)

    private val queryFlow = MutableStateFlow(MediaLibQuery())
    val query: StateFlow<MediaLibQuery> = queryFlow.asStateFlow()

    fun updateQuery(transform: (MediaLibQuery) -> MediaLibQuery) {
        queryFlow.value = transform(queryFlow.value)
    }

    /** 清除全部浏览视图（合集/标签/智能合集），保留类型与搜索筛选。 */
    fun clearBrowsing() = updateQuery {
        it.copy(
            smart = null, collectionId = null, tagId = null, author = "",
            fromTime = 0, toTime = 0, minBytes = 0, minDurationMs = 0, minPixels = 0,
            unorganizedOnly = false
        )
    }

    /** 当前列表（SQL 过滤+排序+搜索）。 */
    val mediaList: StateFlow<List<DownloadHistoryEntity>> = queryFlow
        .flatMapLatest { repository.observeMedia(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ── S3 合集 ──

    val collections: StateFlow<List<MediaCollectionEntity>> = repository.observeCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memberCounts: StateFlow<Map<Long, Int>> = repository.observeMemberCounts()
        .map { list -> list.associate { it.collectionId to it.count } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** 合集封面缩略图（用户显式设置优先，缺省取最新成员；coverBump 驱动重算）。 */
    private val coverBump = MutableStateFlow(0L)

    val collectionCovers: StateFlow<Map<Long, String>> =
        combine(collections, coverBump) { list, _ -> list }
            .map { list -> list.associate { it.id to (repository.coverThumbnail(it.id) ?: "") } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // ── S3 标签 ──

    val tags: StateFlow<List<TagEntity>> = repository.observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tagCounts: StateFlow<Map<Long, Int>> = repository.observeTagCounts()
        .map { list -> list.associate { it.collectionId to it.count } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // ── S5 回收站 ──

    val trash: StateFlow<List<DeletedMediaEntity>> = repository.observeTrash()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ── S6 查重（两层标注：完全相同 / 视觉相似；绝不自动删除）──

    /** 分层查重结果（Lazily 常驻：跨 Tab 存活，仅随历史变化在 Default 线程重算一次）。 */
    val duplicateGroups: StateFlow<List<com.ed.edqiu.data.repository.DuplicateGroup>> =
        repository.observeDuplicateGroups()
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // ── S7 文件缺失 ──

    /** 缺失条目清单（「文件缺失」面板数据源）。 */
    val missingMedia: StateFlow<List<DownloadHistoryEntity>> = repository.observeMissingMedia()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 重新定位（SAF 选定后）：内容拷回下载目录 + 更新路径 + 清缺失标记。 */
    fun relocateMissing(entity: DownloadHistoryEntity, uri: android.net.Uri) {
        viewModelScope.launch {
            val ok = runCatching { repository.relocateMissingMedia(entity, uri) }.getOrDefault(false)
            emit(if (ok) "已重新定位「${entity.filePath.substringAfterLast('/')}」" else "重定位失败：文件拷贝未成功")
        }
    }

    // ── 操作反馈（UI 收集后转 syncMessage）──

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private fun emit(message: String) {
        _events.tryEmit(message)
    }

    /** 智能合集「指定作者」候选（uploader，按最近下载排序）。 */
    suspend fun loadAuthors(): List<String> =
        runCatching { repository.recentAuthors(20) }.getOrDefault(emptyList())

    // ── S3 合集操作 ──

    fun createCollection(name: String, onResult: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.createCollection(name.trim())
            if (id > 0) emit("合集「${name.trim()}」已创建") else emit("合集名已存在")
            onResult(id)
        }
    }

    fun renameCollection(id: Long, name: String) {
        viewModelScope.launch {
            runCatching { repository.renameCollection(id, name.trim()) }
                .onSuccess { emit("合集已重命名") }
                .onFailure { emit("重命名失败") }
        }
    }

    fun deleteCollection(id: Long) {
        viewModelScope.launch {
            runCatching { repository.deleteCollection(id) }
                .onSuccess {
                    emit("合集已删除（成员媒体不受影响）")
                    if (queryFlow.value.collectionId == id) clearBrowsing()
                }
        }
    }

    fun addMediaToCollection(collectionId: Long, mediaId: String) {
        viewModelScope.launch { repository.addMediaToCollection(collectionId, mediaId) }
    }

    fun removeMediaFromCollection(collectionId: Long, mediaId: String) {
        viewModelScope.launch {
            repository.removeMediaFromCollection(collectionId, mediaId)
            emit("已移出合集")
        }
    }

    fun setCollectionCover(collectionId: Long, mediaId: String) {
        repository.setCoverMediaId(collectionId, mediaId)
        coverBump.value = System.currentTimeMillis()
        emit("已设为合集封面")
    }

    // ── S3 标签操作 ──

    fun createTag(name: String, onResult: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.createTag(name.trim())
            if (id > 0) onResult(id) else emit("标签已存在")
        }
    }

    fun deleteTag(id: Long) {
        viewModelScope.launch {
            runCatching { repository.deleteTag(id) }
                .onSuccess { emit("标签已删除") }
            if (queryFlow.value.tagId == id) clearBrowsing()
        }
    }

    fun setTagForMedia(tagId: Long, mediaId: String, tagged: Boolean) {
        viewModelScope.launch {
            if (tagged) repository.tagMedia(tagId, mediaId) else repository.untagMedia(tagId, mediaId)
        }
    }

    /** 单媒体当前标签 id 集（打标面板勾选态回显）。 */
    suspend fun repositoryTagIds(mediaId: String): Set<Long> =
        runCatching { repository.tagsForMedia(mediaId).toSet() }.getOrDefault(emptySet())

    // ── S4/S5 批量操作 ──

    fun batchSetFavorite(ids: List<String>, favorite: Boolean) {
        viewModelScope.launch {
            repository.setFavorites(ids, favorite)
            emit(if (favorite) "已收藏 ${ids.size} 个媒体" else "已取消收藏 ${ids.size} 个媒体")
        }
    }

    fun batchAddToCollection(collectionId: Long, mediaIds: List<String>) {
        viewModelScope.launch {
            repository.addToCollection(collectionId, mediaIds)
            emit("已加入合集（${mediaIds.size} 个）")
        }
    }

    fun batchTagMedia(tagId: Long, mediaIds: List<String>) {
        viewModelScope.launch {
            repository.tagMedia(tagId, mediaIds)
            emit("已打标（${mediaIds.size} 个）")
        }
    }

    /**
     * 批量删除 → 回收站（S5 唯一删除入口；UI 必须先过二次确认弹窗显数量）。
     * 不提供任何自动删除路径。
     */
    fun moveToTrash(entities: List<DownloadHistoryEntity>) {
        viewModelScope.launch {
            val moved = runCatching { repository.moveToTrash(entities) }.getOrDefault(0)
            emit(
                if (moved == entities.size) "已移入回收站 $moved 个文件（30 天内可恢复）"
                else "已移入回收站 $moved/${entities.size} 个文件"
            )
        }
    }

    // ── S5 回收站操作 ──

    fun restoreFromTrash(entry: DeletedMediaEntity) {
        viewModelScope.launch {
            val ok = runCatching { repository.restoreFromTrash(entry) }.getOrDefault(false)
            emit(if (ok) "已恢复「${entry.fileName}」" else "恢复失败：文件移回原目录冲突")
        }
    }

    fun purgeForever(entry: DeletedMediaEntity) {
        viewModelScope.launch {
            runCatching { repository.purgeForever(entry) }
            emit("已彻底删除「${entry.fileName}」")
        }
    }
}
