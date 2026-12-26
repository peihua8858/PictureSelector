package com.peihua.selector.selection

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 无权限场景下的"已选媒体"累加合并存储。
 * 系统选择器每次返回的都是当次新选，这里负责与既有选择按 URI 去重合并、
 * 封顶 maxItems（超出从最早一项开始淘汰）并尽量释放被淘汰 URI 的读权限。
 */
class SelectedMediaStore(private val maxItems: Int) {

    data class MergeResult(
        val merged: List<Uri>,
        val added: List<Uri>,
        val evicted: List<Uri>
    )

    private val map = LinkedHashMap<String, Uri>()

    val uris: List<Uri> get() = map.values.toList()

    val size: Int get() = map.size

    fun contains(uri: Uri): Boolean = map.containsKey(uri.toString())

    /** 嵌入式选择器返回的就是最终完整选择，直接整体替换 */
    fun replaceAll(newUris: List<Uri>) {
        map.clear()
        newUris.take(maxItems).forEach { map[it.toString()] = it }
    }

    fun merge(newUris: List<Uri>): MergeResult {
        val added = ArrayList<Uri>()
        for (uri in newUris) {
            val key = uri.toString()
            if (!map.containsKey(key)) {
                added.add(uri)
            }
            map[key] = uri
        }
        val evicted = if (map.size <= maxItems) {
            emptyList()
        } else {
            map.values.take(map.size - maxItems).toList()
        }
        evicted.forEach { map.remove(it.toString()) }
        return MergeResult(uris, added, evicted)
    }

    fun remove(uri: Uri): Boolean = map.remove(uri.toString()) != null

    fun clear() = map.clear()

    companion object {
        /**
         * 系统选择器返回的 URI 多数只有会话级临时授权，releasePersistableUriPermission
         * 对非持久授权会抛异常，这里静默处理。
         */
        @JvmStatic
        fun releaseReadPermissions(context: Context, uris: List<Uri>) {
            uris.forEach {
                try {
                    context.contentResolver.releasePersistableUriPermission(
                        it, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }
}
