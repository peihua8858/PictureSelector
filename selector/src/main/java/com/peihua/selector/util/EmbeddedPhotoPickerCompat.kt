package com.peihua.selector.util

import android.annotation.SuppressLint
import android.os.Build
import android.os.ext.SdkExtensions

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
}
