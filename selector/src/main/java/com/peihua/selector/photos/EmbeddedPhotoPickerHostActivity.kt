package com.peihua.selector.photos

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.FrameLayout
import androidx.photopicker.embedded.EmbeddedPhotoPickerView
import androidx.photopicker.embedded.ExperimentalPhotoPickerApi
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import android.widget.photopicker.EmbeddedPhotoPickerProviderFactory
import android.widget.photopicker.EmbeddedPhotoPickerSession
import com.peihua.selector.result.contract.PhotoVisualMedia

/**
 * 嵌入式选择器宿主页（仅支持设备会路由到这里）：
 * 全屏承载 EmbeddedPhotoPickerView，把已选 URI 交给 setPreSelectedUris 实现勾选回显，
 * 选择完成后按"预选 - 取消勾选 + 新勾选"的净结果返回完整列表。
 */
@SuppressLint("ClassVerificationFailure", "NewApi")
@OptIn(ExperimentalPhotoPickerApi::class)
class EmbeddedPhotoPickerHostActivity : Activity() {

    private var session: EmbeddedPhotoPickerSession? = null
    private val ordered = LinkedHashMap<String, Uri>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val preSelected = intent.getParcelableArrayListExtra<Uri>(
            PhotoVisualMedia.EXTRA_SELECTED_PICK_IMAGES
        ) ?: arrayListOf()
        val maxItems = intent.getIntExtra(EXTRA_MAX_ITEMS, Int.MAX_VALUE)
        val mimeTypes = intent.getStringArrayExtra(EXTRA_MIME_TYPES)?.toList()

        ordered.clear()
        preSelected.forEach { ordered[it.toString()] = it }

        val featureInfo = EmbeddedPhotoPickerFeatureInfo.Builder()
            .setMaxSelectionLimit(maxItems)
            .setOrderedSelection(true)
            .setPreSelectedUris(preSelected)
            .apply {
                if (!mimeTypes.isNullOrEmpty()) setMimeTypes(mimeTypes)
            }
            .build()

        val pickerView = EmbeddedPhotoPickerView(this)
        setContentView(FrameLayout(this).apply { addView(pickerView) })
        pickerView.addEmbeddedPhotoPickerStateChangeListener(
            object : EmbeddedPhotoPickerView.EmbeddedPhotoPickerStateChangeListener {
                override fun onSessionOpened(opened: EmbeddedPhotoPickerSession) {
                    session = opened
                }

                override fun onSessionError(error: Throwable) {
                    Log.e(TAG, "embedded picker session error", error)
                    setResult(RESULT_CANCELED)
                    finish()
                }

                override fun onUriPermissionGranted(uris: List<Uri>) {
                    uris.forEach { ordered[it.toString()] = it }
                }

                override fun onUriPermissionRevoked(uris: List<Uri>) {
                    uris.forEach { ordered.remove(it.toString()) }
                }

                override fun onSelectionComplete() {
                    finishWithResult()
                }
            }
        )
        pickerView.setProvider(EmbeddedPhotoPickerProviderFactory.create(this))
        pickerView.setEmbeddedPhotoPickerFeatureInfo(featureInfo)
    }

    private fun finishWithResult() {
        val result = ordered.values.toList()
        val data = Intent().apply {
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            putParcelableArrayListExtra(
                PhotoVisualMedia.EXTRA_SELECTED_PICK_IMAGES, ArrayList(result)
            )
            if (result.isNotEmpty()) {
                data = result.first()
            }
        }
        setResult(RESULT_OK, data)
        finish()
    }

    override fun onDestroy() {
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EmbeddedPickerHost"
        const val EXTRA_MAX_ITEMS = "com.peihua.selector.extra.EMBEDDED_MAX_ITEMS"
        const val EXTRA_MIME_TYPES = "com.peihua.selector.extra.EMBEDDED_MIME_TYPES"
    }
}
