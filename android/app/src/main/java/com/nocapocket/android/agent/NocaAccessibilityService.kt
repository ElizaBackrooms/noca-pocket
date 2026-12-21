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
import android.provider.Settings
import android.util.Base64
import android.view.Display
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
        instance = this
        _isConnected.value = true
        _connectionState.value = AccessibilityConnectionState.CONNECTED
        overlayController = NocaOverlayController(this).apply {
            onMicOrInterrupt = { onOverlayMicTap?.invoke() }
            onEndCall = { onOverlayEndTap?.invoke() }
        }
        val fg = rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotBlank() }
        if (fg != null) {
            _activePackage.value = fg
            onForegroundPackageChanged?.invoke(fg)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (instance !== this) {
            instance = this
            _isConnected.value = true
            _connectionState.value = AccessibilityConnectionState.CONNECTED
        }
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != "com.android.systemui") {
            val changed = _activePackage.value != pkg
            _activePackage.value = pkg
            if (changed) {
                onForegroundPackageChanged?.invoke(pkg)
            }
        }
    }

    override fun onInterrupt() {
        // Service temporarily interrupted by Android system
    }

    override fun onUnbind(intent: Intent?): Boolean {
        overlayController?.release()
        overlayController = null
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        _connectionState.value = AccessibilityConnectionState.DISABLED
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        overlayController?.release()
        overlayController = null
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        _connectionState.value = AccessibilityConnectionState.DISABLED
    }

    fun showOrUpdateOverlay(snapshot: OverlaySnapshot) {
        overlayController?.update(snapshot)
    }

    fun hideOverlay() {
        overlayController?.hide()
    }

    private fun getActiveApplicationRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            roots.add(activeRoot)
        }
        val windowList = runCatching { windows }.getOrNull().orEmpty()
        windowList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { it.layer }
            )
            .forEach { win ->
                val r = win.root
                if (r != null && roots.none { it == r }) {
                    roots.add(r)
                }
            }
        return roots
    }

    fun currentForegroundPackage(): String {
        val fromRoot = getActiveApplicationRoots()
            .firstOrNull()
            ?.packageName
            ?.toString()
            ?.takeIf { it.isNotBlank() }
        if (fromRoot != null) {
            _activePackage.value = fromRoot
            return fromRoot
        }
        return _activePackage.value
    }

    fun captureUiTree(maxNodes: Int = 70): List<UiNodeSummary> {
        val roots = getActiveApplicationRoots()
        if (roots.isEmpty()) return emptyList()
        val result = mutableListOf<UiNodeSummary>()
        for (root in roots) {
            traverse(root, result, maxNodes)
            if (result.size >= maxNodes) break
        }
        return result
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
        val hasLabel = text.isNotEmpty() || desc.isNotEmpty() || viewId.substringAfterLast('/').isNotBlank()

        if (node.isVisibleToUser && (hasLabel && (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || editable))) {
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
                        centerY = rect.centerY(),
                        scrollable = node.isScrollable,
                        checked = if (node.isCheckable) node.isChecked else null,
                        focused = node.isFocused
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
        val roots = getActiveApplicationRoots()
        if (roots.isEmpty()) return false

        for (root in roots) {
            val textMatches = root.findAccessibilityNodeInfosByText(cleaned)
                .filter { it.isVisibleToUser }
            if (clickOrGestureFirst(textMatches)) return true

            val exactMatches = mutableListOf<AccessibilityNodeInfo>()
            findNodesByPredicate(root, exactMatches) { n ->
                if (!n.isVisibleToUser) return@findNodesByPredicate false
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                t.equals(cleaned, ignoreCase = true) || d.equals(cleaned, ignoreCase = true)
            }
            if (clickOrGestureFirst(exactMatches)) return true

            val fallbackMatches = mutableListOf<AccessibilityNodeInfo>()
            findNodesByPredicate(root, fallbackMatches) { n ->
                if (!n.isVisibleToUser) return@findNodesByPredicate false
                val t = n.text?.toString().orEmpty()
                val d = n.contentDescription?.toString().orEmpty()
                val h = n.hintText?.toString().orEmpty()
                val id = n.viewIdResourceName.orEmpty()
                t.contains(cleaned, ignoreCase = true) ||
                    d.contains(cleaned, ignoreCase = true) ||
                    h.contains(cleaned, ignoreCase = true) ||
                    id.endsWith(cleaned, ignoreCase = true)
            }
            if (clickOrGestureFirst(fallbackMatches)) return true
        }
        return false
    }

    private fun clickOrGestureFirst(nodes: List<AccessibilityNodeInfo>): Boolean {
        for (node in nodes) {
            var current: AccessibilityNodeInfo? = node
            while (current != null) {
                if (current.isClickable && current.isEnabled) {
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

    fun typeText(text: String, fieldHint: String? = null, submit: Boolean = false): Boolean {
        val roots = getActiveApplicationRoots()
        if (roots.isEmpty()) return false
        var targetNode: AccessibilityNodeInfo? = null

        for (root in roots) {
            if (!fieldHint.isNullOrBlank()) {
                val candidates = mutableListOf<AccessibilityNodeInfo>()
                findNodesByPredicate(root, candidates) { n ->
                    val isEdit = n.isEditable || n.className?.toString()?.contains("EditText", true) == true
                    if (!isEdit || !n.isVisibleToUser) return@findNodesByPredicate false
                    val label = listOf(
                        n.text?.toString().orEmpty(),
                        n.contentDescription?.toString().orEmpty(),
                        n.hintText?.toString().orEmpty(),
                        n.viewIdResourceName.orEmpty()
                    ).joinToString(" ")
                    label.contains(fieldHint, ignoreCase = true)
                }
                targetNode = candidates.firstOrNull()
                if (targetNode != null) break
            }

            targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (targetNode != null && (targetNode.isEditable || targetNode.className?.toString()?.contains("EditText", true) == true)) {
                break
            } else {
                targetNode = null
            }

            val allEditable = mutableListOf<AccessibilityNodeInfo>()
            findNodesByPredicate(root, allEditable) { n ->
                n.isVisibleToUser && (n.isEditable || n.className?.toString()?.contains("EditText", true) == true)
            }
            targetNode = allEditable.firstOrNull()
            if (targetNode != null) break
        }

        val node = targetNode ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var setOk = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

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

        if (setOk && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return setOk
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

    fun longPressNodeByText(query: String): Boolean {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return false
        for (root in getActiveApplicationRoots()) {
            val matches = root.findAccessibilityNodeInfosByText(cleaned).filter { it.isVisibleToUser }
            for (node in matches) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    return dispatchLongPressGesture(rect.centerX().toFloat(), rect.centerY().toFloat())
                }
            }
        }
        return false
    }

    fun dispatchLongPressGesture(x: Float, y: Float, holdMs: Long = 650L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, holdMs)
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
            "power_dialog", "power menu" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            "split_screen", "split screen" -> performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
            "lock_screen", "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } else false
            else -> false
        }
    }

    private fun findNodesByPredicate(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ) {
        if (node == null || out.size >= 16) return
        if (predicate(node)) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            if (out.size >= 16) break
            findNodesByPredicate(node.getChild(i), out, predicate)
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

        var onForegroundPackageChanged: ((String) -> Unit)? = null
        var onOverlayMicTap: (() -> Unit)? = null
        var onOverlayEndTap: (() -> Unit)? = null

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

        fun refreshConnectionStatus(context: Context): AccessibilityConnectionState {
            if (instance != null) {
                _isConnected.value = true
                _connectionState.value = AccessibilityConnectionState.CONNECTED
                return AccessibilityConnectionState.CONNECTED
            }

            val expectedComponent = ComponentName(context.packageName, NocaAccessibilityService::class.java.name)
            val fullName = expectedComponent.flattenToString()
            val shortName = expectedComponent.flattenToShortString()

            val enabledViaManager = runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    ?.any { info ->
                        val si = info.resolveInfo?.serviceInfo
                        si != null &&
                            si.packageName == context.packageName &&
                            si.name == NocaAccessibilityService::class.java.name
                    } == true
            }.getOrDefault(false)

            val enabledViaSettings = runCatching {
                val setting = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                setting.split(':').any { entry ->
                    entry.equals(fullName, ignoreCase = true) ||
                        entry.equals(shortName, ignoreCase = true)
                }
            }.getOrDefault(false)

            val nextState = if (enabledViaManager || enabledViaSettings) {
                AccessibilityConnectionState.ENABLED_WAITING_BIND
            } else {
                AccessibilityConnectionState.DISABLED
            }
            _isConnected.value = false
            _connectionState.value = nextState
            return nextState
        }

        fun openAppDetailsSettings(context: Context) {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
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
