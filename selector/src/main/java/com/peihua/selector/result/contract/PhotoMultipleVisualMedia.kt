package com.peihua.selector.result.contract

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.Companion.EXTRA_SYSTEM_FALLBACK_PICK_IMAGES_MAX
import androidx.annotation.CallSuper
import com.peihua.selector.data.Selection
import com.peihua.selector.photos.EmbeddedPhotoPickerHostActivity
import com.peihua.selector.result.PhotoVisualMediaRequest
import com.peihua.selector.result.contract.PhotoVisualMedia.Companion.getVisualMimeType
import com.peihua.selector.result.contract.PhotoVisualMedia.Companion.hasMediaReadPermission
import com.peihua.selector.result.contract.PhotoVisualMedia.Companion.isGmsPickerAvailable
import com.peihua.selector.result.contract.PhotoVisualMedia.Companion.isPickerPreSelectionSupported
import com.peihua.selector.result.contract.PhotoVisualMedia.Companion.isSystemFallbackPickerAvailable
import com.peihua.selector.result.contract.PhotoVisualMedia.Companion.isSystemPickerAvailable
import com.peihua.selector.selection.SelectedMediaStore
import com.peihua.selector.util.EmbeddedPhotoPickerCompat
import com.peihua.selector.util.getClipDataUris

/**
 * 多选合约：对宿主统一返回"最终完整、去重、不超限"的选择集合。
 *
 * 一档（嵌入式可选设备）拉起带勾选回显的宿主 Activity，其返回即净完整集合，直接透传；
 * 二档（API 36+ 或 R Extensions >= 15 的系统选择器）传 [MediaStore.EXTRA_PICKER_PRE_SELECTION_URIS]
 * 预选回显，选择器返回最终完整集合，整体替换；其余设备拉起系统选择器（每次无状态），
 * 按剩余名额收紧其上限，返回后在库内与 [PhotoVisualMediaRequest.selectedUris] 去重合并。
 * 名额用尽时任何模式都同步返回不弹窗（autoMerge 开返回原集合，关返回空集合）。
 *
 * @param autoMerge 关闭后行为退回旧版：直接返回本轮选择结果，由宿主自行合并。
 */
