package com.ed.edqiu.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 我的页自定义头像落盘（2026-11-07）。套 CoverStore 目录与原子写模式：
 * 应用私有 avatars/ 目录（getExternalFilesDir 优先）+ .part 临时文件 + rename；
 * 相册 picker URI → 采样解码 ≤512px → JPEG 90 → 落盘成功才清理旧头像。
 */
object AvatarStore {
    private const val TAG = "AvatarStore"
    private const val DIR_NAME = "avatars"
    private const val MAX_DIMEN = 512
    private val writeMutex = Mutex()

    fun avatarsDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, DIR_NAME)

    /**
     * 从相册 picker URI 保存头像，返回新头像绝对路径；失败返回 null。
     * 2026-12-09 身份编辑修复：不再在内部删除旧头像文件——旧实现「先删旧文件、
     * DataStore 路径由调用方稍后写」存在断链陷阱（写入失败时路径仍指向已删文件，
     * 头像永久丢失）。新顺序 = 落盘新文件 → 调用方写 DataStore 确认成功 →
     * 调用方再删旧文件；失败则调用方回滚删除新文件，全程旧状态不被触碰。
     */
    suspend fun saveFromUri(context: Context, uri: Uri): String? =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                runCatching {
                    val resolver = context.contentResolver
                    val dir = avatarsDir(context).apply { mkdirs() }

                    // 先只读尺寸算 inSampleSize（大图直接整张解码会推高内存）。
                    // 2026-12-09 闪修「头像保存失败」根因：inJustDecodeBounds=true 时
                    // decodeStream 恒返回 null（只写 bounds 不产 Bitmap），旧代码把 Elvis
                    // 挂在 use 表达式上 = 流打开成功与否表达式都为 null → 恒 return null，
                    // 头像保存 100% 失败（11-07 修复只改了注释没改对代码）。
                    // 正确语义 = 只有「流打不开」才算失败，图片有效性只看 bounds 尺寸；
                    // 异常打日志（此函数 runCatching 全吞，无日志则排障零线索）
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    val boundsStream = runCatching { resolver.openInputStream(uri) }
                        .onFailure { Log.e(TAG, "openInputStream(bounds) failed: $uri", it) }
                        .getOrNull() ?: return@runCatching null
                    boundsStream.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                    var sample = 1
                    var w = bounds.outWidth
                    var h = bounds.outHeight
                    while (w / 2 >= MAX_DIMEN && h / 2 >= MAX_DIMEN) {
                        sample *= 2
                        w /= 2
                        h /= 2
                    }
                    val bitmap = runCatching { resolver.openInputStream(uri) }
                        .onFailure { Log.e(TAG, "openInputStream(decode) failed: $uri", it) }
                        .getOrNull()?.use {
                            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                        } ?: return@runCatching null

                    val target = File(dir, "avatar_${System.currentTimeMillis()}.jpg")
                    val tmp = File(dir, "${target.name}.part")
                    FileOutputStream(tmp).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.delete()
                        return@runCatching null
                    }
                    target.absolutePath
                }.getOrNull()
            }
        }

    /** 恢复默认头像：删除自定义文件（DataStore 路径清空由调用方负责）。 */
    suspend fun deleteAvatar(path: String?) = withContext(Dispatchers.IO) {
        deleteAvatarFile(path)
    }

    private fun deleteAvatarFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val file = File(path)
            // 只删本目录内的文件，防误删外部路径
            if (file.exists() && file.parentFile?.name == DIR_NAME) file.delete()
        }
    }
}
