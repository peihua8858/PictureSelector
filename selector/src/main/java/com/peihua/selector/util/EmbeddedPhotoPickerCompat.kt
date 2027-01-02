package com.peihua.selector.util

import android.annotation.SuppressLint
import android.os.Build
import android.os.ext.SdkExtensions
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import java.io.File
import java.util.Locale

/**
 * 嵌入式图片选择器的运行时能力判断。
 * 官方口径：API 36+ 支持，向后兼容至 API 34 且 SDK 扩展 >= 15（覆盖 34/35）。
 * 平台 jar 的实际类归属在不同预览版间有出入，故同时做类存在性兜底。
 */
object EmbeddedPhotoPickerCompat {

    private const val FRAMEWORK_PROVIDER_FACTORY =
        "android.widget.photopicker.EmbeddedPhotoPickerProviderFactory"

    // 宿主侧熔断：宿主按自己的渠道分流强制关闭一档时置 true。
    @Volatile
    private var forceDisabled = false

    @JvmStatic
    fun setForceDisabled(disabled: Boolean) {
        forceDisabled = disabled
    }

    // 安卓兼容容器（鸿蒙卓易通/出境易等）特征：这类容器不支持嵌入式选框的
    // 子 Surface 合成（会话能开但一帧像素都合不出来），必须整体退回二档。
    // 业界通行的识别法是读 /proc/self/cgroup 查容器引擎关键字
    // （卓易通基于华为自研 iSulad，无需任何权限）。
    private val CONTAINER_MARKERS =
        arrayOf("isulad", "/lxc/", "zhuoyi", "com.huawei.zhuoyitong")

    @Volatile
    private var containerVerdict: Boolean? = null

    /** 当前进程是否运行在安卓兼容容器内（结果进程内缓存）。 */
    @JvmStatic
    fun isRunningInCompatContainer(): Boolean {
        containerVerdict?.let { return it }
        val verdict = try {
            val text = File("/proc/self/cgroup").readText().lowercase(Locale.ROOT)
            CONTAINER_MARKERS.any { text.contains(it) }
        } catch (_: Throwable) {
            false
        }
        containerVerdict = verdict
        return verdict
    }

    @JvmStatic
    @SuppressLint("NewApi", "ClassVerificationFailure")
    fun isAvailable(): Boolean {
        return !(forceDisabled || isRunningInCompatContainer()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && try {
            Class.forName(FRAMEWORK_PROVIDER_FACTORY)
            Build.VERSION.SDK_INT >= 36 || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 15
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 打开收起形态网格的滚动能力。选框服务默认关闭该开关（收起态上滑不滚动），
     * 而 setCollapsedModeScrollingEnabled 只在 android-37.1 平台 jar 存在
     * （编译目标是 android-37.0），故反射调用；旧版选框服务无此方法时静默忽略。
     */
    @JvmStatic
    @SuppressLint("NewApi", "ClassVerificationFailure")
    fun enableCollapsedModeScrolling(
        builder: EmbeddedPhotoPickerFeatureInfo.Builder
    ) {
        try {
            builder.javaClass
                .getMethod("setCollapsedModeScrollingEnabled", java.lang.Boolean.TYPE)
                .invoke(builder, true)
        } catch (_: Throwable) {
        }
    }

    /**
     * 初始展开/收起形态。部分厂商兼容运行时（如鸿蒙卓易通）的选框框架 jar
     * 是旧快照：类存在、扩展号达标，但没有 setPickerLaunchedInExpandedState，
     * 直调抛 NoSuchMethodError，故反射调用；缺失时静默忽略（默认以展开形态拉起）。
     */
    @JvmStatic
    @SuppressLint("NewApi", "ClassVerificationFailure")
    fun setLaunchedInExpandedState(
        builder: EmbeddedPhotoPickerFeatureInfo.Builder,
        expanded: Boolean
    ) {
        try {
            builder.javaClass
                .getMethod("setPickerLaunchedInExpandedState", java.lang.Boolean.TYPE)
                .invoke(builder, expanded)
        } catch (_: Throwable) {
        }
    }

    /**
     * 指定选框初始落地的 Tab。常量值照抄 android-37.1 的
     * EmbeddedPhotoPickerFeatureInfo（TAB_ALBUMS=0 / TAB_IMAGES=1）。
     */
    const val TAB_ALBUMS = 0
    const val TAB_IMAGES = 1

    /**
     * 收起形态下切换图片/相册网格的入口。setLaunchTab 只在 android-37.1
     * 平台 jar 存在（编译目标是 android-37.0），故反射调用；
     * 旧版选框服务无此方法时静默忽略（Albums 页保持图片网格）。
     */
    @JvmStatic
    @SuppressLint("NewApi", "ClassVerificationFailure")
    fun setLaunchTab(builder: EmbeddedPhotoPickerFeatureInfo.Builder, tab: Int) {
        try {
            builder.javaClass
                .getMethod("setLaunchTab", Integer.TYPE)
                .invoke(builder, tab)
        } catch (_: Throwable) {
        }
    }
}
