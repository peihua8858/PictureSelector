package com.peihua.selector.result.contract

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.annotation.CallSuper
import com.fz.common.array.splicing
import com.peihua.selector.photos.PhotoPickerActivity
import com.peihua.selector.result.PhotoVisualMediaRequest
import com.peihua.selector.util.getClipDataUris
import kotlinx.parcelize.Parcelize

open class PhotoVisualMedia : ActivityResultContract<PhotoVisualMediaRequest, Uri?>() {
    companion object {
        /**
         * Check if the current device has support for the photo picker by checking the running
         * Android version or the SDK extension version.
         *
         * Note that this does not check for any Intent handled by
         * [ACTION_SYSTEM_FALLBACK_PICK_IMAGES].
         */
        @SuppressLint("ClassVerificationFailure", "NewApi")
        @Deprecated(
            message = "This method is deprecated in favor of isPhotoPickerAvailable(context) " +
                    "to support the picker provided by updatable system apps",
            replaceWith = ReplaceWith("isPhotoPickerAvailable(context)")
        )
        @JvmStatic
        fun isPhotoPickerAvailable(): Boolean {
            return isSystemPickerAvailable()
        }

        /**
         * In cases where the system framework provided [MediaStore.ACTION_PICK_IMAGES]
         * Photo Picker cannot be implemented, OEMs or system apps can provide a consistent
         * Photo Picker experience to those devices by creating an Activity that handles
         * this action. This app must also include [Intent.CATEGORY_DEFAULT] in the activity's
         * intent filter.
         *
         * Only system apps can implement this action - any non-system apps will be ignored
         * when searching for the activities that handle this Intent.
         *
         * Note: this should not be used directly, instead relying on the selection logic
         * done by [createIntent] to create the correct Intent for the current device.
         */
        @Suppress("ActionValue")
        /* Don't include SYSTEM_FALLBACK in the action */
        const val ACTION_SYSTEM_FALLBACK_PICK_IMAGES =
            "androidx.activity.result.contract.action.PICK_IMAGES"

        /**
         * Extra that will be sent by [PickMultipleVisualMedia] to an Activity that handles
         * [ACTION_SYSTEM_FALLBACK_PICK_IMAGES] that indicates that maximum number of photos
         * the user should select.
         *
         * If this extra is not present, only a single photo should be selectable.
         *
         * If this extra is present but equal to [Int.MAX_VALUE], then no limit should
         * be enforced.
         */
        @Suppress("ActionValue")
        /* Don't include SYSTEM_FALLBACK in the extra */
        const val EXTRA_SYSTEM_FALLBACK_PICK_IMAGES_MAX =
            "androidx.activity.result.contract.extra.PICK_IMAGES_MAX"

        internal const val GMS_ACTION_PICK_IMAGES =
            "com.google.android.gms.provider.action.PICK_IMAGES"
        internal const val GMS_EXTRA_PICK_IMAGES_MAX =
            "com.google.android.gms.provider.extra.PICK_IMAGES_MAX"
        const val EXTRA_PICK_IMAGES_MAX = MediaStore.EXTRA_PICK_IMAGES_MAX

        /**
         * 已选中图片列表
         */
        const val EXTRA_SELECTED_PICK_IMAGES = "SELECTED_PICK_IMAGES"

        /**
         * Check if the current device has support for the photo picker by checking the running
         * Android version, the SDK extension version or the picker provided by
         * a system app implementing [ACTION_SYSTEM_FALLBACK_PICK_IMAGES].
         */
        @SuppressLint("ClassVerificationFailure", "NewApi")
        @JvmStatic
        fun isPhotoPickerAvailable(context: Context): Boolean {
            return isSystemPickerAvailable() || isSystemFallbackPickerAvailable(context) ||
                    isGmsPickerAvailable(context)
        }

        /**
         * Check if the current device has support for the system framework provided photo
         * picker by checking the running Android version or the SDK extension version.
         *
         * Note that this does not check for any Intent handled by
         * [ACTION_SYSTEM_FALLBACK_PICK_IMAGES].
         */
        @SuppressLint("ClassVerificationFailure", "NewApi")
        @JvmStatic
        internal fun isSystemPickerAvailable(): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                true
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // getExtension is seen as part of Android Tiramisu only while the SdkExtensions
                // have been added on Android R
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2
            } else {
                false
            }
        }

        @JvmStatic
        internal fun isSystemFallbackPickerAvailable(context: Context): Boolean {
            return getSystemFallbackPicker(context) != null
        }

        @Suppress("DEPRECATION")
        @JvmStatic
        internal fun getSystemFallbackPicker(context: Context): ResolveInfo? {
            return context.packageManager.resolveActivity(
                Intent(ACTION_SYSTEM_FALLBACK_PICK_IMAGES),
                PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
            )
        }

        @JvmStatic
        internal fun isGmsPickerAvailable(context: Context): Boolean {
            return getGmsPicker(context) != null
        }

        @Suppress("DEPRECATION")
        @JvmStatic
        internal fun getGmsPicker(context: Context): ResolveInfo? {
            return context.packageManager.resolveActivity(
                Intent(GMS_ACTION_PICK_IMAGES),
                PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
            )
        }

        /**
         * 全屏系统选择器（[MediaStore.ACTION_PICK_IMAGES]）是否支持预选回显
         * （[MediaStore.EXTRA_PICKER_PRE_SELECTION_URIS]）。
         * 官方口径：API 36+，或 API 30+ 且 R Extensions >= 15。
         * 该能力只在多选模式生效，能把既有选择以勾选态带入选择器，返回最终完整选择集。
         */
        @SuppressLint("ClassVerificationFailure", "NewApi")
        @JvmStatic
        internal fun isPickerPreSelectionSupported(): Boolean {
            return if (Build.VERSION.SDK_INT >= 36) {
                true
            } else {
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 15
            }
        }

        internal fun getVisualMimeType(input: VisualMediaType): String? {
            return when (input) {
                is ImageOnly -> "image/*"
                is VideoOnly -> "video/*"
                is AudioOnly -> "audio/*"
                is SingleMimeType -> input.mimeTypes[0]
                is MultipleMimeType -> null
                is ImageAndVideo -> null
            }
        }

        internal fun getVisualMimeType(input: PhotoVisualMediaRequest): String? {
            return when (val mediaType = input.mediaType) {
                is ImageOnly -> {
                    input.configModel.mimeType = "image/*"
                    "image/*"
                }

                is VideoOnly -> {
                    input.configModel.mimeType = "video/*"
                    "video/*"
                }

                is AudioOnly -> {
                    input.configModel.mimeType = "audio/*"
                    "audio/*"
                }

                is SingleMimeType -> {
                    input.configModel.mimeType = mediaType.mimeTypes[0]
                    mediaType.mimeTypes[0]
                }

                is MultipleMimeType -> {
                    input.configModel.mimeType = input.mediaType.mimeTypes.splicing(",")
                    null
                }

                is ImageAndVideo -> {
                    input.configModel.mimeType = "image/*,video/*"
                    null
                }
            }
        }


        /**
         * 宿主是否具备读取系统图库的权限（33+ 走 READ_MEDIA_*，更低版本走 READ_EXTERNAL_STORAGE）。
         * 无权限时自定义 UI 查不到任何媒体，应改用零权限的系统选择器链。
         */
        @JvmStatic
        fun hasMediaReadPermission(context: Context): Boolean {
            val pm = context.packageManager
            val pkg = context.packageName
            return if (Build.VERSION.SDK_INT >= 33) {
                pm.checkPermission("android.permission.READ_MEDIA_IMAGES", pkg) ==
                        PackageManager.PERMISSION_GRANTED ||
                        pm.checkPermission("android.permission.READ_MEDIA_VIDEO", pkg) ==
                        PackageManager.PERMISSION_GRANTED
            } else {
                pm.checkPermission(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE, pkg
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        internal fun createCustomIntent(context: Context, input: PhotoVisualMediaRequest): Intent {
            return Intent(context, PhotoPickerActivity::class.java).apply {
                putExtra(EXTRA_SELECTED_PICK_IMAGES,input.selectedUris)
                var mediaType = getVisualMimeType(input)
                if (mediaType != null) {
                    type = mediaType
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(mediaType))
                } else {
                    val mimeTypes = input.mediaType.mimeTypes
                    if (mimeTypes.size == 1) {
                        mediaType = mimeTypes[0]
                        type = mediaType
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(mediaType))
                    } else {
                        // ACTION_OPEN_DOCUMENT requires to set this parameter when launching the
                        // intent with multiple mime types
                        type = "*/*"
                        if (mimeTypes.isEmpty()) {
                            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                        } else {
                            putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
                        }
                    }
                }
                putExtra(Intent.EXTRA_INTENT, input.configModel)
            }
        }
    }

    /**
     * Represents filter input type accepted by the photo picker.
     */
    @Parcelize
    sealed class VisualMediaType(vararg val mimeTypes: String) : Parcelable

    /**
     * [VisualMediaType] object used to filter images only when using the photo picker.
     */
    @Parcelize
    object ImageOnly : VisualMediaType("image/*")

    /**
     * [VisualMediaType] object used to filter video only when using the photo picker.
     */
    @Parcelize
    object VideoOnly : VisualMediaType("video/*")

    /**
     * [VisualMediaType] object used to filter video only when using the photo picker.
     */
    @Parcelize
    object AudioOnly : VisualMediaType("video/*")

    /**
     * [VisualMediaType] object used to filter images and video when using the photo picker.
     */
    @Parcelize
    object ImageAndVideo : VisualMediaType("image/*", "video/*")

    /**
     * [VisualMediaType] class used to filter a single mime type only when using the photo
     * picker.
     */
    @Parcelize
    class SingleMimeType constructor(val v: String) : VisualMediaType(v)

    /**
     * [VisualMediaType] class used to filter a single mime type only when using the photo
     * picker.
     */
    @Parcelize
    class MultipleMimeType(vararg val mimeType: String) : VisualMediaType(*mimeType)

    @CallSuper
    override fun createIntent(context: Context, input: PhotoVisualMediaRequest): Intent {
        // Check if Photo Picker is available on the device
        return if ((input.isForceCustomUi || input.mediaType is MultipleMimeType) &&
            hasMediaReadPermission(context)
        ) {
            createCustomIntent(context, input)
        }else if (isSystemPickerAvailable()) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = getVisualMimeType(input.mediaType)
            }
        } else if (isSystemFallbackPickerAvailable(context)) {
            val fallbackPicker = checkNotNull(
                getSystemFallbackPicker(
                    context
                )
            ).activityInfo
            Intent(ActivityResultContracts.PickVisualMedia.ACTION_SYSTEM_FALLBACK_PICK_IMAGES).apply {
                setClassName(fallbackPicker.applicationInfo.packageName, fallbackPicker.name)
                type = getVisualMimeType(input.mediaType)
            }
        } else if (isGmsPickerAvailable(context)) {
            val gmsPicker = checkNotNull(getGmsPicker(context)).activityInfo
            Intent(GMS_ACTION_PICK_IMAGES).apply {
                setClassName(gmsPicker.applicationInfo.packageName, gmsPicker.name)
                type = getVisualMimeType(input.mediaType)
            }
        } else {
            // For older devices running KitKat and higher and devices running Android 12
            // and 13 without the SDK extension that includes the Photo Picker, rely on the
            // ACTION_OPEN_DOCUMENT intent
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = getVisualMimeType(input.mediaType)

                if (type == null) {
                    // ACTION_OPEN_DOCUMENT requires to set this parameter when launching the
                    // intent with multiple mime types
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                }
            }
        }
    }

    @Suppress("InvalidNullabilityOverride")
    final override fun getSynchronousResult(
        context: Context,
        input: PhotoVisualMediaRequest
    ): SynchronousResult<Uri?>? = null

    final override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return intent.takeIf { resultCode == Activity.RESULT_OK }?.run {
            // Check both the data URI and ClipData since the GMS picker
            // only returns results through getClipDataUris()
            data ?: getClipDataUris().firstOrNull()
        }
    }
}
