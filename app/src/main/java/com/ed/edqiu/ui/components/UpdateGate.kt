package com.ed.edqiu.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ed.edqiu.BuildConfig
import com.ed.edqiu.data.xapi.CloudGateSupport
import com.ed.edqiu.data.xapi.XApiClient
import com.ed.edqiu.log.EdqiuLog
import com.ed.edqiu.service.AppUpdateService
import kotlinx.coroutines.launch

/**
 * 强制更新拦截（E-0.1.3，任务书 11.3 更新安全 + 云控 minVersionCode）：
 * 云控门槛 > 当前 versionCode 时全屏 Dialog 阻断，
 * 仅提供「立即更新」（GitHub Release → 镜像源优先下载 → 签名/版本自校验 → 安装意图）
 * 与「重试」；无绕过路径——这是"强制"的语义本体。
 *
 * 触发链：启动/前台周期检查或设置页主动刷新后，XApiClient 拉取并落盘 →
 * 本组件读 [XApiClient.forceUpdateGate] 判定。2026-11-29 起 cloud_config.json 权威
 * （作者可云控 enabled=false 关闭强更），旧清单 minVersionCode 为回退值；
 * title/message 云端自定义，空白回落内置文案。
 *
 * 更新包验证复用 AppUpdateService 既有链路（versionCode 不降级 + 签名一致性，阶段 0 审计 P0 保持）。
 */
@Composable
fun UpdateGate() {
    // CloudConfig 落盘后 revision 改变：本会话立即重读，避免旧 remember 快照等到重启。
    val cloudRevision by XApiClient.cloudControlRevision.collectAsState(initial = 0L)
    // 无 init 安全读取（首装未拉过清单/云控 → 0 = 不拦截，走正常首启流程）
    val gate = remember(cloudRevision) { XApiClient.forceUpdateGate() }
    if (!CloudGateSupport.shouldForceUpdate(gate.minVersionCode, BuildConfig.VERSION_CODE)) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(Phase.IDLE) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun startUpdate() {
        phase = Phase.CHECKING
        errorMsg = null
        scope.launch {
            runCatching {
                val info = AppUpdateService.checkForUpdate(context).getOrNull()
                    ?: throw IllegalStateException("暂未获取到新版本信息，请稍后重试")
                if (info.versionCode <= BuildConfig.VERSION_CODE) {
                    throw IllegalStateException("发布通道尚未就绪（latest 未见新版本），请稍后重试")
                }
                phase = Phase.DOWNLOADING
                // 镜像源优先（gh-proxy 加速），失败时应用层自行回落直连的兜底由 AppUpdateService 内部处理
                val apk = AppUpdateService.downloadApk(context, info, useMirror = true) { p ->
                    progress = p
                }.getOrThrow()
                phase = Phase.INSTALLING
                val ok = AppUpdateService.installApk(context, apk)
                if (!ok) throw IllegalStateException("未能拉起安装器（请允许安装未知来源应用）")
            }.onFailure { e ->
                EdqiuLog.w("UpdateGate", "强制更新流程失败", e)
                phase = Phase.IDLE
                errorMsg = e.message ?: "更新失败，请重试"
            }
        }
    }

    Dialog(
        onDismissRequest = { /* 强制更新：禁止点外关闭 */ },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                gate.title ?: "发现必须安装的新版本",
                fontWeight = FontWeight.Bold,
            )
            Text(
                gate.message ?: (
                    "当前版本 " + BuildConfig.VERSION_NAME + " 已不再受支持，需要更新到 " +
                        targetVersionName(gate.minVersionCode) +
                        " 才能继续使用。更新由发布通道下发并经签名自校验，不会丢失本地数据。"
                    ),
            )
            if (phase == Phase.DOWNLOADING) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                )
                Text("下载中 ${(progress * 100).toInt()}%")
            } else {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = { startUpdate() }, enabled = phase != Phase.INSTALLING) {
                    Text(
                        when (phase) {
                            Phase.CHECKING -> "正在检查发布通道…"
                            Phase.INSTALLING -> "已校验，正在拉起安装…"
                            else -> "立即更新"
                        }
                    )
                }
            }
            errorMsg?.let { Text(it) }
        }
    }
}

private enum class Phase { IDLE, CHECKING, DOWNLOADING, INSTALLING }

/** versionCode → 展示版本名（E-x.y.z），与 E-0.x 版本体系（versionCode 自 100 起）对齐。 */
private fun targetVersionName(code: Int): String =
    "E-" + code / 10_000 + "." + code % 10_000 / 100 + "." + code % 100
