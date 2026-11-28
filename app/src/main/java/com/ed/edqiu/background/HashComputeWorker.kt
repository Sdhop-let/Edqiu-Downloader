package com.ed.edqiu.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ed.edqiu.data.database.AppDatabase
import com.ed.edqiu.log.EdqiuLog
import com.ed.edqiu.service.PhashService
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 内容指纹后台补算 Worker（阶段4 S6，设计文档 §5 查重分层）。
 *
 * 低优先级周期任务（12h，KEEP 幂等）：约束 电量不低 + 存储不低（电池/存储吃紧时自动
 * 让路），每轮各补算 ≤[BATCH_LIMIT] 条：
 * - 第一层底料：SHA-256（流式 MessageDigest，64KB 缓冲，大文件绝不整载进内存），
 *   写 download_history.sha256 —— 完全相同判定（哈希相等）；
 * - 第二层底料：pHash（复用 [PhashService.computePhash]，采样解码 + 32×32 DCT，
 *   峰值内存有界），写 download_history.phash —— 视觉相似判定（汉明距离 ≤4）。
 *
 * 只补哈希，绝不删除/移动任何文件；文件在磁盘已消失的条目交 S7 扫描标记
 * （fileMissing），本 Worker 不越权。与媒体库 ON_RESUME 的 PhashService 节流补算
 * 通道互不冲突（同一列，先算先得，幂等）。
 */
class HashComputeWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val dao = AppDatabase.getInstance(applicationContext).downloadHistoryDao()
        // 第一层：SHA-256 内容哈希（流式）
        runCatching {
            dao.getMissingSha256(BATCH_LIMIT).forEach { entity ->
                val file = File(entity.filePath)
                if (!file.exists() || !file.isFile) return@forEach
                val hex = runCatching { computeSha256(file) }.getOrNull() ?: return@forEach
                dao.setSha256(entity.id, hex)
            }
        }.onFailure { EdqiuLog.w(TAG, "sha256 batch failed", it) }
        // 第二层：pHash 感知哈希（复用 PhashService 采样解码，内存有界）
        runCatching {
            dao.getMissingPhash(BATCH_LIMIT).forEach { entity ->
                val file = File(entity.filePath)
                if (!file.exists() || !file.isFile) return@forEach
                val hash = runCatching { PhashService.computePhash(file) }.getOrNull() ?: return@forEach
                if (hash != 0L) dao.setPhash(entity.filePath, hash)
            }
        }.onFailure { EdqiuLog.w(TAG, "phash batch failed", it) }
        // 补算属可重试低优先级任务：有剩余候选则下个周期继续，本轮恒 success（不卡 WorkManager 重试节奏）
        return Result.success()
    }

    companion object {
        private const val TAG = "HashComputeWorker"
        private const val WORK_NAME = "media_hash_compute"
        /** 每轮每层最多处理条数（任务书：≤20，避免单轮长时间占用 IO/CPU）。 */
        const val BATCH_LIMIT = 20

        /** 周期调度（12h，KEEP 幂等；约束：电量不低 + 存储不低）。 */
        fun ensureScheduled(context: Context) {
            val request = PeriodicWorkRequestBuilder<HashComputeWorker>(12, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

/**
 * 流式 SHA-256（S6 查重第一层底料）：64KB 缓冲逐块 digest，大文件（数百 MB 视频）
 * 峰值内存只有缓冲区，绝不整载。与整读 [MessageDigest.digest] 结果逐字节一致
 * （单测 HashComputeWorkerTest 覆盖一致性）。
 */
internal fun computeSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        pump(input, digest)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** 64KB 缓冲逐块喂给 MessageDigest（独立函数便于纯 JVM 单测流式路径）。 */
private fun pump(input: InputStream, digest: MessageDigest) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
    }
}
