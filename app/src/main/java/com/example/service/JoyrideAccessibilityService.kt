package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.session.JoyrideSessionManager

class JoyrideAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        JoyrideSessionManager.updateAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!JoyrideSessionManager.isSessionActive.value) return
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == applicationContext.packageName) return

        val collected = StringBuilder()
        collectVisibleText(root, collected, depth = 0)
        val summary = collected.toString().trim()
        if (summary.isNotEmpty()) {
            JoyrideSessionManager.updateAccessibilityContext(
                packageName = pkg,
                summary = summary
            )
        }
    }

    private fun collectVisibleText(
        node: AccessibilityNodeInfo?,
        out: StringBuilder,
        depth: Int
    ) {
        if (node == null || depth > 10 || out.length >= MAX_CONTEXT_CHARS) return
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        val snippet = text?.takeIf { it.isNotEmpty() } ?: desc?.takeIf { it.isNotEmpty() }
        if (snippet != null && out.length + snippet.length + 3 < MAX_CONTEXT_CHARS) {
            if (out.isNotEmpty()) out.append(" | ")
            out.append(snippet)
        }
        for (i in 0 until node.childCount) {
            if (out.length >= MAX_CONTEXT_CHARS) break
            collectVisibleText(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        JoyrideSessionManager.updateAccessibilityConnected(false)
        super.onDestroy()
    }

    private fun performScrollInternal(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val scrollable = findFirstScrollable(root, depth = 0) ?: return false
        return scrollable.performAction(action)
    }

    private fun findFirstScrollable(
        node: AccessibilityNodeInfo?,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 14) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val found = findFirstScrollable(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun tapByLabelInternal(query: String): Boolean {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        val match = findNodeMatchingText(root, clean, depth = 0) ?: return false
        var target: AccessibilityNodeInfo? = match
        while (target != null && !target.isClickable) {
            target = target.parent
        }
        return (target ?: match).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findNodeMatchingText(
        node: AccessibilityNodeInfo?,
        queryLower: String,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 16) return null
        val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        if ((text.isNotEmpty() && text.contains(queryLower)) ||
            (desc.isNotEmpty() && desc.contains(queryLower))
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNodeMatchingText(node.getChild(i), queryLower, depth + 1)
            if (found != null) return found
        }
        return null
    }

    companion object {
        private const val MAX_CONTEXT_CHARS = 1_200

        @Volatile
        private var activeInstance: JoyrideAccessibilityService? = null

        fun isConnected(): Boolean = activeInstance != null

        fun performBack(): Boolean =
            activeInstance?.performGlobalAction(GLOBAL_ACTION_BACK) == true

        fun performHome(): Boolean =
            activeInstance?.performGlobalAction(GLOBAL_ACTION_HOME) == true

        fun performRecents(): Boolean =
            activeInstance?.performGlobalAction(GLOBAL_ACTION_RECENTS) == true

        fun openNotifications(): Boolean =
            activeInstance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true

        fun openQuickSettings(): Boolean =
            activeInstance?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) == true

        fun scrollDown(): Boolean =
            activeInstance?.performScrollInternal(forward = true) == true

        fun scrollUp(): Boolean =
            activeInstance?.performScrollInternal(forward = false) == true

        fun tapElement(query: String): Boolean =
            activeInstance?.tapByLabelInternal(query) == true
    }
}
