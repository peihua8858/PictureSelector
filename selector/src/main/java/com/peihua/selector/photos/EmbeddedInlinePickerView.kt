package com.peihua.selector.photos

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.AttributeSet
import android.widget.FrameLayout
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import android.widget.photopicker.EmbeddedPhotoPickerProviderFactory
import android.widget.photopicker.EmbeddedPhotoPickerSession
import androidx.photopicker.embedded.EmbeddedPhotoPickerView
import androidx.photopicker.embedded.ExperimentalPhotoPickerApi
import com.peihua.selector.data.Selection
import com.peihua.selector.util.EmbeddedPhotoPickerCompat

/**
 * 嵌入式图片选择器的 inline View（仅一档设备有效）。
 *
 * 直接嵌进宿主布局使用，选择过程不跳新页面；勾选变化以"预选 - 取消勾选 + 新勾选"
 * 的净完整集合实时回调。设备不支持或会话失败时回调 [OnSelectionListener.onUnavailable]，
 * 宿主应回退到 PhotoMultipleVisualMedia 的整页选择器路线。
 *
 * View 从窗口分离时会释放底层会话资源；重新挂载后需再次调用 [start]。
 */
@SuppressLint("ClassVerificationFailure", "NewApi")
@OptIn(ExperimentalPhotoPickerApi::class)
class EmbeddedInlinePickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface OnSelectionListener {
        /** 勾选集每次变化时回调净完整集合（按选择顺序）。 */
        fun onSelectionChanged(selection: List<Uri>) = Unit

        /** 用户在选框内点击完成后回调净完整集合，随后会话自动释放。 */
        fun onSelectionComplete(selection: List<Uri>)

        /** 设备不支持、会话创建失败或中途出错；宿主应回退整页选择器路线。 */
        fun onUnavailable(reason: String, error: Throwable? = null) = Unit
    }

    private var listener: OnSelectionListener? = null
    private var pickerView: EmbeddedPhotoPickerView? = null
    private var session: EmbeddedPhotoPickerSession? = null
    private val ordered = LinkedHashMap<String, Uri>()
    private var lastMaxItems: Int = Selection.PICK_IMAGES_MAX_LIMIT
    private var lastMimeTypes: List<String>? = null
    private var lastExpanded: Boolean = false
    private val defaultHeightPx =
        (DEFAULT_INLINE_HEIGHT_DP * resources.displayMetrics.density).toInt()

    /**
     * 拉起/重建内联选框。重复调用会先释放上一轮会话。
     *
     * @param maxItems 总名额上限（含 [preSelected]）
     * @param preSelected 宿主已积累的选图，选框内会带回勾选状态
     * @param mimeTypes 限定的媒体类型，null 或空表示不限制
     * @param expanded true 时以展开态拉起（选框自带标题栏与添加按钮）；
     *   默认收起态，仅网格 + 勾选，标题与确认动作由宿主自己的 UI 承担
     */
    fun start(
        maxItems: Int = Selection.PICK_IMAGES_MAX_LIMIT,
        preSelected: List<Uri> = emptyList(),
        mimeTypes: List<String>? = null,
        expanded: Boolean = false,
        listener: OnSelectionListener
    ) {
        release()
        this.listener = listener
        lastMaxItems = maxItems
        lastMimeTypes = mimeTypes
        lastExpanded = expanded
        if (!EmbeddedPhotoPickerCompat.isAvailable()) {
            visibility = GONE
            post {
                listener.onUnavailable("device not support embedded photo picker")
            }
            return
        }
        visibility = VISIBLE
        ordered.clear()
        preSelected.forEach { ordered[it.toString()] = it }

        val featureInfo = EmbeddedPhotoPickerFeatureInfo.Builder()
            .setMaxSelectionLimit(maxItems)
            .setOrderedSelection(true)
            .setPreSelectedUris(preSelected)
            .apply {
                // 兼容运行时（鸿蒙卓易通等）旧版选框框架无此方法，直调会 NoSuchMethodError
                EmbeddedPhotoPickerCompat.setLaunchedInExpandedState(this, expanded)
                if (!mimeTypes.isNullOrEmpty()) setMimeTypes(mimeTypes)
                // 收起态网格默认不滚动，须显式打开选框服务的滚动开关
                EmbeddedPhotoPickerCompat.enableCollapsedModeScrolling(this)
            }
            .build()

        val view = EmbeddedPhotoPickerView(context)
        addView(view, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        view.addEmbeddedPhotoPickerStateChangeListener(
            object : EmbeddedPhotoPickerView.EmbeddedPhotoPickerStateChangeListener {
                override fun onSessionOpened(opened: EmbeddedPhotoPickerSession) {
                    session = opened
                }

                override fun onSessionError(error: Throwable) {
                    post {
                        visibility = GONE
                        listener.onUnavailable("embedded picker session error", error)
                    }
                }

                override fun onUriPermissionGranted(uris: List<Uri>) {
                    uris.forEach { ordered[it.toString()] = it }
                    notifyChanged()
                }

                override fun onUriPermissionRevoked(uris: List<Uri>) {
                    uris.forEach { ordered.remove(it.toString()) }
                    notifyChanged()
                }

                override fun onSelectionComplete() {
                    val result = currentSelection()
                    closeSession()
                    post { listener?.onSelectionComplete(result) }
                }
            }
        )
        view.setProvider(EmbeddedPhotoPickerProviderFactory.create(context))
        view.setEmbeddedPhotoPickerFeatureInfo(featureInfo)
        pickerView = view
    }

    /** 当前净完整集合（预选 - 取消勾选 + 新勾选），按选择顺序。 */
    fun currentSelection(): List<Uri> = ordered.values.toList()

    /**
     * 宿主在选框外部删除/改动选图后回放勾选状态：选框内状态无法就地修改，
     * 以"关旧会话、按新预集合重开"实现，需先调用过 [start]。
     */
    fun updatePreSelected(preSelected: List<Uri>) {
        val current = listener ?: return
        start(lastMaxItems, preSelected, lastMimeTypes, lastExpanded, current)
    }

    /** 释放会话并从布局移除选框，回调随之失效。 */
    fun release() {
        closeSession()
        pickerView?.let { removeView(it) }
        pickerView = null
        listener = null
    }

    private fun closeSession() {
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
    }

    private fun notifyChanged() {
        val snapshot = currentSelection()
        post { listener?.onSelectionChanged(snapshot) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // 内部 SurfaceView 不上报期望高度，wrap_content 会量成 0，给兜底高度
        if (measuredHeight == 0 && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
            super.onMeasure(
                widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(defaultHeightPx, MeasureSpec.EXACTLY)
            )
        }
    }

    override fun onDetachedFromWindow() {
        closeSession()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val DEFAULT_INLINE_HEIGHT_DP = 400f
    }
}
