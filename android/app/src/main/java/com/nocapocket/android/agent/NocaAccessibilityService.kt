package com.nocapocket.android.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.nocapocket.android.model.UiNodeSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

enum class AccessibilityConnectionState {
    CONNECTED,
    ENABLED_WAITING_BIND,
    DISABLED
}

data class AccessibilityDiagnostics(
    val state: AccessibilityConnectionState = AccessibilityConnectionState.DISABLED,
    val serviceBound: Boolean = false,
    val enabledInSettings: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val canPerformGestures: Boolean = false,
    val canRetrieveWindows: Boolean = false,
    val canTakeScreenshot: Boolean = false,
    val activePackage: String = "com.nocapocket.android",
    val visibleNodeCount: Int = 0,
    val lastError: String? = null
)

/**
 * Native Android Target Controller implementing NVIDIA NOCA's full UI observation and
 * phone takeover layer over Android's AccessibilityService API:
 * - Reads live screen hierarchy across interactive application windows
 * - Taps nodes by text, contentDescription, viewId, or (x, y) gesture coordinates
 * - Types text into focused or labeled input fields with optional IME submit
 * - Scrolls and swipes in any direction
 * - Resolves and launches any installed Android app with fuzzy natural-language matching
 * - Dispatches global system navigation (Home, Back, Recents, Notifications, Quick Settings)
 */
class NocaAccessibilityService : AccessibilityService() {