class PhotoMultipleVisualMedia(
    private val maxItems: Int = getMaxItems(),
    private val autoMerge: Boolean = true
) : ActivityResultContract<PhotoVisualMediaRequest, List<@JvmSuppressWildcards Uri>>() {

    init {
        require(maxItems > 1) { "Max items must be higher than 1" }
    }

    private var previousSelection: List<Uri> = emptyList()
    private var appliedTotal: Int = maxItems
    // 本轮是否给系统选择器传了预选 URI：此时返回的是最终完整选择集（含取消勾选），须整体替换
    private var preSelectionApplied = false
    // 自定义视图页同样恢复勾选并返回最终完整集合（仅 clipData 通道），须整体替换
    private var customUiApplied = false

    /**
     * 本轮合并诊断（回调内、本次 launch 后读取有效；取消/非法结果时为 null）。
     * 33 等系统选择器看不到已有选择，重复再选会占名额但净增 0，
     * 宿主用 [duplicatesDropped] 明确提示，避免"名额用满却没选满"的困惑。
     */
    data class MergeReport(
        val finalCount: Int,
        val duplicatesDropped: Int,
        val evicted: Int,
        val remainingSlots: Int
    )

    var lastMergeReport: MergeReport? = null
        private set

    private fun reportOf(finalCount: Int, duplicates: Int, evicted: Int) =
        MergeReport(
            finalCount = finalCount,
            duplicatesDropped = duplicates,
            evicted = evicted,
            remainingSlots = (appliedTotal - finalCount).coerceAtLeast(0)
        )

    private fun resolveTotal(input: PhotoVisualMediaRequest): Int {
        var total = input.maxItems
        if (total <= 0) total = maxItems
        require(total > 0) { "Max items must be higher than 0" }
        return total
    }

    @CallSuper
    @SuppressLint("NewApi", "ClassVerificationFailure")
    override fun createIntent(context: Context, input: PhotoVisualMediaRequest): Intent {
        val total = resolveTotal(input)
        appliedTotal = total
        previousSelection = input.selectedUris.toList()
        preSelectionApplied = false
        customUiApplied = false
        // 非嵌入式选择器看不到已有选择，用剩余名额做硬约束；嵌入式按总数（含预选）
        val remaining = (total - previousSelection.size).coerceAtLeast(1)

        return if (input.isForceCustomUi && hasMediaReadPermission(context)) {
            customUiApplied = true
            PhotoVisualMedia.createCustomIntent(context, input).apply {
                // 自定义页恢复勾选且旧项计入上限，这里传总数而非剩余名额；
                // 上限须 >1，为 1 时保持自定义页默认单选
                if (total > 1) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, total)
            }
        } else if (EmbeddedPhotoPickerCompat.isAvailable()) {
            // 一档：嵌入式选择器，支持 setPreSelectedUris 勾选回显
            Intent(context, EmbeddedPhotoPickerHostActivity::class.java).apply {
                putExtra(EmbeddedPhotoPickerHostActivity.EXTRA_MAX_ITEMS, total)
                putExtra(
                    PhotoVisualMedia.EXTRA_SELECTED_PICK_IMAGES,
                    input.selectedUris
                )
                val mimeTypes = input.mediaType.mimeTypes
                if (mimeTypes.isNotEmpty()) {
                    putExtra(
                        EmbeddedPhotoPickerHostActivity.EXTRA_MIME_TYPES,
                        mimeTypes
                    )
                }
            }
        } else if (isSystemPickerAvailable()) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = getVisualMimeType(input.mediaType)
                require(total <= MediaStore.getPickImagesMaxLimit()) {
                    "Max items must be less or equals MediaStore.getPickImagesMaxLimit()"
                }
                // 多选下限是 2：传 1 会被选择器判非法参数并立即空结果返回；
                // 只剩 1 个名额时不传上限，让选择器以默认的单选模式拉起
                if (remaining > 1) {
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, remaining)
                }
                // 预选回显（API 36+ 或 R Extensions >= 15）：把既有选择以勾选态带入选择器，
                // 名额按总数收紧（预选计入上限，须 > 预选数）；不支持或单选模式时退回合并方案
                if (remaining > 1 && previousSelection.isNotEmpty() &&
                    isPickerPreSelectionSupported()
                ) {
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, total)
                    putParcelableArrayListExtra(
                        MediaStore.EXTRA_PICKER_PRE_SELECTION_URIS,
                        ArrayList(previousSelection)
                    )
                    preSelectionApplied = true
                }
            }
        } else if (isSystemFallbackPickerAvailable(context)) {
            val fallbackPicker = checkNotNull(PhotoVisualMedia.getSystemFallbackPicker(context)).activityInfo
            Intent(PickVisualMedia.ACTION_SYSTEM_FALLBACK_PICK_IMAGES).apply {
                setClassName(fallbackPicker.applicationInfo.packageName, fallbackPicker.name)
                type = getVisualMimeType(input.mediaType)
                if (remaining > 1) {
                    putExtra(EXTRA_SYSTEM_FALLBACK_PICK_IMAGES_MAX, remaining)
                }
            }
        } else if (isGmsPickerAvailable(context)) {
            val gmsPicker = checkNotNull(PhotoVisualMedia.getGmsPicker(context)).activityInfo
            Intent(PhotoVisualMedia.GMS_ACTION_PICK_IMAGES).apply {
                setClassName(gmsPicker.applicationInfo.packageName, gmsPicker.name)
                if (remaining > 1) {
                    putExtra(PhotoVisualMedia.GMS_EXTRA_PICK_IMAGES_MAX, remaining)
                }
            }
        } else {
            // For older devices running KitKat and higher and devices running Android 12
            // and 13 without the SDK extension that includes the Photo Picker, rely on the
            // ACTION_OPEN_DOCUMENT intent
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                // 与 Jetpack OpenMultipleDocuments 对齐：缺少 OPENABLE 类别时，
                // 个别 OEM 文件应用会解析到不支持多选的入口
                addCategory(Intent.CATEGORY_OPENABLE)
                type = getVisualMimeType(input.mediaType)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)

                if (type == null) {
                    // ACTION_OPEN_DOCUMENT requires to set this parameter when launching the
                    // intent to launch with multiple mime types
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                }
            }
        }
    }

    @Suppress("InvalidNullabilityOverride")
    override fun getSynchronousResult(
        context: Context,
        input: PhotoVisualMediaRequest
    ): SynchronousResult<List<@JvmSuppressWildcards Uri>>? {
        val total = resolveTotal(input)
        appliedTotal = total
        previousSelection = input.selectedUris.toList()
        return if (previousSelection.size >= total) {
            // 名额已满（remaining=0）：任何模式都不拉起选择器。
            // autoMerge 开：同步返回既有完整集合；关：本轮无可选空间，返回空集合。
            lastMergeReport =
                if (autoMerge) MergeReport(previousSelection.size, 0, 0, 0) else null
            SynchronousResult(if (autoMerge) previousSelection else emptyList())
        } else {
            null
        }
    }

    final override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) {
            lastMergeReport = null
            return emptyList()
        }
        @Suppress("DEPRECATION")
        val fullSelection = intent.getParcelableArrayListExtra<Uri>(
            PhotoVisualMedia.EXTRA_SELECTED_PICK_IMAGES
        )
        if (fullSelection != null) {
            // 一档嵌入式宿主页返回的就是最终完整集合，透传（选框自带勾选回显，无重复占用问题）
            lastMergeReport = reportOf(fullSelection.size, 0, 0)
            return fullSelection
        }
        val picked = intent.getClipDataUris()
        if (!autoMerge) {
            lastMergeReport = null
            return picked
        }
        if (preSelectionApplied || customUiApplied) {
            // 预选模式/自定义视图页返回的是最终完整选择集（含用户取消勾选的预选项），
            // 整体替换而非增量合并，否则被取消的项会残留在结果里
            val store = SelectedMediaStore(appliedTotal)
            store.replaceAll(picked)
            lastMergeReport = reportOf(store.size, 0, 0)
            return store.uris
        }
        if (previousSelection.isEmpty()) {
            lastMergeReport = reportOf(picked.size, 0, 0)
            return picked
        }
        val store = SelectedMediaStore(appliedTotal)
        store.replaceAll(previousSelection)
        val result = store.merge(picked)
        lastMergeReport = reportOf(
            finalCount = result.merged.size,
            duplicates = picked.size - result.added.size,
            evicted = result.evicted.size
        )
        return result.merged
    }

    internal companion object {
        /**
         * The system photo picker has a maximum limit of selectable items returned by
         * [MediaStore.getPickImagesMaxLimit()]
         * On devices supporting picker provided via [ACTION_SYSTEM_FALLBACK_PICK_IMAGES],
         * the limit may be ignored if it's higher than the allowed limit.
         * On devices not supporting the photo picker, the limit is ignored.
         *
         * @see MediaStore.EXTRA_PICK_IMAGES_MAX
         */
        @SuppressLint("NewApi", "ClassVerificationFailure")
        internal fun getMaxItems() = if (isSystemPickerAvailable()) {
            MediaStore.getPickImagesMaxLimit()
        } else {
            Selection.PICK_IMAGES_MAX_LIMIT
        }
    }
}