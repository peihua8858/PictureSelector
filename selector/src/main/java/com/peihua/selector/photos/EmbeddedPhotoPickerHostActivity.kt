package com.peihua.selector.photos

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import android.widget.photopicker.EmbeddedPhotoPickerProviderFactory
import android.widget.photopicker.EmbeddedPhotoPickerSession
import androidx.photopicker.embedded.EmbeddedPhotoPickerView
import androidx.photopicker.embedded.ExperimentalPhotoPickerApi
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.tabs.TabLayout
import com.peihua.photopicker.R
import com.peihua.selector.result.contract.PhotoVisualMedia
import com.peihua.selector.util.EmbeddedPhotoPickerCompat

/**
 * 嵌入式选择器宿主页（仅支持设备会路由到这里）。
 *
 * 外观复用原自定义网格页：半透明浮层 + 底部滑出面板 + 拖拽条 + 隐私文案，
 * 顶部为关闭 X / 返回箭头（相册子页态切换）+ 居中的 Photos/Albums
 * 胶囊 Tab（与原 PhotoPickerActivity 一致，Tab 态无标题）；底部为"查看已选 / 添加(N)"按钮条。
 * 中间是收起形态的嵌入式选框（仅网格与勾选），切 Tab 通过重建会话并淡入淡出实现。
 * "查看已选"覆盖层里点缩略图会通过 requestRevokeUriPermission 取消对应勾选。
 */
@SuppressLint("ClassVerificationFailure", "NewApi")
@OptIn(ExperimentalPhotoPickerApi::class)
class EmbeddedPhotoPickerHostActivity : AppCompatActivity() {

    private var session: EmbeddedPhotoPickerSession? = null
    private val ordered = LinkedHashMap<String, Uri>()
    private lateinit var addButton: Button
    private lateinit var bottomBar: View
    private lateinit var overlay: RecyclerView
    private lateinit var overlayAdapter: SelectedOverlayAdapter
    private lateinit var sheetBehavior: BottomSheetBehavior<*>
    private lateinit var container: FrameLayout
    private lateinit var toolbar: Toolbar
    private var pickerView: EmbeddedPhotoPickerView? = null
    private var maxItems: Int = Int.MAX_VALUE
    private var mimeTypes: List<String>? = null
    private var currentLaunchTab = EmbeddedPhotoPickerCompat.TAB_IMAGES
    // 选框服务没有内部导航回调且触摸被子 Surface 直接消费，宿主无法观测"是否进了
    // 相册子页"；Albums 页上出现勾选/取消事件是唯一的确定性证据
    private var inAlbumDetail = false
    // 上次导航键把 Albums 页复位（重建会话）的时刻：两秒内再按视为要退出整页
    private var lastNavResetAt = 0L
    // 本次会话开场的预选集合：服务会对预选 URI 回显式重放 granted 回调，
    // 只有相对基线的净增减才是用户真实操作
    private var sessionBaseline: Set<String> = emptySet()
    // 宿主"查看已选"覆盖层主动发起的取消，不算进入相册子页的信号
    private val hostRevoked = HashSet<String>()
    // 兼容运行时（鸿蒙卓易通）的选框服务可能绑得上却永远开不出会话、也不报错误：
    // 超时后直接取消返回，合约层按既有规则降级
    private val openTimeout = Runnable {
        if (!isFinishing && pickerView != null && session == null) {
            Log.e(TAG, "embedded picker session open timeout")
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.picker_activity_embedded_host)
        @Suppress("DEPRECATION")
        val preSelected = intent.getParcelableArrayListExtra<Uri>(
            PhotoVisualMedia.EXTRA_SELECTED_PICK_IMAGES
        ) ?: arrayListOf()
        maxItems = intent.getIntExtra(EXTRA_MAX_ITEMS, Int.MAX_VALUE)
        mimeTypes = intent.getStringArrayExtra(EXTRA_MIME_TYPES)?.toList()

        ordered.clear()
        preSelected.forEach { ordered[it.toString()] = it }

        val sheet = findViewById<View>(R.id.bottom_sheet)
        sheetBehavior = BottomSheetBehavior.from(sheet)
        sheetBehavior.skipCollapsed = true
        sheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
        // 选框网格画在子 Surface 里，竖向手势不参与嵌套滚动；
        // 面板若可拖拽会抢走手势：下滑拖走整页、上滑与网格滚动互相打架
        sheetBehavior.isDraggable = false
        sheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_HIDDEN) finish()
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
        })
        val cornerRadius =
            resources.getDimensionPixelSize(R.dimen.picker_top_corner_radius).toFloat()
        sheet.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, (view.height + cornerRadius).toInt(), cornerRadius)
            }
        }
        // targetSdk 35+ 强制 edge-to-edge：面板铺满时给状态栏/导航条垫安全区内边距
        ViewCompat.setOnApplyWindowInsetsListener(sheet) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        toolbar = findViewById(R.id.toolbar)
        // 原页 Tab 态不显示标题（PhotoPickerActivity.updateCommonLayouts 传空串）
        toolbar.title = ""
        toolbar.setNavigationOnClickListener { onNavigateUpRequested() }
        updateNavIcon()

        val tabLayout = findViewById<TabLayout>(R.id.tab_layout)
        // 拖拽条本体可点区很小，连面板空白区一起支持下拉关闭；
        // 网格/按钮等子级会先消费事件，不受影响
        attachDragToClose(findViewById(R.id.drag_bar), findViewById(R.id.privacy_text), toolbar, sheet)
        tabLayout.addTab(tabLayout.newTab().setText(R.string.picker_photos))
        tabLayout.addTab(tabLayout.newTab().setText(R.string.picker_albums))
        // 暂时隐藏 Tab 入口，只保留 Photos 网格：选框内部的相册导航对宿主不可观测，
        // 无返回回调、触摸也不经过宿主，"进子页变箭头/无选择返回/切 Tab 状态保留"
        // 都无法可靠实现；Photos 单网格下勾选回显与关闭路径全部确定。
        // 恢复相册入口时删除此行即可
