package com.ed.edqiu.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.ed.edqiu.BuildConfig
import com.ed.edqiu.data.media.AvatarStore
import com.ed.edqiu.navigation.MineNav
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.components.SmoothAlertDialog
import com.ed.edqiu.ui.navigation.LocalAppContainer
import com.ed.edqiu.ui.settings.XSection
import com.ed.edqiu.ui.util.pressableNoRipple
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

private enum class SubMenu { LIBRARY, NETWORK, SETTINGS }

/**
 * 我的（2026-10-20 定稿：新头部 + 统计卡保留，入口列表恢复 v1.9.2 旧版六领域卡）。
 *
 * 版式（自上而下）：
 * - 身份区横排档案风（2026-12-09 素白 v2）：70dp 玻璃环头像 + 昵称/@ID/版本行，整列可点编辑；
 * - L1 统计卡：三列等宽 + 1px 分隔 + 等宽数字（已下载 / 占用空间 / 收件箱，全部真实计数）；
 * - 三张领域卡（2026-11-12 IA 精简，点标题展开子项）：作品库 / 网络与同步 / 设置；
 *   原「订阅与自动化/外观与播放/存储与备份/通用/关于本机」五块合并进上述三卡。
 * - 本屏无 L3（二级页收敛范式）。
 *
 * 备份中心（2026-10 新媒体备份浮层）不走本页入口，经「网络与同步 → 网盘同步 →
 * 同步情况详情」可达（WebDAV 测试连接通过后显示）。
 */
