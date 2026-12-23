package com.example.resourcesearch

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoSyncService : AccessibilityService() {

    companion object {
        @Volatile
        var enabled: Boolean = false

        @Volatile
        var lastAction: String = ""
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!enabled || event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        val root = rootInActiveWindow ?: return
        val targets = listOf("加入书架", "加入收藏", "收藏", "追番", "订阅", "想看", "加入书单")
        val node = findClickableByText(root, targets)
        if (node != null) {
            val clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked && node.parent != null) {
                node.parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            lastAction = "已尝试点击：${node.text ?: targets.first()} @ $pkg"
            enabled = false
        }
    }

    private fun findClickableByText(node: AccessibilityNodeInfo, targets: List<String>): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.trim() ?: node.contentDescription?.toString()?.trim()
        if (!text.isNullOrBlank() && targets.any { text.contains(it) }) {
            if (node.isClickable) return node
            var p = node.parent
            while (p != null) {
                if (p.isClickable) return p
                p = p.parent
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findClickableByText(child, targets)
            if (found != null) return found
        }
        return null
    }

    override fun onInterrupt() {}
}
