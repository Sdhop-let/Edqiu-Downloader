package com.ed.edqiu

import android.app.Application
import android.util.Log
import com.ed.edqiu.service.DirectoryScanner
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

open class TwitterDownloaderApp : Application() {
    private val initializedMutable = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = initializedMutable.asStateFlow()

    private val initErrorMutable = MutableStateFlow<String?>(null)
    val initError: StateFlow<String?> = initErrorMutable.asStateFlow()

    /** 16KB 内存页设备（Android 15+ 部分机型）检测。2026-12-09 ffmpeg 已整体移除，
     *  该标志现仅用于诊断信息展示与 HLS 高画质升级的保守跳过。 */
    val is16kPageDevice: Boolean by lazy {
        runCatching {
            android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) == 16384L
        }.getOrDefault(false)
    }

    override fun onCreate() {
        super.onCreate()
        initializeEngine(scanAfterInit = true)
    }

        private fun initializeEngine(scanAfterInit: Boolean) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // 2026-12-09 FFmpeg.init 移除（用户定案「软件内不需要 ffmpeg」）：
                // ① ffmpeg 载荷解压链（commons-compress 反射注册表）在 R8 类合并下
                //    静态初始化崩溃（ExtraFieldUtils "not a concrete class"），即本日
                //    E-0.5.2 首推闪退根因；② X 视频下载链路（直连 mp4 / muxed m3u8
                //    native 分片合并）均无需 ffmpeg，媒体库画质升级已有降级路径。
                YoutubeDL.getInstance().init(this@TwitterDownloaderApp)
                initializedMutable.value = true
                if (scanAfterInit) DirectoryScanner.scanAndRebuildHistory(this@TwitterDownloaderApp)
                Log.i("TwitterDownloaderApp", "Downloader engine initialized")
            } catch (error: Exception) {
                Log.e("TwitterDownloaderApp", "Downloader engine init failed", error)
                initErrorMutable.value = error.message ?: "初始化失败"
            }
        }
    }
}