@Composable
fun MineScreen(mineNav: MineNav) {
    var expandedSection by remember { mutableStateOf<SubMenu?>(null) }

    BackHandler(enabled = expandedSection != null) {
        expandedSection = null
    }

    val statsVm: MineStatsViewModel = viewModel()
    val stats by statsVm.stats.collectAsStateWithLifecycle()

    // ===== 身份区自定义（2026-11-07 横排档案风）：昵称 / ID / 头像 =====
    val appContainer = LocalAppContainer.current
    val settingsRepo = appContainer.settingsRepository
    val context = LocalContext.current
    val identityScope = rememberCoroutineScope()
    val profileName by settingsRepo.profileNameFlow.collectAsStateWithLifecycle(initialValue = "")
    val profileId by settingsRepo.profileIdFlow.collectAsStateWithLifecycle(initialValue = "")
    val profileAvatarPath by settingsRepo.profileAvatarPathFlow.collectAsStateWithLifecycle(initialValue = "")
    val displayName = profileName.ifBlank { "小秋" }
    val displayId = profileId.ifBlank { "edqiu_local" }
    // 2026-12-09 身份编辑重设计（页内展开面板，弃弹窗）：真机实证（PLK110/ColorOS 17）
    // TextField 置于 Dialog 独立窗口时，IME 弹出的瞬间 ColorOS 浮窗系统（Flexible Task/
    // ZoomInsetsController）介入窗口重组，弹窗被静默销毁（"修改时弹窗突然消失"）。
    // 全 app 规范本就如此：所有带输入框的表单都在页内（EdqiuSettingsScreen 分区页），
    // 唯一把 TextField 塞进弹窗的就是这里——现回归页内展开面板，弹窗只承载纯按钮反馈。
    var avatarPanel by remember { mutableStateOf(false) }
    var editPanel by remember { mutableStateOf(false) }
    var identityError by remember { mutableStateOf<String?>(null) }
    // 2026-12-09 身份编辑修复：保存成功也走弹窗确认（反馈一律弹窗约定）——
    // 旧实现成功静默、失败也静默（editSafe 吞错），用户无法区分「改成了」与「没写进去」
    var identitySaved by remember { mutableStateOf(false) }
    // 相册选图（photo picker，无需存储权限）：
    // 2026-12-09 修复换头像断链——新顺序 = 落盘新文件 → 写 DataStore 确认 → 删旧文件；
    // 写入失败回滚删新文件并弹错，旧头像路径全程不被触碰
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            identityScope.launch {
                val previous = profileAvatarPath
                val saved = AvatarStore.saveFromUri(context, uri)
                if (saved != null) {
                    val ok = settingsRepo.setProfileAvatarPath(saved)
                    if (ok) {
                        if (previous.isNotBlank()) AvatarStore.deleteAvatar(previous)
                        identitySaved = true
                    } else {
                        AvatarStore.deleteAvatar(saved)
                        identityError = "头像保存失败（写入未确认），请重试或换一张图片"
                    }
                } else {
                    identityError = "头像保存失败，请重试或换一张图片"
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // ===== 身份区（2026-11-07 横排档案风重设计）：支持自定义头像/昵称/ID =====
        // 保留「浮在舞台上」的 primary 径向光晕（与 GlassBackground 光斑同语言）；
        // 布局从居中竖排改为档案风横排——头像左（点击换头像）、名字+@ID+版本行右
        //（整列可点编辑），信息密度与可定制性双升；玻璃环 + 暖色渐变兜底保留品牌身份
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(136.dp),
            contentAlignment = Alignment.Center,
        ) {
            // primary 径向光晕：身份区的色彩来源，边缘透明融进壁纸（默认圆心=区域中心）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                Color.Transparent
                            ),
                            radius = 620f
                        )
                    )
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 玻璃环头像：自定义图片优先，否则回退品牌暖渐变+首字；点击弹头像设置
                GlassSurface(
                    tier = GlassTier.L2,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(70.dp)
                        .pressableNoRipple {
                            // 两个面板互斥：开头像条必收编辑面板，反之亦然
                            editPanel = false
                            avatarPanel = !avatarPanel
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                            .shadow(6.dp, CircleShape)
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (profileAvatarPath.isNotBlank()) {
                            // 2026-12-09：文件缺失兜底——AsyncImage 加载失败（旧链路删除残留/
                            // 存储迁移）时退回首字渐变头像，不再渲染空白圆
                            var avatarLoadFailed by remember(profileAvatarPath) { mutableStateOf(false) }
                            if (!avatarLoadFailed) {
                                AsyncImage(
                                    model = File(profileAvatarPath),
                                    contentDescription = "头像",
                                    contentScale = ContentScale.Crop,
                                    onError = { avatarLoadFailed = true },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                DefaultAvatarBadge(displayName)
                            }
                        } else {
                            DefaultAvatarBadge(displayName)
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                // 名字 / @ID / 版本行：整列可点 → 编辑昵称与 ID
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .pressableNoRipple {
                        avatarPanel = false
                        editPanel = !editPanel
                    },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = displayName,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "编辑昵称与 ID",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(14.dp),
                        )
                    }
                    Text(
                        text = "@$displayId",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = "Edqiu v${BuildConfig.VERSION_NAME} · 本地账户",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }

        // ===== 身份操作面板（2026-12-09 页内展开）：展开时返回键先收面板再退页面 =====
        androidx.activity.compose.BackHandler(enabled = avatarPanel || editPanel) {
            avatarPanel = false
            editPanel = false
        }

        // 头像操作条：页内展开（无 Dialog 窗口，规避 ColorOS 弹窗+IME 互斥 bug）
        AnimatedVisibility(
            visible = avatarPanel,
            enter = fadeIn() + androidx.compose.animation.expandVertically(),
            exit = fadeOut() + androidx.compose.animation.shrinkVertically()
        ) {
            GlassSurface(
                tier = GlassTier.L1,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(onClick = {
                        avatarPanel = false
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }) { Text("从相册选择") }
                    if (profileAvatarPath.isNotBlank()) {
                        TextButton(onClick = {
                            avatarPanel = false
                            identityScope.launch {
                                // 2026-12-09：写入确认后才删文件——旧实现先删文件再写路径，
                                // 写失败时路径指向已删文件，头像永久丢失
                                val ok = settingsRepo.setProfileAvatarPath(null)
                                if (ok) {
                                    AvatarStore.deleteAvatar(profileAvatarPath)
                                    identitySaved = true
                                } else {
                                    identityError = "恢复默认头像失败（写入未确认），请重试"
                                }
                            }
                        }) { Text("恢复默认头像") }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { avatarPanel = false }) { Text("取消") }
                }
            }
        }

        // 身份编辑面板：页内展开（2026-12-09），与 EdqiuSettingsScreen 表单同一范式
        AnimatedVisibility(
            visible = editPanel,
            enter = fadeIn() + androidx.compose.animation.expandVertically(),
            exit = fadeOut() + androidx.compose.animation.shrinkVertically()
        ) {
            // 2026-11-07 审计修复：ID 输入校验——旧实现 take(24) 截断了事，空格/@/中文
            // 全放行（显示成 @@x），空白 ID 静默回退 edqiu_local。限定合法字符集，
            // 非法即禁用保存并提示
            var nameInput by remember(editPanel) { mutableStateOf(profileName) }
            var idInput by remember(editPanel) { mutableStateOf(profileId) }
            val idValid = idInput.isNotBlank() && idInput.all { it.isLetterOrDigit() || it == '_' || it == '.' }
            val nameTooLong = nameInput.length > 24
            GlassSurface(
                tier = GlassTier.L1,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { input -> nameInput = input.replace("\n", "").take(24) },
                        label = { Text("昵称") },
                        supportingText = { if (nameTooLong) Text("最多 24 个字符", color = MaterialTheme.colorScheme.error) },
                        isError = nameTooLong,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = idInput,
                        onValueChange = { input ->
                            // 输入即清洗：去空白与 @（显示时自动加 @ 前缀）
                            idInput = input.filterNot { it.isWhitespace() || it == '@' }.take(24)
                        },
                        label = { Text("ID（显示为 @ 后缀）") },
                        supportingText = {
                            if (idInput.isNotBlank() && !idValid) {
                                Text("仅支持字母、数字、下划线和点", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        isError = !idValid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { editPanel = false }) { Text("取消") }
                        TextButton(
                            enabled = idValid && !nameTooLong,
                            onClick = {
                                editPanel = false
                                identityScope.launch {
                                    // 2026-12-09 身份编辑修复：写入结果回传弹窗反馈，
                                    // 失败不再静默（editSafe 旧链路写失败 = 假装保存成功）
                                    val okName = settingsRepo.setProfileName(nameInput.trim())
                                    val okId = settingsRepo.setProfileId(idInput)
                                    if (okName && okId) identitySaved = true
                                    else identityError = "保存未写入存储，请重试；若持续失败请检查存储空间"
                                }
                            }
                        ) { Text("保存") }
                    }
                }
            }
        }
        identityError?.let { message ->
            SmoothAlertDialog(
                onDismissRequest = { identityError = null },
                title = { Text("操作失败") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = { identityError = null }) { Text("知道了") }
                }
            )
        }
        if (identitySaved) {
            SmoothAlertDialog(
                onDismissRequest = { identitySaved = false },
                title = { Text("操作成功") },
                text = { Text("身份信息已更新") },
                confirmButton = {
                    TextButton(onClick = { identitySaved = false }) { Text("知道了") }
                }
            )
        }

        // ===== 主体：统计卡 + 三领域卡菜单（2026-10-24 常规流式布局，
        // 移除旧 -24dp 上叠 hack——头部不再是不透明横幅，无需压边衔接）=====
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatsCard(stats)

            // 心智模型：作品库（看与管）→ 网络与同步（连云端）→ 设置（偏好与维护）
            ExpandableMenuSection(
                icon = Icons.Default.VideoLibrary,
                title = "作品库",
                subtitle = "已下载媒体、订阅与历史管理",
                isExpanded = expandedSection == SubMenu.LIBRARY,
                onToggle = { expandedSection = toggle(expandedSection, SubMenu.LIBRARY) }
            ) {
                SubMenuItemRow(Icons.Default.Download, "下载中心", "查看下载任务与已保存作品", mineNav.openDownloadCenter)
                SubMenuDivider()
                // 2026-10-24：30 天保留期清理已实装（启动时清过期归档），文案恢复承诺
                SubMenuItemRow(Icons.Default.Delete, "回收站", "已删除项目保留 30 天，可随时恢复", mineNav.openTrash)
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.Person, "作者中心", "按作者浏览内容并管理订阅", mineNav.openAuthors)
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.NotificationsActive, "作品订阅", "关注作者主页，新作品入库后可点按下载") { mineNav.openSubscription() }
            }
            ExpandableMenuSection(
                icon = Icons.Default.Public,
                title = "网络与同步",
                subtitle = "网络访问、WebDAV 与云端备份",
                isExpanded = expandedSection == SubMenu.NETWORK,
                onToggle = { expandedSection = toggle(expandedSection, SubMenu.NETWORK) }
            ) {
                SubMenuItemRow(Icons.Default.Lock, "网络连接", "管理代理与 Cookie，改善受限内容访问") { mineNav.openEdqiuSection(XSection.NETWORK) }
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.Sync, "网盘同步", "连接 WebDAV 私有云盘，双向同步备份") { mineNav.openEdqiuSection(XSection.WEBDAV) }
            }
            ExpandableMenuSection(
                icon = Icons.Default.Settings,
                title = "设置",
                subtitle = "浏览模式、主题与应用维护",
                isExpanded = expandedSection == SubMenu.SETTINGS,
                onToggle = { expandedSection = toggle(expandedSection, SubMenu.SETTINGS) }
            ) {
                SubMenuItemRow(Icons.Default.AutoAwesome, "外观与浏览", "浏览模式、主题配色、玻璃/底栏、显示与触感") { mineNav.openEdqiuSection(XSection.APPEARANCE) }
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.SmartDisplay, "播放体验", "双播放器、手势控制、播放记忆与恢复定位") { mineNav.openEdqiuSection(XSection.PLAYBACK) }
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.Save, "存储与备份", "下载存储、监控目录、数据备份与导入导出") { mineNav.openEdqiuSection(XSection.STORAGE) }
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.Settings, "更新与工具", "检查版本更新、查看日志与诊断") { mineNav.openEdqiuSection(XSection.UPDATE) }
                SubMenuDivider()
                SubMenuItemRow(Icons.Default.Info, "关于软件", "版本与使用指南 · v${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}") { mineNav.openEdqiuSection(XSection.ABOUT) }
            }

            // 悬浮 Tab 栏净空
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

