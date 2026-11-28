package com.ed.edqiu.data.repository

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.model.MediaFileTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 相册保存仓库（波2 2026-11-29 UI 穿透下沉）：图片会话「保存到相册」的
 * MediaStore 插入 / 媒体扫描从 PlayerScreen（UI 层）抽到数据层——
 * 消除阶段 0 审计风险 1（UI 直接调 MediaScannerConnection + MediaStore）。
 * UI 层只传实体与拿结果，无任何系统 API 直调。
 */
class GallerySaver(context: Context) {

    private val appContext = context.applicationContext

    /**
     * 保存图片到系统相册（源为本地文件，MIME 按扩展名映射，gif → image/gif）：
     * API 29+ 走 RELATIVE_PATH "Pictures/Edqiu" + IS_PENDING 两段式写入；
     * 低版本走传统落盘 Pictures/Edqiu + MediaStore 登记 + 媒体扫描
     * （WRITE_EXTERNAL_STORAGE 已在清单声明 maxSdkVersion=29）。
     * @return 成功 true；文件不存在或 IO 失败 false（反馈文案由 UI 决定）。
     */
    suspend fun saveImageToGallery(entity: DownloadHistoryEntity): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = File(entity.filePath)
                if (!file.exists()) return@runCatching false
                val resolver = appContext.contentResolver
                val mime = MediaFileTypes.mimeTypeForExtension(file.extension)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    // 分区存储：IS_PENDING 占位 → 写入流 → 置 0 转正（相册可见）
                    val target = resolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                            put(MediaStore.Images.Media.MIME_TYPE, mime)
                            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Edqiu")
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                    ) ?: error("相册插入失败")
                    resolver.openOutputStream(target)?.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    } ?: error("相册输出流打开失败")
                    resolver.update(
                        target,
                        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                        null,
                        null
                    )
                } else {
                    // 旧版本：落盘 Pictures/Edqiu（重名加时间戳）→ MediaStore 登记 → 扫描
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "Edqiu"
                    )
                    if (!dir.exists()) dir.mkdirs()
                    var target = File(dir, file.name)
                    if (target.exists()) {
                        target = File(
                            dir,
                            "${file.nameWithoutExtension}_${System.currentTimeMillis()}.${file.extension}"
                        )
                    }
                    file.copyTo(target, overwrite = true)
                    resolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, target.name)
                            put(MediaStore.Images.Media.MIME_TYPE, mime)
                            put(MediaStore.Images.Media.DATA, target.absolutePath)
                        }
                    ) ?: error("相册插入失败")
                    MediaScannerConnection.scanFile(appContext, arrayOf(target.absolutePath), arrayOf(mime), null)
                }
                true
            }.getOrDefault(false)
        }
}
