package com.ed.edqiu.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * WebDAV 网盘预设数据。
 *
 * 预设只是「自动填模板」：点击后会把 serverUrlTemplate / remotePathTemplate 填入配置，
 * 用户仍可手动修改地址、路径、账号与密码。
 *
 * @property needsMembership 该网盘的 WebDAV 功能是否需要付费会员/VIP（仅作 UI 提示，不阻断配置）
 */
data class WebDavProvider(
    val id: String,
    val name: String,
    val serverUrlTemplate: String,
    val remotePathTemplate: String,
    val description: String,
    val needsMembership: Boolean = false,
)

/**
 * 网盘预设列表（最后一个为自定义，模板为空表示不覆盖用户已填内容）。
 *
 * 2026-10 统一 WebDAV 通道：移除百度网盘 / 阿里云盘预设——两者无官方 WebDAV，
 * 模板里的 `<内网IP>` 占位属"配置不完整"误导源，用户照填必然同步失败。
 * 此类网盘可经 CloudDrive2 / alist 挂载出 WebDAV 后选「自定义」接入（描述已注明）。
 *
 * 2026-11 勘误：移除移动云盘预设（webdav.139.com 实测无效——DNS 解析到内网、502，
 * 移动云盘无官方 WebDAV，仅私有 API）；城通网盘 WebDAV 已收紧为仅付费会员可用。
 */
/**
 * 仅保留本地“自定义”连接入口；服务商和 WebDAV 地址模板完全由云控清单维护。
 * 云控不可用或清空时用户仍可手工填写任意 WebDAV 地址。
 */
val webDavProviders: List<WebDavProvider> = listOf(
    WebDavProvider(
        id = "custom",
        name = "自定义",
        serverUrlTemplate = "",
        remotePathTemplate = "",
        description = "手动填写任意 WebDAV 地址、账号、密码与远程目录。",
        needsMembership = false,
    ),
)

/**
 * 云控：manifest `webdavPresets` 是服务商配置的唯一来源，完全替换服务商列表，
 * 不再与硬编码网盘预设合并；本地只追加固定的「自定义」连接入口。
 * 云控配置中的每个条目都可新增/删除/改名/修改模板；用户仍须自行测试连接并保存凭证。
 */
fun webDavProvidersWithCloud(
    cloud: List<com.ed.edqiu.data.xapi.XApiClient.CloudWebDavOverride>,
    builtIn: List<WebDavProvider> = webDavProviders,
): List<WebDavProvider> {
    // `builtIn` is retained as a source-compatible parameter for existing callers/tests, but only
    // its custom/manual entry may survive. Cloud-managed provider definitions are authoritative.
    val custom = builtIn.firstOrNull { it.id == "custom" } ?: webDavProviders.single()
    val providers = cloud.asSequence()
        .filterNot { it.id == "custom" }
        .mapNotNull { item ->
            val name = item.name ?: return@mapNotNull null
            val template = item.serverUrlTemplate ?: return@mapNotNull null
            WebDavProvider(
                id = item.id,
                name = name,
                serverUrlTemplate = template,
                remotePathTemplate = item.remotePathTemplate.orEmpty(),
                description = item.description ?: "云控提供的 WebDAV 连接模板。",
                needsMembership = item.needsMembership ?: false,
            )
        }
        .toList()
    return providers + custom
}

/** Form values shown for the selected provider, preferring user-saved values over cloud templates. */
data class WebDavProviderFormDefaults(
    val serverUrl: String,
    val remotePath: String,
)

fun webDavProviderFormDefaults(
    provider: WebDavProvider?,
    savedServerUrl: String,
    savedRemotePath: String,
    hasSavedConfig: Boolean,
): WebDavProviderFormDefaults = WebDavProviderFormDefaults(
    serverUrl = if (hasSavedConfig) savedServerUrl else savedServerUrl.ifBlank { provider?.serverUrlTemplate.orEmpty() },
    remotePath = when {
        // 城通子路径会导致鉴权失败；与同步引擎保持一致，始终展示工作空间根。
        provider?.id == "ctfile" -> ""
        hasSavedConfig -> savedRemotePath
        else -> savedRemotePath.ifBlank { provider?.remotePathTemplate.orEmpty() }
    },
)

/**
 * 横向滚动的网盘预设胶囊 chips。
 *
 * 2026-11-21 云控：预设列表经 [webDavProvidersWithCloud] 与 manifest webdavPresets 合并。
 *
 * 视觉风格参考库内 FilterTabs：选中时 primaryContainer 底色 + 内描边 + 语义点，
 * 未选中时 surfaceContainer 半透明底 + 淡描边。
 * 需要会员的网盘名后缀「*」角标（选中有 description 说明，不作阻断）。
 */
@Composable
fun WebDavProviderSelector(
    selectedProviderId: String,
    onProviderSelected: (WebDavProvider) -> Unit,
    modifier: Modifier = Modifier,
    providers: List<WebDavProvider>? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Cloud data is read on composition so returning to settings picks up the latest persisted list.
    val providerOptions = providers
        ?: webDavProvidersWithCloud(com.ed.edqiu.data.xapi.XApiClient.webdavPresetsSafe(context))
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        providerOptions.forEach { provider ->
            val selected = provider.id == selectedProviderId
            Surface(
                modifier = Modifier.clickable { onProviderSelected(provider) },
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
                },
                border = BorderStroke(
                    1.dp,
                    if (selected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
                    }
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 选中态语义点：保留双通道辨识（无障碍要求）
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = if (provider.needsMembership) "${provider.name}✻" else provider.name,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }
            }
        }
    }
}