/** 展开态切换：再点一次同一张卡收起，点别的卡换展开（手风琴）。 */
private fun toggle(current: SubMenu?, target: SubMenu): SubMenu? =
    if (current == target) null else target

/**
 * 默认头像徽记（2026-12-09 从 MineScreen 内联提取复用）：
 * 品牌暖渐变底 + 首字。自定义头像缺失/加载失败时兜底展示。
 */
@Composable
private fun DefaultAvatarBadge(displayName: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF333338), Color(0xFF17171A))
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = displayName.firstOrNull()?.toString() ?: "秋",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

/** L1 统计卡：三列等宽 + 1px 分隔线 + 等宽数字。 */
@Composable
private fun StatsCard(stats: MineStatsViewModel.Stats) {
    GlassSurface(
        tier = GlassTier.L1,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatCell(
                value = stats.downloadedCount.toString(),
                label = "已下载",
                modifier = Modifier.weight(1f),
            )
            StatDivider()
            StatCell(
                value = formatStorage(stats.storageBytes),
                label = "占用空间",
                modifier = Modifier.weight(1f),
            )
            StatDivider()
            StatCell(
                value = stats.inboxCount.toString(),
                label = "收件箱",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 9.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatDivider() {
    Box(
        modifier = Modifier
            .size(width = 1.dp, height = 28.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
    )
}

/**
 * 分组内的可展开入口行（2026-09-30 版式对齐设计稿：32dp 图标座 + 15sp 标题 + 徽标可选）。
 * 折叠时箭头朝右「›」，展开后旋转 90° 朝下；badge 为 null 时不显示徽标。
 */
@Composable
private fun ExpandableMenuSection(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String? = null,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 90f else 0f,
        label = "chevron"
    )

    // 2026-10-15 IA 重做：玻璃底从组级（SettingsGroup）移到卡级——每张领域卡
    // 独立玻璃卡（同款 L1 / 20dp 圆角），展开内容收进同一块玻璃内
    GlassSurface(
        tier = GlassTier.L1,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .pressableNoRipple { onToggle() }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(17.dp)
                )
            }
            Column(
                modifier = Modifier
                    .padding(start = 14.dp)
                    .weight(1f)
            ) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (badge != null) {
                Text(
                    badge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(20.dp)
                    .rotate(chevronRotation)
            )
        }

        // 2026-09-14：展开动画利落化 —— 原 MediumBouncy+StiffnessLow 慢弹跳拖沓生硬；
        // 改为 iOS 手感的微弹快速展开（~250ms 落定，弹跳极轻），fade 同步
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
            ) + fadeIn(tween(180)),
            exit = shrinkVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)
            ) + fadeOut(tween(140))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp, top = 2.dp, bottom = 8.dp)
            ) {
                content()
            }
        }
        }
    }
}

@Composable
private fun SubMenuItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .pressableNoRipple { onClick() }
            .padding(vertical = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(14.dp)
            )
        }
        Column(
            modifier = Modifier
                .padding(start = 10.dp)
                .weight(1f)
        ) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier
                .size(16.dp)
                .rotate(-90f)
        )
    }
}

@Composable
private fun SubMenuDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.10f),
        thickness = 0.5.dp
    )
}

// ================= 语义色与格式化 =================

/** 占用空间：5.2G / 312M / 128K（设计规范等宽口径，整数位无小数点）。 */
private fun formatStorage(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1fG", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.0fM", bytes / 1048576.0)
    bytes >= 1L shl 10 -> String.format(Locale.US, "%.0fK", bytes / 1024.0)
    else -> "$bytes"
}
