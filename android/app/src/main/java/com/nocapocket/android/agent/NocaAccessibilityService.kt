package com.nocapocket.android.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.nocapocket.android.model.UiNodeSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Native Android Target Controller implementing NVIDIA NOCA's full UI observation and
 * phone takeover layer over Android's AccessibilityService API:
 * - Reads live screen hierarchy with center coordinates & editable/clickable states
 * - Taps nodes by text, contentDescription, viewId, or (x, y) gesture coordinates
 * - Types text into focused or labeled input fields
 * - Scrolls and swipes in any direction
 * - Launches any installed Android app by name, package, or Settings action
 * - Dispatches global system navigation (Home, Back, Recents, Notifications, Quick Settings)
 */
class NocaAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            _activePackage.value = pkg
        }
    }

    override fun onInterrupt() {
        // Service temporarily interrupted by Android system
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
    }

    fun captureUiTree(maxNodes: Int = 45): List<UiNodeSummary> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<UiNodeSummary>()
        traverse(root, result, maxNodes)
        return result
    }

    fun formatUiTreeForModel(maxNodes: Int = 40): String {
        val nodes = captureUiTree(maxNodes)
        if (nodes.isEmpty()) {
            return "Foreground app: ${_activePackage.value}\nVisible nodes: (none captured)"
        }
        val sb = StringBuilder()
        sb.appendLine("Foreground app: ${_activePackage.value}")
        sb.appendLine("Interactive screen elements:")
        nodes.forEachIndexed { idx, n ->
            val label = n.text.ifBlank { n.contentDesc }.ifBlank { n.viewId.substringAfterLast('/') }
            val flags = buildList {
                if (n.clickable) add("clickable")
                if (n.editable) add("editable")
            }.joinToString(",")
            sb.appendLine("${idx + 1}. \"$label\" [$flags] center=(${n.centerX},${n.centerY})")
        }
        return sb.toString().trim()
    }

    private fun traverse(
        node: AccessibilityNodeInfo?,
        out: MutableList<UiNodeSummary>,
        maxNodes: Int
    ) {
        if (node == null || out.size >= maxNodes) return
        val viewId = node.viewIdResourceName.orEmpty()
        val sensitiveField = node.isPassword ||
            SENSITIVE_VIEW_ID_REGEX.containsMatchIn(viewId)
        val rawText = if (sensitiveField) "[REDACTED_CREDENTIAL]" else node.text?.toString()?.trim().orEmpty()
        val rawDesc = if (sensitiveField) "" else node.contentDescription?.toString()?.trim().orEmpty()
        val text = rawText.replace(Regex("[\\r\\n]+"), " ").take(120)
        val desc = rawDesc.replace(Regex("[\\r\\n]+"), " ").take(120)
        val editable = node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true

        if (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || editable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                out.add(
                    UiNodeSummary(
                        text = text,
                        contentDesc = desc,
                        viewId = viewId,
                        clickable = node.isClickable,
                        editable = editable,
                        bounds = "[${rect.left},${rect.top},${rect.right},${rect.bottom}]",
                        centerX = rect.centerX(),
                        centerY = rect.centerY()
                    )
                )
            }
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            traverse(node.getChild(i), out, maxNodes)
        }
    }

    fun tapNodeByText(query: String): Boolean {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return false
        val root = rootInActiveWindow ?: return false

        // 1. Direct Android text lookup
        val textMatches = root.findAccessibilityNodeInfosByText(cleaned)
        if (clickOrGestureFirst(textMatches)) return true

        // 2. Fallback scan across contentDescription, text substring, or viewId
        val fallbackMatches = mutableListOf<AccessibilityNodeInfo>()
        findNodesByPredicate(root, fallbackMatches) { n ->
            val t = n.text?.toString().orEmpty()
            val d = n.contentDescription?.toString().orEmpty()
            val id = n.viewIdResourceName.orEmpty()
            t.contains(cleaned, ignoreCase = true) ||
                d.contains(cleaned, ignoreCase = true) ||
                id.endsWith(cleaned, ignoreCase = true)
        }
        return clickOrGestureFirst(fallbackMatches)
    }

    private fun clickOrGestureFirst(nodes: List<AccessibilityNodeInfo>): Boolean {
        for (node in nodes) {
            var current: AccessibilityNodeInfo? = node
            while (current != null) {
                if (current.isClickable) {
                    if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                }
                current = current.parent
            }
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                if (dispatchTapGesture(rect.centerX().toFloat(), rect.centerY().toFloat())) {
                    return true
                }
            }
        }
        return false
    }

    fun typeText(text: String, fieldHint: String? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        var targetNode: AccessibilityNodeInfo? = null

        if (!fieldHint.isNullOrBlank()) {
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            findNodesByPredicate(root, candidates) { n ->
                val isEdit = n.isEditable || n.className?.toString()?.contains("EditText", true) == true
                if (!isEdit) return@findNodesByPredicate false
                val label = listOf(
                    n.text?.toString().orEmpty(),
                    n.contentDescription?.toString().orEmpty(),
                    n.hintText?.toString().orEmpty(),
                    n.viewIdResourceName.orEmpty()
                ).joinToString(" ")
                label.contains(fieldHint, ignoreCase = true)
            }
            targetNode = candidates.firstOrNull()
        }

        if (targetNode == null) {
            targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }

        if (targetNode == null) {
            val allEditable = mutableListOf<AccessibilityNodeInfo>()
            findNodesByPredicate(root, allEditable) { n ->
                n.isEditable || n.className?.toString()?.contains("EditText", true) == true
            }
            targetNode = allEditable.firstOrNull()
        }

        val node = targetNode ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun scrollScreen(direction: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat().coerceAtLeast(720f)
        val h = dm.heightPixels.toFloat().coerceAtLeast(1280f)
        val cx = w * 0.5f
        val cy = h * 0.5f

        return when (direction.lowercase().trim()) {
            "down", "forward" -> dispatchSwipeGesture(cx, h * 0.78f, cx, h * 0.25f)
            "up", "backward" -> dispatchSwipeGesture(cx, h * 0.28f, cx, h * 0.78f)
            "left" -> dispatchSwipeGesture(w * 0.82f, cy, w * 0.18f, cy)
            "right" -> dispatchSwipeGesture(w * 0.18f, cy, w * 0.82f, cy)
            else -> dispatchSwipeGesture(cx, h * 0.78f, cx, h * 0.25f)
        }
    }

    fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 90L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun navigateGlobal(action: String): Boolean {
        return when (action.lowercase().trim()) {
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings", "quick settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            else -> false
        }
    }

    private fun findNodesByPredicate(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ) {
        if (node == null || out.size >= 10) return
        if (predicate(node)) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            if (out.size >= 10) break
            findNodesByPredicate(node.getChild(i), out, predicate)
        }
    }

    companion object {
        @Volatile
        var instance: NocaAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _activePackage = MutableStateFlow("com.nocapocket.android")
        val activePackage: StateFlow<String> = _activePackage.asStateFlow()

        private val SENSITIVE_VIEW_ID_REGEX =
            Regex("(password|passcode|passwd|pin|secret|otp|token|cvv|api_key)", RegexOption.IGNORE_CASE)

        private val ALLOWED_SETTINGS_ACTIONS = setOf(
            Settings.ACTION_SETTINGS,
            Settings.ACTION_WIFI_SETTINGS,
            Settings.ACTION_BLUETOOTH_SETTINGS,
            Intent.ACTION_POWER_USAGE_SUMMARY,
            Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SOUND_SETTINGS,
            Settings.ACTION_DATE_SETTINGS,
            Settings.ACTION_LOCALE_SETTINGS
        )

        fun launchAppByNameOrPackage(context: Context, rawTarget: String): Result<String> {
            val query = rawTarget.trim()
            if (query.isEmpty()) return Result.failure(IllegalArgumentException("App target is empty."))

            val lower = query.lowercase()
            val settingsIntentAction = when {
                lower == "android.settings.settings" || lower == "settings" -> Settings.ACTION_SETTINGS
                lower.contains("wifi") || lower.contains("wi-fi") -> Settings.ACTION_WIFI_SETTINGS
                lower.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
                lower.contains("battery") -> Intent.ACTION_POWER_USAGE_SUMMARY
                lower.contains("display") || lower.contains("brightness") -> Settings.ACTION_DISPLAY_SETTINGS
                lower.contains("sound") || lower.contains("volume") -> Settings.ACTION_SOUND_SETTINGS
                query in ALLOWED_SETTINGS_ACTIONS -> query
                else -> null
            }

            if (settingsIntentAction != null) {
                return runCatching {
                    val intent = Intent(settingsIntentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    "Opened Android Settings ($settingsIntentAction)."
                }
            }

            val pm = context.packageManager

            // 1. Direct package launch if target looks like a package name
            if (query.contains('.') && !query.contains(' ')) {
                val direct = pm.getLaunchIntentForPackage(query)
                if (direct != null) {
                    direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return runCatching {
                        context.startActivity(direct)
                        "Launched $query."
                    }
                }
            }

            // 2. Match installed launcher apps by human-readable label (e.g., "Chrome", "Messages", "YouTube")
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolvedApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }

            val bestMatch = resolvedApps.firstOrNull { info ->
                val appLabel = info.loadLabel(pm).toString().lowercase()
                appLabel == lower || appLabel.contains(lower) || info.activityInfo.packageName.lowercase().contains(lower)
            }

            if (bestMatch != null) {
                val pkg = bestMatch.activityInfo.packageName
                val launch = pm.getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return runCatching {
                        context.startActivity(launch)
                        "Launched ${bestMatch.loadLabel(pm)} ($pkg)."
                    }
                }
            }

            return Result.failure(IllegalStateException("Could not find an installed app matching \"$query\"."))
        }
    }
}
