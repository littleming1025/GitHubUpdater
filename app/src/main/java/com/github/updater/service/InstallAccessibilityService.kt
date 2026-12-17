package com.github.updater.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 无障碍服务，用于自动点击安装按钮实现无感安装。
 * 需要用户在系统设置中手动开启。
 */
class InstallAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        val info = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 100
            flags = AccessibilityServiceInfo.DEFAULT
        }
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // 监听安装器窗口，自动点击"安装"按钮
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val packageName = event.packageName?.toString() ?: return
            // 常见的包管理器包名
            if (packageName.contains("packageinstaller") ||
                packageName.contains("installer") ||
                packageName.contains("miui.securitycenter") ||
                packageName.contains("coloros.securitypermission")
            ) {
                handleInstallDialog()
            }
        }
    }

    private fun handleInstallDialog() {
        val rootNode = rootInActiveWindow ?: return

        // 查找"安装"按钮
        val installButton = findButtonByText(rootNode, "安装")
            ?: findButtonByText(rootNode, "Install")
            ?: findButtonByText(rootNode, "仍然安装")
            ?: findButtonByText(rootNode, "继续安装")

        installButton?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findButtonByText(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null

        if (node.text?.toString()?.contains(text, ignoreCase = true) == true ||
            node.contentDescription?.toString()?.contains(text, ignoreCase = true) == true) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            val result = findButtonByText(child, text)
            if (result != null) return result
        }

        return null
    }

    override fun onInterrupt() {
        // 服务中断时的处理
    }
}