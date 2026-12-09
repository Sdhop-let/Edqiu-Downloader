# ==================================================================================
# Edqiu R8 keep 规则（2026-11-29 阶段 8 重写）
#
# 原则：规则宁多勿缺。R8 误删导致的运行时崩溃远比体积损失严重；不确定的 keep 一律加上。
# 维护要求：新增反射/JNI/序列化/Worker 面时必须同步补充本文件（见 docs/RELEASE_CHECKLIST.md）。
#
# 清理记录：旧规则 `-keep class com.ed.xinvox.data.**` 已删除——包名早已迁移至
# com.ed.edqiu，该规则自迁移起即失效；原 `-keep class kotlinx.serialization.**`
# 过宽（连框架内部实现一起 keep），已替换为下方官方标准规则 + 应用兜底规则。
# ==================================================================================

# ---------------- 通用属性：诊断与反射元数据 ----------------
# mapping.txt + 行号才能把线上混淆 crash 还原成可读堆栈（发版必须随 APK 归档）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# 泛型签名/内部类/注解：kotlinx.serialization、Room、okhttp 反射解析依赖
-keepattributes Signature,InnerClasses,EnclosingMethod,MethodParameters
-keepattributes *Annotation*,AnnotationDefault
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,RuntimeVisibleTypeAnnotations
-keepattributes RuntimeInvisibleAnnotations,RuntimeInvisibleParameterAnnotations,RuntimeInvisibleTypeAnnotations

# ---------------- kotlinx.serialization ----------------
# @Serializable 数据类（阶段 4-6 新增面）：
#   backup/manifest/BackupManifest.kt（备份清单，恢复链路强依赖字段名）
#   data/backup/BackupModels.kt、backup/recovery/EncryptedBackupManager.kt
#   data/metadata/MetadataFetcher.kt（远端元数据 JSON 解析）
# 官方标准 R8 规则（kotlinx.serialization README）+ 应用侧兜底：
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ed.edqiu.**$$serializer { *; }
-keepclassmembers class com.ed.edqiu.** { *** Companion; }
-keepclasseswithmembers class com.ed.edqiu.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# 兜底：所有 @Serializable 类整体 keep（宁多勿缺——清单 JSON 跨版本恢复字段名不能被混淆）
-keep @kotlinx.serialization.Serializable class * { *; }

# ---------------- Room 双库（data/database/AppDatabase + data/db/EdqiuDatabase）----------------
# Room AAR 自带 consumer rules 覆盖生成类（*_Impl / *_Impl_Impl）；以下为额外显式兜底：
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class **_Impl { *; }
-keep class **_Impl_Impl { *; }
# v18 迁移 + keyset 分页（分页 keyset 查询 SQL 由生成类承载）
-keep class androidx.room.** { *; }
-dontwarn androidx.room.paging.**

# ---------------- WorkManager（background/ 下 8 个 CoroutineWorker）----------------
# WorkManager 持久化任务按类名字符串反射实例化（WorkerFactory），类与其构造器必须保留；
# androidx.work 自带 consumer rules，此处显式兜底（TrashCleanupWorker/HashComputeWorker/
# DownloadQueueWorker/YtdlpEngineUpdateWorker/WebDavAutoBackupScheduler 等）：
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
-keep class * extends androidx.work.CoroutineWorker { <init>(...); }
-keep class * extends androidx.work.Worker { <init>(...); }
-keep class androidx.work.** { *; }

# ---------------- youtubedl-android + 内嵌 Python 运行时（关键风险点）----------------
# com.yausername.youtubedl_android.YoutubeDL / com.yausername.ffmpeg.FFmpeg（TwitterDownloaderApp
# 初始化）：JNI 加载 libpython/ffmpeg 载荷（ffmpeg.zip.so/python.zip.so 运行时解压），
# Python 侧（yt-dlp）经桥接层反射调用 Java 类——类名/方法名/字段名混淆即运行时崩溃。
# python 运行时为 youtubedl-android AAR 内嵌（Chaquopy 风格，com.chaquo.** 打包于 AAR 内），
# 应用未直接依赖 Chaquopy 插件；整体 keep 覆盖桥接面：
-keep class com.yausername.** { *; }
-keep class com.chaquo.** { *; }
-dontwarn com.yausername.**
-dontwarn com.chaquo.**
# AAR 依赖的解压/IO 工具链可选项
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**

# ---------------- Media3 / Compose / Coil / DataStore / security-crypto ----------------
# 均自带 consumer rules，无需额外 keep（误 keep 反而阻碍收缩体积）。
# 若后续引入这些库的反射用法，需在此补充。

# ---------------- WebDAV 通道（backup/provider/WebDavEngine + okhttp）----------------
# XML 解析用 android.util.Xml.newPullParser（framework 类，无需 keep）；
# okhttp 4.12 自带 consumer rules，以下仅 -dontwarn 可选项：
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# ---------------- 手动 DI（di/EdqiuViewModelFactory + AppContainer）----------------
# 工厂按 Class<T> 手工分发（无 Dagger/Hilt）；ViewModel 均为直接引用，理论可达，
# 显式 keep 构造器以覆盖 androidx.lifecycle 反射兜底路径（宁多勿缺）：
-keep class com.ed.edqiu.di.** { *; }
-keep class * extends androidx.lifecycle.ViewModel { <init>(...); }
-keep class * extends androidx.lifecycle.ViewModelProvider.Factory { *; }
-keep class * implements androidx.lifecycle.ViewModelProvider.Factory { *; }

# ---------------- 应用数据层（兜底，替代旧 xinvox 规则）----------------
# 序列化模型、Room 实体/DAO、备份/恢复链路：字段名跨版本（备份 JSON/数据库列名）不可混淆。
# 此范围较大是刻意取舍：数据层体量小，而备份文件跨版本兼容是硬要求。
-keep class com.ed.edqiu.data.model.** { *; }
-keep class com.ed.edqiu.data.database.** { *; }
-keep class com.ed.edqiu.data.db.** { *; }
-keep class com.ed.edqiu.data.backup.** { *; }
-keep class com.ed.edqiu.backup.** { *; }

# ---------------- 枚举/Parcelable/Provider ----------------
# 枚举 values/valueOf（默认规则已含，此处追加 Companion 兜底）
-keepclassmembers enum com.ed.edqiu.** { values(); valueOf(...); *** Companion; }
# Parcelable CREATOR（默认规则已含，显式兜底）
-keepclassmembers class * implements android.os.Parcelable { public static final ** CREATOR; }
# ContentProvider/Service/Receiver 由 manifest 引用，AGP 自动 keep；不额外收窄。

# ---------------- commons-compress（youtubedl-android ZipUtils 解压链）----------------
# 2026-12-09 E-0.5.2 实测闪退根因之一：ExtraFieldUtils.<clinit> 反射实例化
# ZipExtraField 实现类并做 concrete 校验（"class X is not a concrete class"），
# R8 横向类合并把实现类并入抽象类后反射即炸——FFmpeg.init 启动链首当其冲。
# ffmpeg AAR 已移除，但 YoutubeDL.init 的 yt-dlp 载荷解压仍走同一 ZipUtils
# （新装设备无版本标记必然触发解压），此规则保命，宁多勿缺：
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
