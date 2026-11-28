package com.ed.edqiu.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ed.edqiu.data.repository.MediaLibRepository
import java.util.concurrent.TimeUnit

/**
 * 媒体回收站 30 天过期清理 Worker（阶段4 S5，设计文档 §6.2）。
 *
 * 真删仅发生在回收站保留期过期：逐条删除 .trash/ 内媒体+sidecar+快照后清 deleted_media 行，
 * 并按 mtime 兜底清扫孤儿文件。绝不触碰任何未入站文件；与「链接回收站」清理
 * （EdqiuApplication 启动一次性任务）互不相干。
 */
class TrashCleanupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val threshold = System.currentTimeMillis() - TRASH_RETENTION_MS
        runCatching {
            val purged = MediaLibRepository(applicationContext).purgeExpired(threshold)
            if (purged > 0) {
                com.ed.edqiu.log.EdqiuLog.i(TAG, "回收站 30 天清理：真删 $purged 条过期条目")
            }
        }
        // 清理属低优先级幂等任务，失败静默（下个周期重试）
        return Result.success()
    }

    companion object {
        private const val TAG = "TrashCleanupWorker"
        private const val WORK_NAME = "media_trash_cleanup"

        /** 30 天保留期（设计文档 §6.2）。 */
        const val TRASH_RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000

        /** 每日周期任务；KEEP 幂等（重复调用不重建）。 */
        fun ensureScheduled(context: Context) {
            val request = PeriodicWorkRequestBuilder<TrashCleanupWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
