package com.peihua.selector.util

import android.annotation.SuppressLint
import android.os.Build
import android.os.ext.SdkExtensions
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo

/**
 * 嵌入式图片选择器的运行时能力判断。
 * 官方口径：API 36+ 支持，向后兼容至 API 34 且 SDK 扩展 >= 15（覆盖 34/35）。
 * 平台 jar 的实际类归属在不同预览版间有出入，故同时做类存在性兜底。
 */
object EmbeddedPhotoPickerCompat {

    private const val FRAMEWORK_PROVIDER_FACTORY =
        "android.widget.photopicker.EmbeddedPhotoPickerProviderFactory"

    @JvmStatic
    @SuppressLint("NewApi", "ClassVerificationFailure")
    fun isAvailable(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && try {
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
                .getMethod("setLaunchTab", java.lang.Integer.TYPE)
                .invoke(builder, tab)
        } catch (_: Throwable) {
        }
    }
}