//        tabLayout.visibility = View.GONE
        tabLayout.setSelectedTabIndicator(R.drawable.picker_tab_indicator)
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                switchTab(if (tab.position == 1) {
                    EmbeddedPhotoPickerCompat.TAB_ALBUMS
                } else {
                    EmbeddedPhotoPickerCompat.TAB_IMAGES
                })
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) {
                // 选框内部进了相册子页后没有返回入口，再点一次 Albums 复位到相册列表
                if (tab.position == 1) {
                    inAlbumDetail = false
                    lastNavResetAt = SystemClock.uptimeMillis()
                    updateNavIcon()
                    restartWithTab(EmbeddedPhotoPickerCompat.TAB_ALBUMS)
                }
            }
        })

        // 选框子 Surface 的内部导航（相册→子页）对宿主不可见，也无返回入口：
        // 导航键（箭头/返回键）统一语义——覆盖层收起 > 相册子页回列表 > 整页退出
        onBackPressedDispatcher.addCallback(this) {
            onNavigateUpRequested()
        }

        addButton = findViewById(R.id.button_add)
        addButton.setOnClickListener { finishWithResult() }
        bottomBar = findViewById(R.id.picker_bottom_bar)
        overlay = findViewById(R.id.selected_overlay)
        overlay.layoutManager = GridLayoutManager(this, OVERLAY_SPAN_COUNT)
        overlayAdapter = SelectedOverlayAdapter()
        overlay.adapter = overlayAdapter
        findViewById<Button>(R.id.button_view_selected).setOnClickListener {
            overlay.visibility = if (overlay.visibility == View.VISIBLE) {
                View.GONE
            } else {
                overlayAdapter.refresh()
                View.VISIBLE
            }
        }
        updateSelectionUi()

        container = findViewById(R.id.embedded_container)
        openPickerView(currentLaunchTab)
    }

    /** Albums 页出现相对会话基线的净选择事件 ⇒ 必在相册子页（根页无可选条目），X 换成返回箭头。 */
    private fun markAlbumDetailFromSelection(uris: List<Uri>, granted: Boolean) {
        if (currentLaunchTab != EmbeddedPhotoPickerCompat.TAB_ALBUMS || inAlbumDetail) return
        val baseline = sessionBaseline
        val userEvent = if (granted) {
            uris.any { it.toString() !in baseline }
        } else {
            uris.any { it.toString() in baseline && it.toString() !in hostRevoked }
        }
        if (userEvent) {
            inAlbumDetail = true
            updateNavIcon()
        }
    }

    /**
     * 导航键统一处理：先收"查看已选"覆盖层；Photos 页收起面板退出整页。
     *
     * Albums 页上选框内部导航（点相册进子页）不可观测——触摸被子 Surface 直接消费，
     * 宿主连 DOWN 都收不到，只能靠勾选事件确认子页。无勾选证据时无法区分
     * "相册子页 / 相册列表根页"，一律先按"返回相册列表"处理（重建会话复位：
     * 子页场景即回到上级，根页场景表现为一次重载）；[NAV_RESET_EXIT_MS] 内
     * 再按一次视为要退出整页。
     */
    private fun onNavigateUpRequested() {
        if (overlay.visibility == View.VISIBLE) {
            overlay.visibility = View.GONE
        } else if (currentLaunchTab == EmbeddedPhotoPickerCompat.TAB_ALBUMS &&
            (inAlbumDetail || SystemClock.uptimeMillis() - lastNavResetAt > NAV_RESET_EXIT_MS)
        ) {
            inAlbumDetail = false
            updateNavIcon()
            lastNavResetAt = SystemClock.uptimeMillis()
            restartWithTab(EmbeddedPhotoPickerCompat.TAB_ALBUMS)
        } else {
            sheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }
    }

    private fun updateNavIcon() {
        // 无法观测选框内部导航：进入相册子页但还没勾选任何图片时图标仍是 X，
        // 但按键行为不受影响（仍是"先返回相册列表"，见 onNavigateUpRequested）
        toolbar.setNavigationIcon(
           /* if (inAlbumDetail) */R.drawable.picker_ic_arrow_back/* else R.drawable.picker_ic_close*/
        )
    }

    /** 选框会话没有运行时切 Tab 的通道，只能带新 FeatureInfo 重建会话，用淡变掩盖重载。 */
    private fun switchTab(tab: Int) {
        if (tab == currentLaunchTab) return
        currentLaunchTab = tab
        lastNavResetAt = 0L
        inAlbumDetail = false
        updateNavIcon()
        restartWithTab(tab)
    }

    private fun restartWithTab(tab: Int) {
        container.animate().cancel()
        container.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
            openPickerView(tab)
        }.start()
    }

    private fun openPickerView(launchTab: Int) {
        // 只移除旧 View：其 onDetachedFromWindow 会自行关闭旧会话。
        // 若抢先 session.close()，服务侧随后投递给旧会话的回调会撞上
        // "session already closed" 异常并经监听器冒泡，误杀新会话。
        pickerView?.let { container.removeView(it) }
        pickerView = null
        session = null

        val view = EmbeddedPhotoPickerView(this)
        container.addView(
            view,
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        pickerView = view
        sessionBaseline = ordered.keys.toSet()
        hostRevoked.clear()
        view.addEmbeddedPhotoPickerStateChangeListener(
            object : EmbeddedPhotoPickerView.EmbeddedPhotoPickerStateChangeListener {
                // 旧会话销毁过程中的杂散回调（含关闭竞态异常）一律忽略
                private fun stale() = pickerView !== view

                override fun onSessionOpened(opened: EmbeddedPhotoPickerSession) {
                    if (stale()) return
                    session = opened
                    Log.d(TAG, "embedded picker session opened")
                    container.removeCallbacks(openTimeout)
                    container.animate().cancel()
                    container.animate().alpha(1f).setDuration(FADE_MS).start()
                }

                override fun onSessionError(error: Throwable) {
                    if (stale()) return
                    container.removeCallbacks(openTimeout)
                    Log.e(TAG, "embedded picker session error", error)
                    setResult(RESULT_CANCELED)
                    finish()
                }

                override fun onUriPermissionGranted(uris: List<Uri>) {
                    if (stale()) return
                    markAlbumDetailFromSelection(uris, granted = true)
                    uris.forEach { ordered[it.toString()] = it }
                    updateSelectionUi()
                }

                override fun onUriPermissionRevoked(uris: List<Uri>) {
                    if (stale()) return
                    markAlbumDetailFromSelection(uris, granted = false)
                    uris.forEach { ordered.remove(it.toString()) }
                    updateSelectionUi()
                }

                override fun onSelectionComplete() {
                    if (stale()) return
                    finishWithResult()
                }
            }
        )
        view.setProvider(EmbeddedPhotoPickerProviderFactory.create(this))
        view.setEmbeddedPhotoPickerFeatureInfo(buildFeatureInfo(launchTab))
        container.removeCallbacks(openTimeout)
        container.postDelayed(openTimeout, SESSION_TIMEOUT_MS)
    }

    /**
     * 顶部手势区的自绘下拉关闭。面板本体必须保持 isDraggable=false
     * （选框画在子 Surface，若可拖会抢走网格滚动的手势），
     * 这里用 translationY 模拟拖拽，松行程超过阈值即滑出关闭。
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragToClose(vararg views: View) {
        val sheet = findViewById<View>(R.id.bottom_sheet)
        val slop = dp(4f).toFloat()
        var downY = 0f
        var dragging = false
        val listener = View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    dragging = false
                    // 必须捕获 DOWN，否则收不到后续 MOVE；
                    // Toolbar 的子级（X/Tab）会先消费，点击不受影响
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (!dragging && dy > slop) dragging = true
                    if (dragging) {
                        sheet.translationY = dy.coerceAtLeast(0f)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        dragging = false
                        if (sheet.translationY > sheet.height * CLOSE_DRAG_RATIO) {
                            sheet.animate().translationY(sheet.height.toFloat())
                                .setDuration(CLOSE_ANIM_MS)
                                .withEndAction { finish() }
                                .start()
                        } else {
                            sheet.animate().translationY(0f).setDuration(CLOSE_ANIM_MS).start()
                        }
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        sheet.animate().translationY(0f).setDuration(CLOSE_ANIM_MS).start()
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
        views.forEach { it.setOnTouchListener(listener) }
    }

    private fun buildFeatureInfo(
        launchTab: Int
    ): EmbeddedPhotoPickerFeatureInfo {
        val mimes = mimeTypes
        return EmbeddedPhotoPickerFeatureInfo.Builder()
            .setMaxSelectionLimit(maxItems)
            .setOrderedSelection(true)
            // 以当前净选集做预选，保证切 Tab 重建后勾选回显连续
            .setPreSelectedUris(ordered.values.toList())
            // 收起形态：只出网格与勾选，顶部栏与底部按钮条由本页自绘；
            // 兼容运行时缺该 API 时反射跳过，选框以展开形态拉起（自带顶栏）
            .apply {
                EmbeddedPhotoPickerCompat.setLaunchedInExpandedState(this, false)
                if (!mimes.isNullOrEmpty()) setMimeTypes(mimes)
                // 收起态网格默认不滚动，须显式打开选框服务的滚动开关
                EmbeddedPhotoPickerCompat.enableCollapsedModeScrolling(this)
                // 指定初始网格（图片/相册），旧版选框服务无此 API 时静默忽略
                EmbeddedPhotoPickerCompat.setLaunchTab(this, launchTab)
            }
            .build()
    }

    private fun updateSelectionUi() {
        val count = ordered.size
        bottomBar.visibility = if (count > 0) View.VISIBLE else View.GONE
        addButton.text = if (count > 0) {
            getString(R.string.picker_add_button_multi_select, count)
        } else {
            getString(R.string.picker_add)
        }
    }

    private fun revokeSelection(uri: Uri) {
        hostRevoked.add(uri.toString())
        try {
            // 通知选框取消勾选，会回调 onUriPermissionRevoked 完成本地移除
            session?.requestRevokeUriPermission(listOf(uri))
        } catch (_: Throwable) {
        }
        ordered.remove(uri.toString())
        updateSelectionUi()
        overlayAdapter.refresh()
        if (ordered.isEmpty()) overlay.visibility = View.GONE
    }

    private fun finishWithResult() {
        if (isFinishing) return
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
        sheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        finish()
    }

    override fun onDestroy() {
        if (::container.isInitialized) {
            container.removeCallbacks(openTimeout)
        }
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
        pickerView = null
        super.onDestroy()
    }

    private inner class SelectedOverlayAdapter :
        RecyclerView.Adapter<SelectedOverlayAdapter.ImageHolder>() {

        private var items: List<Uri> = emptyList()

        fun refresh() {
            items = ordered.values.toList()
            notifyDataSetChanged()
        }

        inner class ImageHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ImageHolder {
            val size = parent.width / OVERLAY_SPAN_COUNT - dp(4f)
            val image = ImageView(this@EmbeddedPhotoPickerHostActivity).apply {
                layoutParams = RecyclerView.LayoutParams(size, size).apply {
                    val m = dp(2f)
                    setMargins(m, m, m, m)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            return ImageHolder(image)
        }

        override fun onBindViewHolder(holder: ImageHolder, position: Int) {
            val uri = items[position]
            Glide.with(holder.image).load(uri).centerCrop().into(holder.image)
            holder.image.setOnClickListener { revokeSelection(uri) }
        }

        override fun getItemCount(): Int = items.size
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics
    ).toInt()

    companion object {
        private const val TAG = "EmbeddedPickerHost"
        private const val OVERLAY_SPAN_COUNT = 3
        private const val FADE_MS = 140L
        private const val CLOSE_DRAG_RATIO = 0.25f
        private const val CLOSE_ANIM_MS = 200L
        private const val NAV_RESET_EXIT_MS = 2000L
        private const val SESSION_TIMEOUT_MS = 8000L
        const val EXTRA_MAX_ITEMS = "com.peihua.selector.extra.EMBEDDED_MAX_ITEMS"
        const val EXTRA_MIME_TYPES = "com.peihua.selector.extra.EMBEDDED_MIME_TYPES"
    }
}