    private var overlayController: NocaOverlayController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        runCatching {
            instance = this
            _isConnected.value = true
            _connectionState.value = AccessibilityConnectionState.CONNECTED
            _lastError.value = null

            // Reinforce Accessibility flags at runtime so OEM skins (Samsung/MIUI) never drop them
            serviceInfo = serviceInfo?.apply {
                flags = flags or
                    AccessibilityServiceInfo.DEFAULT or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
                notificationTimeout = 80L
            }

            overlayController?.release()
            overlayController = NocaOverlayController(this).apply {
                onMicOrInterrupt = { onOverlayMicTap?.invoke() }
                onEndCall = { onOverlayEndTap?.invoke() }
            }
            val fg = currentForegroundPackage()
            if (fg.isNotBlank()) {
                _activePackage.value = fg
                onForegroundPackageChanged?.invoke(fg)
            }
        }.onFailure { err ->
            _lastError.value = "onServiceConnected: ${err.message ?: err::class.java.simpleName}"
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching {
            if (instance !== this) {
                instance = this
                _isConnected.value = true
                _connectionState.value = AccessibilityConnectionState.CONNECTED
            }
            val evt = event ?: return
            val eventType = evt.eventType
            if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
            ) {
                return
            }

            // Determine real foreground application window so tapping our own TYPE_ACCESSIBILITY_OVERLAY
            // pill never tricks NOCA into thinking our app returned to the foreground.
            val realFg = detectForegroundAppPackageFromWindows()
                ?: evt.packageName?.toString()?.takeIf { it.isNotBlank() && it != "com.android.systemui" }
                ?: return

            if (realFg != "com.android.systemui" && !isInputMethodPackage(realFg)) {
                val changed = _activePackage.value != realFg
                _activePackage.value = realFg
                if (changed) {
                    onForegroundPackageChanged?.invoke(realFg)
                }
            }
        }.onFailure { err ->
            _lastError.value = "onAccessibilityEvent: ${err.message ?: err::class.java.simpleName}"
        }
    }

    override fun onInterrupt() {
        // Service temporarily interrupted by Android system; keep bound reference alive.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        runCatching { overlayController?.release() }
        overlayController = null
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        _connectionState.value = AccessibilityConnectionState.DISABLED
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        runCatching { overlayController?.release() }
        overlayController = null
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        _connectionState.value = AccessibilityConnectionState.DISABLED
        super.onDestroy()
    }

    fun showOrUpdateOverlay(snapshot: OverlaySnapshot) {
        runCatching { overlayController?.update(snapshot) }
            .onFailure { err -> _lastError.value = "Overlay update: ${err.message}" }
    }

    fun hideOverlay() {
        runCatching { overlayController?.hide() }
    }

    private fun isInputMethodPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("gboard") ||
            lower.contains("swiftkey") ||
            lower.contains("honeyboard")
    }

    private fun detectForegroundAppPackageFromWindows(): String? {
        val windowList = runCatching { windows }.getOrNull().orEmpty()
        val appWin = windowList
            .filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    it.root?.packageName != null
            }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { it.layer }
            )
            .firstOrNull()
        return appWin?.root?.packageName?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun getScreenBounds(): Rect {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return bounds
                }
            }
            val dm = resources.displayMetrics
            Rect(0, 0, dm.widthPixels.coerceAtLeast(360), dm.heightPixels.coerceAtLeast(640))
        }.getOrElse {
            Rect(0, 0, 1080, 2400)
        }
    }

    private fun getActiveApplicationRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val windowList = runCatching { windows }.getOrNull().orEmpty()

        val appWindows = windowList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { it.layer }
            )

        for (win in appWindows) {
            val r = runCatching { win.root }.getOrNull()
            if (r != null && roots.none { it == r }) {
                roots.add(r)
            }
        }

        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        if (activeRoot != null) {
            val activePkg = runCatching { activeRoot.packageName?.toString() }.getOrNull()
            val hasExternalApp = roots.any {
                runCatching { it.packageName?.toString() }.getOrNull()?.let { p -> p != packageName } == true
            }
            // Do not let our own floating overlay root overshadow Chrome/YouTube
            val isOwnOverlay = activePkg == packageName && hasExternalApp
            if (!isOwnOverlay && roots.none { it == activeRoot }) {
                roots.add(0, activeRoot)
            }
        }

        // Append interactive system dialogs (e.g., Android permission popups) as fallback roots
        windowList
            .filter {
                it.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
                    (it.isActive || it.isFocused)
            }
            .forEach { win ->
                val r = runCatching { win.root }.getOrNull()
                if (r != null && roots.none { it == r }) {
                    roots.add(r)
                }
            }

        return roots
    }

    fun currentForegroundPackage(): String {
        val fromWin = detectForegroundAppPackageFromWindows()
        if (!fromWin.isNullOrBlank()) {
            _activePackage.value = fromWin
            return fromWin
        }
        val fromRoot = getActiveApplicationRoots()
            .firstOrNull()
            ?.let { runCatching { it.packageName?.toString() }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        if (fromRoot != null) {
            _activePackage.value = fromRoot
            return fromRoot
        }
        return _activePackage.value
    }

    fun captureUiTree(maxNodes: Int = 70): List<UiNodeSummary> {
        return runCatching {
            val roots = getActiveApplicationRoots()
            if (roots.isEmpty()) return emptyList()
            val screen = getScreenBounds()
            val result = mutableListOf<UiNodeSummary>()
            for (root in roots) {
                traverse(root, result, maxNodes, screen)
                if (result.size >= maxNodes) break
            }
            result
        }.onFailure { err ->
            _lastError.value = "captureUiTree: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(emptyList())
    }

    fun formatUiTreeForModel(maxNodes: Int = 65): String {
        val fgPkg = currentForegroundPackage()
        val nodes = captureUiTree(maxNodes)
        if (nodes.isEmpty()) {
            return "Foreground app: $fgPkg\nVisible nodes: (none captured)"
        }
        val sb = StringBuilder()
        sb.appendLine("Foreground app: $fgPkg")
        sb.appendLine("Interactive screen elements:")
        nodes.forEachIndexed { idx, n ->
            val label = n.text.ifBlank { n.contentDesc }.ifBlank { n.viewId.substringAfterLast('/') }
            val flags = buildList {
                if (n.clickable) add("clickable")
                if (n.editable) add("editable")
                if (n.focused) add("focused")
                if (n.scrollable) add("scrollable")
                if (n.checked != null) add(if (n.checked) "checked=on" else "checked=off")
            }.joinToString(",")
            sb.appendLine("${idx + 1}. \"$label\" [$flags] center=(${n.centerX},${n.centerY})")
        }
        return sb.toString().trim()
    }

    /**
     * Captures a downscaled JPEG screenshot of the live Android screen on Android 11+ (API 30+)
     * directly through AccessibilityService.takeScreenshot — no MediaProjection consent popup needed.
     * Used for multimodal grounding on WebViews, media players, and canvas UIs.
     */
    suspend fun captureScreenBase64(maxWidthPx: Int = 720, quality: Int = 62): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val encoded = runCatching {
                                    val hwBuffer = screenshot.hardwareBuffer
                                    val colorSpace = screenshot.colorSpace
                                    try {
                                        val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                            ?: return@runCatching null
                                        val softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                        hwBitmap.recycle()
                                        if (softBitmap == null) return@runCatching null
                                        val scaled = if (softBitmap.width > maxWidthPx) {
                                            val targetHeight = ((softBitmap.height.toFloat() / softBitmap.width.toFloat()) * maxWidthPx)
                                                .toInt()
                                                .coerceAtLeast(1)
                                            val resized = Bitmap.createScaledBitmap(softBitmap, maxWidthPx, targetHeight, true)
                                            softBitmap.recycle()
                                            resized
                                        } else {
                                            softBitmap
                                        }
                                        val out = ByteArrayOutputStream()
                                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                                        scaled.recycle()
                                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                    } finally {
                                        runCatching { hwBuffer.close() }
                                    }
                                }.getOrNull()
                                if (cont.isActive) cont.resume(encoded)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private fun isOnScreen(rect: Rect, screen: Rect): Boolean {
        return rect.width() > 0 &&
            rect.height() > 0 &&
            rect.right > 0 &&
            rect.bottom > 0 &&
            rect.left < screen.width() &&
            rect.top < screen.height()
    }

    private fun traverse(
        node: AccessibilityNodeInfo?,
        out: MutableList<UiNodeSummary>,
        maxNodes: Int,
        screen: Rect
    ) {
        if (node == null || out.size >= maxNodes) return
        runCatching {
            val viewId = node.viewIdResourceName.orEmpty()
            val sensitiveField = node.isPassword ||
                SENSITIVE_VIEW_ID_REGEX.containsMatchIn(viewId)
            val rawText = if (sensitiveField) "[REDACTED_CREDENTIAL]" else node.text?.toString()?.trim().orEmpty()
            val rawDesc = if (sensitiveField) "" else node.contentDescription?.toString()?.trim().orEmpty()
            val rawHint = if (sensitiveField) "" else node.hintText?.toString()?.trim().orEmpty()
            val text = rawText.replace(Regex("[\\r\\n]+"), " ").take(120)
            val desc = rawDesc.ifBlank { rawHint }.replace(Regex("[\\r\\n]+"), " ").take(120)
            val editable = node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            val hasLabel = text.isNotEmpty() || desc.isNotEmpty() || viewId.substringAfterLast('/').isNotBlank()

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val visibleOrOnScreen = node.isVisibleToUser || (isOnScreen(rect, screen) && (node.isClickable || editable))

            if (visibleOrOnScreen && isOnScreen(rect, screen) && hasLabel &&
                (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || editable)
            ) {
                val (cx, cy) = clampGesturePoint(
                    rect.centerX().toFloat(),
                    rect.centerY().toFloat(),
                    screen.width(),
                    screen.height()
                )
                out.add(
                    UiNodeSummary(
                        text = text,
                        contentDesc = desc,
                        viewId = viewId,
                        clickable = node.isClickable,
                        editable = editable,
                        bounds = "[${rect.left},${rect.top},${rect.right},${rect.bottom}]",
                        centerX = cx.toInt(),
                        centerY = cy.toInt(),
                        scrollable = node.isScrollable,
                        checked = if (node.isCheckable) node.isChecked else null,
                        focused = node.isFocused
                    )
                )
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (out.size >= maxNodes) break
                val child = runCatching { node.getChild(i) }.getOrNull()
                if (child != null) {
                    traverse(child, out, maxNodes, screen)
                }
            }
        }
    }

    fun tapNodeByText(query: String): Boolean {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return false
        return runCatching {
            val roots = getActiveApplicationRoots()
            if (roots.isEmpty()) return false
            val screen = getScreenBounds()

            for (root in roots) {
                val exactMatches = mutableListOf<AccessibilityNodeInfo>()
                findNodesByPredicate(root, exactMatches) { n ->
                    val t = n.text?.toString()?.trim().orEmpty()
                    val d = n.contentDescription?.toString()?.trim().orEmpty()
                    val h = n.hintText?.toString()?.trim().orEmpty()
                    t.equals(cleaned, ignoreCase = true) ||
                        d.equals(cleaned, ignoreCase = true) ||
                        h.equals(cleaned, ignoreCase = true)
                }
                if (clickOrGestureFirst(prioritizeVisibleOnScreen(exactMatches, screen), screen)) return true

                val textMatches = runCatching { root.findAccessibilityNodeInfosByText(cleaned) }
                    .getOrDefault(emptyList())
                if (clickOrGestureFirst(prioritizeVisibleOnScreen(textMatches, screen), screen)) return true

                val fallbackMatches = mutableListOf<AccessibilityNodeInfo>()
                findNodesByPredicate(root, fallbackMatches) { n ->
                    val t = n.text?.toString().orEmpty()
                    val d = n.contentDescription?.toString().orEmpty()
                    val h = n.hintText?.toString().orEmpty()
                    val id = n.viewIdResourceName.orEmpty()
                    t.contains(cleaned, ignoreCase = true) ||
                        d.contains(cleaned, ignoreCase = true) ||
                        h.contains(cleaned, ignoreCase = true) ||
                        id.endsWith(cleaned, ignoreCase = true)
                }
                if (clickOrGestureFirst(prioritizeVisibleOnScreen(fallbackMatches, screen), screen)) return true
            }
            false
        }.onFailure { err ->
            _lastError.value = "tapNodeByText: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    private fun prioritizeVisibleOnScreen(
        nodes: List<AccessibilityNodeInfo>,
        screen: Rect
    ): List<AccessibilityNodeInfo> {
        return nodes
            .filter { node ->
                val rect = Rect()
                runCatching { node.getBoundsInScreen(rect) }.isSuccess && isOnScreen(rect, screen)
            }
            .sortedByDescending { node ->
                var score = 0
                if (runCatching { node.isVisibleToUser }.getOrDefault(false)) score += 10
                if (runCatching { node.isClickable }.getOrDefault(false)) score += 5
                if (runCatching { node.isEnabled }.getOrDefault(false)) score += 3
                score
            }
    }

    private fun clickOrGestureFirst(nodes: List<AccessibilityNodeInfo>, screen: Rect): Boolean {
        for (node in nodes) {
            var current: AccessibilityNodeInfo? = node
            var depth = 0
            while (current != null && depth < 8) {
                depth += 1
                val clickable = runCatching { current.isClickable && current.isEnabled }.getOrDefault(false)
                if (clickable) {
                    val ok = runCatching { current.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                    if (ok) return true
                }
                current = runCatching { current.parent }.getOrNull()
            }
            val rect = Rect()
            if (runCatching { node.getBoundsInScreen(rect) }.isSuccess && isOnScreen(rect, screen)) {
                val (cx, cy) = clampGesturePoint(
                    rect.centerX().toFloat(),
                    rect.centerY().toFloat(),
                    screen.width(),
                    screen.height()
                )
                if (dispatchTapGesture(cx, cy)) {
                    return true
                }
            }
        }
        return false
    }

    private fun findEditableTarget(fieldHint: String?): AccessibilityNodeInfo? {
        val roots = getActiveApplicationRoots()
        val screen = getScreenBounds()
        for (root in roots) {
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
                val best = prioritizeVisibleOnScreen(candidates, screen).firstOrNull()
                if (best != null) return best
            }

            val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            if (focused != null && (focused.isEditable || focused.className?.toString()?.contains("EditText", true) == true)) {
                return focused
            }

            val allEditable = mutableListOf<AccessibilityNodeInfo>()
            findNodesByPredicate(root, allEditable) { n ->
                n.isEditable || n.className?.toString()?.contains("EditText", true) == true
            }
            val bestEditable = prioritizeVisibleOnScreen(allEditable, screen).firstOrNull()
            if (bestEditable != null) return bestEditable
        }
        return null
    }

    private fun applyTextToNode(node: AccessibilityNodeInfo, text: String, submit: Boolean): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var setOk = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)

        // Clipboard paste fallback for Chrome address bars, WebViews, and custom rich text inputs
        if (!setOk) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (cm != null) {
                runCatching {
                    val previousClip = cm.primaryClip
                    cm.setPrimaryClip(ClipData.newPlainText("noca_input", text))
                    setOk = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    if (previousClip != null) {
                        cm.setPrimaryClip(previousClip)
                    }
                }
            }
        }

        if (setOk && submit) {
            var submitted = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                submitted = runCatching {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }.getOrDefault(false)
            }
            if (!submitted) {
                tapNodeByText("Search") || tapNodeByText("Go") || tapNodeByText("Send")
            }
        }
        return setOk
    }

    fun typeText(text: String, fieldHint: String? = null, submit: Boolean = false): Boolean {
        return runCatching {
            val node = findEditableTarget(fieldHint) ?: return false
            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            applyTextToNode(node, text, submit)
        }.onFailure { err ->
            _lastError.value = "typeText: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    /**
     * Suspend-capable text input that handles Chrome, YouTube, and Settings fake search boxes
     * which open a real EditText ~250ms after the initial tap/focus.
     */
    suspend fun typeTextReliable(text: String, fieldHint: String? = null, submit: Boolean = false): Boolean {
        return runCatching {
            var node = findEditableTarget(fieldHint)
            if (node == null && !fieldHint.isNullOrBlank()) {
                if (tapNodeByText(fieldHint)) {
                    delay(350L)
                    node = findEditableTarget(fieldHint)
                }
            }
            if (node == null) return false

            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            delay(220L)

            val refreshedNode = findEditableTarget(fieldHint) ?: node
            applyTextToNode(refreshedNode, text, submit)
        }.onFailure { err ->
            _lastError.value = "typeTextReliable: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    fun scrollScreen(direction: String): Boolean {
        val screen = getScreenBounds()
        val w = screen.width().toFloat()
        val h = screen.height().toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f

        val gestureOk = when (direction.lowercase().trim()) {
            "down", "forward" -> dispatchSwipeGesture(cx, h * 0.78f, cx, h * 0.25f)
            "up", "backward" -> dispatchSwipeGesture(cx, h * 0.28f, cx, h * 0.78f)
            "left" -> dispatchSwipeGesture(w * 0.82f, cy, w * 0.18f, cy)
            "right" -> dispatchSwipeGesture(w * 0.18f, cy, w * 0.82f, cy)
            else -> dispatchSwipeGesture(cx, h * 0.78f, cx, h * 0.25f)
        }
        if (gestureOk) return true

        // Fallback to native AccessibilityNodeInfo scroll action when gesture dispatch is unavailable
        val action = when (direction.lowercase().trim()) {
            "up", "backward", "right" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        return runCatching {
            for (root in getActiveApplicationRoots()) {
                val scrollables = mutableListOf<AccessibilityNodeInfo>()
                findNodesByPredicate(root, scrollables) { it.isScrollable }
                for (node in scrollables) {
                    if (node.performAction(action)) return true
                }
            }
            false
        }.getOrDefault(false)
    }

    suspend fun dispatchTapGestureAndAwait(x: Float, y: Float): Boolean {
        val screen = getScreenBounds()
        val (cx, cy) = clampGesturePoint(x, y, screen.width(), screen.height())
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 90L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAndAwait(gesture)
    }

    fun dispatchTapGesture(x: Float, y: Float): Boolean {
        return runCatching {
            val screen = getScreenBounds()
            val (cx, cy) = clampGesturePoint(x, y, screen.width(), screen.height())
            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 90L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        }.onFailure { err ->
            _lastError.value = "dispatchTapGesture: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L
    ): Boolean {
        return runCatching {
            val screen = getScreenBounds()
            val (sx, sy) = clampGesturePoint(startX, startY, screen.width(), screen.height())
            val (ex, ey) = clampGesturePoint(endX, endY, screen.width(), screen.height())
            val path = Path().apply {
                moveTo(sx, sy)
                lineTo(ex, ey)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 2000L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        }.onFailure { err ->
            _lastError.value = "dispatchSwipeGesture: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    private suspend fun dispatchGestureAndAwait(gesture: GestureDescription): Boolean {
        return withTimeoutOrNull(1800L) {
            suspendCancellableCoroutine { cont ->
                val accepted = runCatching {
                    dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(true)
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(false)
                            }
                        },
                        null
                    )
                }.onFailure { err ->
                    _lastError.value = "dispatchGesture: ${err.message ?: err::class.java.simpleName}"
                }.getOrDefault(false)
                if (!accepted && cont.isActive) {
                    cont.resume(false)
                }
            }
        } ?: false
    }

    fun longPressNodeByText(query: String): Boolean {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return false
        return runCatching {
            val screen = getScreenBounds()
            for (root in getActiveApplicationRoots()) {
                val matches = prioritizeVisibleOnScreen(
                    runCatching { root.findAccessibilityNodeInfosByText(cleaned) }.getOrDefault(emptyList()),
                    screen
                )
                for (node in matches) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (isOnScreen(rect, screen)) {
                        val (cx, cy) = clampGesturePoint(
                            rect.centerX().toFloat(),
                            rect.centerY().toFloat(),
                            screen.width(),
                            screen.height()
                        )
                        return dispatchLongPressGesture(cx, cy)
                    }
                }
            }
            false
        }.onFailure { err ->
            _lastError.value = "longPressNodeByText: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    fun dispatchLongPressGesture(x: Float, y: Float, holdMs: Long = 650L): Boolean {
        return runCatching {
            val screen = getScreenBounds()
            val (cx, cy) = clampGesturePoint(x, y, screen.width(), screen.height())
            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, holdMs.coerceIn(300L, 2500L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        }.onFailure { err ->
            _lastError.value = "dispatchLongPressGesture: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    fun navigateGlobal(action: String): Boolean {
        return runCatching {
            when (action.lowercase().trim()) {
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "quick_settings", "quick settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "power_dialog", "power menu" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                "split_screen", "split screen" -> performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                "lock_screen", "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                } else false
                else -> false
            }
        }.onFailure { err ->
            _lastError.value = "navigateGlobal: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(false)
    }

    private fun findNodesByPredicate(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ) {
        if (node == null || out.size >= 24) return
        runCatching {
            if (predicate(node)) {
                out.add(node)
            }
            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (out.size >= 24) break
                val child = runCatching { node.getChild(i) }.getOrNull()
                if (child != null) {
                    findNodesByPredicate(child, out, predicate)
                }
            }
        }
    }

    companion object {
        @Volatile
        var instance: NocaAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _connectionState = MutableStateFlow(AccessibilityConnectionState.DISABLED)
        val connectionState: StateFlow<AccessibilityConnectionState> = _connectionState.asStateFlow()

        private val _activePackage = MutableStateFlow("com.nocapocket.android")
        val activePackage: StateFlow<String> = _activePackage.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        var onForegroundPackageChanged: ((String) -> Unit)? = null
        var onOverlayMicTap: (() -> Unit)? = null
        var onOverlayEndTap: (() -> Unit)? = null

        fun clampGesturePoint(x: Float, y: Float, width: Int, height: Int): Pair<Float, Float> {
            val maxX = (width - 2).coerceAtLeast(2).toFloat()
            val maxY = (height - 2).coerceAtLeast(2).toFloat()
            return x.coerceIn(2f, maxX) to y.coerceIn(2f, maxY)
        }

        fun matchesEnabledServiceEntry(
            entry: String,
            packageName: String,
            serviceClassName: String = NocaAccessibilityService::class.java.name
        ): Boolean {
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) return false
            val slashIdx = trimmed.indexOf('/')
            if (slashIdx <= 0 || slashIdx >= trimmed.length - 1) return false
            val entryPkg = trimmed.substring(0, slashIdx)
            val entryCls = trimmed.substring(slashIdx + 1)
            if (!entryPkg.equals(packageName, ignoreCase = true)) return false
            val simpleName = serviceClassName.substringAfterLast('.')
            val relativeClass = if (serviceClassName.startsWith("$packageName.")) {
                serviceClassName.removePrefix(packageName)
            } else {
                ".agent.$simpleName"
            }
            return entryCls.equals(serviceClassName, ignoreCase = true) ||
                entryCls.equals(relativeClass, ignoreCase = true) ||
                entryCls.endsWith(".$simpleName", ignoreCase = true) ||
                entryCls.equals(simpleName, ignoreCase = true)
        }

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

        private val FILLER_WORDS = setOf(
            "the", "my", "app", "application", "please", "on", "phone", "android", "for", "me", "open", "launch", "start"
        )

        private val BRAND_PREFIXES = setOf("google", "samsung", "microsoft", "android")

        private val COMMON_APP_ALIASES: Map<String, List<String>> = mapOf(
            "google chrome" to listOf("chrome", "com.android.chrome"),
            "chrome" to listOf("chrome", "com.android.chrome"),
            "browser" to listOf("chrome", "firefox", "brave", "samsung internet", "edge", "com.android.chrome"),
            "internet" to listOf("chrome", "samsung internet", "firefox", "brave"),
            "web" to listOf("chrome", "firefox", "samsung internet"),
            "google maps" to listOf("maps", "com.google.android.apps.maps"),
            "maps" to listOf("maps", "com.google.android.apps.maps"),
            "google photos" to listOf("photos", "gallery", "com.google.android.apps.photos"),
            "gallery" to listOf("photos", "gallery"),
            "pictures" to listOf("photos", "gallery"),
            "youtube" to listOf("youtube", "com.google.android.youtube"),
            "yt" to listOf("youtube", "com.google.android.youtube"),
            "gmail" to listOf("gmail", "com.google.android.gm"),
            "mail" to listOf("gmail", "outlook", "mail", "com.google.android.gm"),
            "email" to listOf("gmail", "outlook", "mail", "com.google.android.gm"),
            "messages" to listOf("messages", "messaging", "com.google.android.apps.messaging"),
            "texts" to listOf("messages", "messaging", "com.google.android.apps.messaging"),
            "text messages" to listOf("messages", "messaging", "com.google.android.apps.messaging"),
            "sms" to listOf("messages", "messaging"),
            "phone" to listOf("phone", "dialer"),
            "dialer" to listOf("phone"),
            "calls" to listOf("phone"),
            "play store" to listOf("play store", "google play", "com.android.vending"),
            "google play" to listOf("play store", "google play", "com.android.vending"),
            "app store" to listOf("play store", "google play", "com.android.vending"),
            "notes" to listOf("keep notes", "notes", "samsung notes", "keep"),
            "google keep" to listOf("keep notes", "keep"),
            "music" to listOf("spotify", "yt music", "youtube music", "music"),
            "spotify" to listOf("spotify", "com.spotify.music"),
            "instagram" to listOf("instagram", "com.instagram.android"),
            "ig" to listOf("instagram", "com.instagram.android"),
            "tiktok" to listOf("tiktok", "com.zhiliaoapp.musically"),
            "whatsapp" to listOf("whatsapp", "com.whatsapp"),
            "twitter" to listOf("x", "twitter", "com.twitter.android"),
            "x" to listOf("x", "twitter", "com.twitter.android"),
            "clock" to listOf("clock", "alarm"),
            "alarm" to listOf("clock"),
            "timer" to listOf("clock"),
            "calculator" to listOf("calculator", "calc"),
            "calc" to listOf("calculator"),
            "camera" to listOf("camera"),
            "calendar" to listOf("calendar"),
            "files" to listOf("files", "my files"),
            "drive" to listOf("drive", "google drive"),
            "google drive" to listOf("drive", "google drive"),
            "docs" to listOf("docs", "google docs"),
            "google docs" to listOf("docs", "google docs")
        )

        private fun isEnabledInSystemSettings(context: Context): Boolean {
            val svcClass = NocaAccessibilityService::class.java.name
            val enabledViaManager = runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    ?.any { info ->
                        val si = info.resolveInfo?.serviceInfo
                        val byServiceInfo = si != null &&
                            si.packageName == context.packageName &&
                            (si.name == svcClass || si.name.endsWith("NocaAccessibilityService"))
                        val byId = info.id?.let { matchesEnabledServiceEntry(it, context.packageName, svcClass) } == true
                        byServiceInfo || byId
                    } == true
            }.getOrDefault(false)

            val enabledViaSettings = runCatching {
                val setting = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                setting.split(':').any { entry ->
                    matchesEnabledServiceEntry(entry, context.packageName, svcClass)
                }
            }.getOrDefault(false)

            return enabledViaManager || enabledViaSettings
        }

        fun refreshConnectionStatus(context: Context): AccessibilityConnectionState {
            if (instance != null) {
                _isConnected.value = true
                _connectionState.value = AccessibilityConnectionState.CONNECTED
                return AccessibilityConnectionState.CONNECTED
            }

            val nextState = if (isEnabledInSystemSettings(context)) {
                AccessibilityConnectionState.ENABLED_WAITING_BIND
            } else {
                AccessibilityConnectionState.DISABLED
            }
            _isConnected.value = false
            _connectionState.value = nextState
            return nextState
        }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            return runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            }.getOrDefault(false)
        }

        fun requestIgnoreBatteryOptimizations(context: Context) {
            val directIntent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            runCatching {
                context.startActivity(directIntent)
            }.onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure {
                    openAppDetailsSettings(context)
                }
            }
        }

        /**
         * Opens Android Accessibility Settings and passes AOSP/Pixel/Samsung highlight extras
         * to jump directly to NOCA Pocket Controller when supported by the OEM.
         */
        fun openAccessibilitySettings(context: Context) {
            val componentName = ComponentName(
                context.packageName,
                NocaAccessibilityService::class.java.name
            ).flattenToString()

            val highlightBundle = Bundle().apply {
                putString(":settings:fragment_args_key", componentName)
            }
            val deepIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(":settings:fragment_args_key", componentName)
                putExtra(":settings:show_fragment_args", highlightBundle)
            }

            runCatching {
                context.startActivity(deepIntent)
            }.onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }

        fun openAppDetailsSettings(context: Context) {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun collectDiagnostics(context: Context): AccessibilityDiagnostics {
            val state = refreshConnectionStatus(context)
            val svc = instance
            val caps = runCatching { svc?.serviceInfo?.capabilities ?: 0 }.getOrDefault(0)
            val canGestures = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
            val canWindows = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
            val canShot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                (caps and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0
            } else {
                false
            }
            val nodesCount = if (svc != null) svc.captureUiTree(65).size else 0
            return AccessibilityDiagnostics(
                state = state,
                serviceBound = svc != null,
                enabledInSettings = isEnabledInSystemSettings(context),
                batteryUnrestricted = isIgnoringBatteryOptimizations(context),
                canPerformGestures = canGestures,
                canRetrieveWindows = canWindows,
                canTakeScreenshot = canShot,
                activePackage = svc?.currentForegroundPackage() ?: _activePackage.value,
                visibleNodeCount = nodesCount,
                lastError = _lastError.value
            )
        }

        fun listInstalledAppNames(context: Context, maxCount: Int = 60): List<String> {
            return runCatching {
                val pm = context.packageManager
                val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(mainIntent, 0)
                }
                resolved
                    .map { it.loadLabel(pm).toString().trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted()
                    .take(maxCount)
            }.getOrDefault(emptyList())
        }

        suspend fun waitForPackageChange(previousPackage: String, timeoutMs: Long = 2600L): String {
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < timeoutMs) {
                val current = instance?.currentForegroundPackage() ?: _activePackage.value
                if (current.isNotBlank() && current != previousPackage) {
                    delay(450)
                    return instance?.currentForegroundPackage() ?: current
                }
                delay(180)
            }
            return instance?.currentForegroundPackage() ?: _activePackage.value
        }

        fun launchAppByNameOrPackage(context: Context, rawTarget: String): Result<String> {
            val launchContext = instance ?: context
            val query = rawTarget.trim()
            if (query.isEmpty()) return Result.failure(IllegalArgumentException("App target is empty."))

            val lower = query.lowercase()
            val cleanedTokens = lower
                .replace(Regex("[^a-z0-9. ]"), " ")
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() && it !in FILLER_WORDS }
            val cleanedQuery = cleanedTokens.joinToString(" ").ifBlank { lower }
            val brandStrippedQuery = cleanedTokens
                .filter { it !in BRAND_PREFIXES }
                .joinToString(" ")
                .ifBlank { cleanedQuery }

            val settingsIntentAction = when {
                lower == "android.settings.settings" || cleanedQuery == "settings" || cleanedQuery == "system settings" ->
                    Settings.ACTION_SETTINGS
                cleanedQuery.contains("wifi") || cleanedQuery.contains("wi-fi") -> Settings.ACTION_WIFI_SETTINGS
                cleanedQuery.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
                cleanedQuery.contains("battery") -> Intent.ACTION_POWER_USAGE_SUMMARY
                cleanedQuery.contains("display") || cleanedQuery.contains("brightness") -> Settings.ACTION_DISPLAY_SETTINGS
                cleanedQuery.contains("sound") || cleanedQuery.contains("volume") -> Settings.ACTION_SOUND_SETTINGS
                query in ALLOWED_SETTINGS_ACTIONS -> query
                else -> null
            }

            if (settingsIntentAction != null) {
                return runCatching {
                    val intent = Intent(settingsIntentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    launchContext.startActivity(intent)
                    "Opened Settings."
                }
            }

            val pm = launchContext.packageManager

            // 1. Direct package launch if target looks like a package name
            if (query.contains('.') && !query.contains(' ')) {
                val direct = pm.getLaunchIntentForPackage(query)
                if (direct != null) {
                    direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return runCatching {
                        launchContext.startActivity(direct)
                        "Opened $query."
                    }
                }
            }

            // 2. Fuzzy-scored match across all installed launcher apps
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolvedApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }

            val aliasCandidates = buildSet {
                add(lower)
                add(cleanedQuery)
                add(brandStrippedQuery)
                COMMON_APP_ALIASES[lower]?.forEach { add(it) }
                COMMON_APP_ALIASES[cleanedQuery]?.forEach { add(it) }
                COMMON_APP_ALIASES[brandStrippedQuery]?.forEach { add(it) }
            }.filter { it.isNotBlank() }

            val queryWordSet = cleanedQuery.split(' ').filter { it.isNotBlank() }.toSet()

            var bestMatch: Pair<android.content.pm.ResolveInfo, Int>? = null
            for (info in resolvedApps) {
                val labelRaw = info.loadLabel(pm).toString().trim()
                val labelLower = labelRaw.lowercase()
                val pkgLower = info.activityInfo.packageName.lowercase()
                val labelWords = labelLower.replace(Regex("[^a-z0-9 ]"), " ")
                    .split(Regex("\\s+")).filter { it.isNotBlank() }

                var score = 0
                for (candidate in aliasCandidates) {
                    val candidateScore = when {
                        pkgLower == candidate -> 120
                        labelLower == candidate -> 100
                        labelLower == brandStrippedQuery && brandStrippedQuery.length >= 3 -> 96
                        candidate.length >= 3 && Regex("\\b${Regex.escape(labelLower)}\\b").containsMatchIn(candidate) && labelLower.length >= 3 -> 90
                        candidate.length >= 3 && labelLower.contains(candidate) -> 85
                        candidate.length >= 4 && pkgLower.contains(candidate) -> 78
                        labelLower.length >= 4 && candidate.length >= 4 && levenshteinDistance(labelLower, candidate) <= 2 -> 74
                        else -> 0
                    }
                    if (candidateScore > score) score = candidateScore
                }

                // Token overlap bonus (e.g., "google chrome" vs "Chrome")
                if (labelWords.isNotEmpty() && queryWordSet.isNotEmpty()) {
                    val overlap = labelWords.count { it in queryWordSet }
                    if (overlap > 0) {
                        val overlapScore = 62 + ((overlap * 28) / labelWords.size)
                        if (overlapScore > score) score = overlapScore
                    }
                }

                if (score >= 65 && (bestMatch == null || score > bestMatch.second)) {
                    bestMatch = info to score
                }
            }

            if (bestMatch != null) {
                val info = bestMatch.first
                val pkg = info.activityInfo.packageName
                val launch = pm.getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return runCatching {
                        launchContext.startActivity(launch)
                        "Opened ${info.loadLabel(pm)}."
                    }
                }
            }

            return Result.failure(IllegalStateException("I couldn't find an app matching \"$query\" on this phone."))
        }

        private fun levenshteinDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            val prev = IntArray(b.length + 1) { it }
            val curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(
                        curr[j - 1] + 1,
                        prev[j] + 1,
                        prev[j - 1] + cost
                    )
                }
                prev.indices.forEach { prev[it] = curr[it] }
            }
            return prev[b.length]
        }
    }
}
