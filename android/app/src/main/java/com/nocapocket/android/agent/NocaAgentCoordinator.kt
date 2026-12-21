package com.nocapocket.android.agent

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.nocapocket.android.model.AgentActionType
import com.nocapocket.android.model.AgentRun
import com.nocapocket.android.model.AgentStep
import com.nocapocket.android.model.AuditEntry
import com.nocapocket.android.model.ExecutionMode
import com.nocapocket.android.model.ModelEntry
import com.nocapocket.android.model.ModelProvider
import com.nocapocket.android.model.NetworkPolicyMode
import com.nocapocket.android.model.OpenShellPolicy
import com.nocapocket.android.model.PolicyDecision
import com.nocapocket.android.model.RouterAliases
import com.nocapocket.android.model.StepStatus
import com.nocapocket.android.model.isCloud
import com.nocapocket.android.nativebridge.NativeLlamaBridge
import com.nocapocket.android.router.NocaModelRouter
import com.nocapocket.android.sandbox.OpenShellSandbox
import com.nocapocket.android.security.SecureKeyVault
import com.nocapocket.android.security.VaultSecretSlot
import com.nocapocket.android.ui.NocaUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Application-scoped agent coordinator owning the multi-turn observe-and-act loop,
 * live screen vision capture, OpenShell policy enforcement, Keystore API vault,
 * and Live Call voice command dispatch.
 *
 * Because this singleton lives at Application scope (not Activity/ViewModel scope),
 * multi-turn Android control across Chrome, YouTube, Messages, and Settings continues
 * seamlessly even if Android backgrounds or recreates MainActivity.
 */
class NocaAgentCoordinator private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = appContext.getSharedPreferences("noca_pocket_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val keyVault = SecureKeyVault(appContext)
    private val router = NocaModelRouter(appContext, keyVault)
    private val sandbox = OpenShellSandbox(appContext)
    private var activeRunJob: Job? = null

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<NocaUiState> = _uiState.asStateFlow()

    val accessibilityConnected: StateFlow<Boolean> = NocaAccessibilityService.isConnected
    val accessibilityState: StateFlow<AccessibilityConnectionState> = NocaAccessibilityService.connectionState
    val activePackage: StateFlow<String> = NocaAccessibilityService.activePackage
    val isSpeaking: StateFlow<Boolean> = NocaLiveAgentService.isSpeaking
    val voicePhase: StateFlow<VoicePhase> = NocaLiveAgentService.voicePhase
    val partialTranscript: StateFlow<String> = NocaLiveAgentService.partialTranscript
    val voiceRms: StateFlow<Float> = NocaLiveAgentService.rmsLevel
    val voiceError: StateFlow<String?> = NocaLiveAgentService.voiceError

    private val _diagnostics = MutableStateFlow(NocaAccessibilityService.collectDiagnostics(appContext))
    val diagnostics: StateFlow<AccessibilityDiagnostics> = _diagnostics.asStateFlow()

    private var waitingBindPollJob: Job? = null

    init {
        refreshAccessibilityStatus()
        registerAccessibilityObservers()
        bindLiveAgentService()
    }

    private fun registerAccessibilityObservers() {
        runCatching {
            val am = appContext.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            am?.addAccessibilityStateChangeListener {
                refreshAccessibilityStatus()
            }
        }
        runCatching {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    refreshAccessibilityStatus()
                }
            }
            appContext.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                observer
            )
        }
        coordinatorScope.launch {
            NocaAccessibilityService.connectionState.collect {
                _diagnostics.value = NocaAccessibilityService.collectDiagnostics(appContext)
            }
        }
    }

    private fun bindLiveAgentService() {
        NocaLiveAgentService.preferOfflineProvider = { !router.isDeviceOnline() }
        NocaLiveAgentService.onSpokenCommand = { spoken ->
            runAgentTask(spoken, fromVoice = true)
        }
        NocaLiveAgentService.onCancelTaskRequested = {
            activeRunJob?.cancel()
            activeRunJob = null
            _uiState.update { it.copy(isRunning = false) }
        }
        coordinatorScope.launch {
            NocaLiveAgentService.isCallActive.collect { active ->
                _uiState.update { it.copy(isLiveCallActive = active) }
            }
        }
        coordinatorScope.launch {
            NocaLiveAgentService.callDurationSeconds.collect { secs ->
                _uiState.update { it.copy(callDurationSeconds = secs) }
            }
        }
    }

    fun refreshAccessibilityStatus() {
        val diag = NocaAccessibilityService.collectDiagnostics(appContext)
        _diagnostics.value = diag
        val state = diag.state
        if (state == AccessibilityConnectionState.CONNECTED) {
            waitingBindPollJob?.cancel()
            waitingBindPollJob = null
            _uiState.update { prev ->
                if (prev.statusBanner?.contains("Accessibility", ignoreCase = true) == true) {
                    prev.copy(statusBanner = "Phone control connected and ready.")
                } else prev
            }
        } else if (state == AccessibilityConnectionState.ENABLED_WAITING_BIND && waitingBindPollJob?.isActive != true) {
            // Android can take 300-1500ms after returning from Settings to finish binding onServiceConnected()
            waitingBindPollJob = coordinatorScope.launch {
                repeat(8) {
                    delay(500L)
                    val next = NocaAccessibilityService.collectDiagnostics(appContext)
                    _diagnostics.value = next
                    if (next.state == AccessibilityConnectionState.CONNECTED) {
                        return@launch
                    }
                }
            }
        }
    }

    fun testAccessibilityControl() {
        val diag = NocaAccessibilityService.collectDiagnostics(appContext)
        _diagnostics.value = diag
        val svc = NocaAccessibilityService.instance
        if (diag.state != AccessibilityConnectionState.CONNECTED || svc == null) {
            val msg = when {
                diag.state == AccessibilityConnectionState.ENABLED_WAITING_BIND && !diag.batteryUnrestricted ->
                    "NOCA Pocket is ON in Settings, but Android killed the background service. Tap 'Unrestricted Battery', then toggle NOCA Pocket OFF and back ON in Accessibility Settings."
                diag.state == AccessibilityConnectionState.ENABLED_WAITING_BIND ->
                    "NOCA Pocket is ON in Settings, but Android hasn't bound it yet. Toggle NOCA Pocket OFF and back ON in Accessibility Settings."
                else ->
                    "Accessibility is still off. Tap Accessibility Settings -> Downloaded/Installed apps -> NOCA Pocket -> Allow."
            }
            _uiState.update { it.copy(statusBanner = msg) }
            return
        }
        val pkg = svc.currentForegroundPackage()
        val count = svc.captureUiTree(65).size
        val capsSummary = buildList {
            if (diag.canRetrieveWindows) add("screen read")
            if (diag.canPerformGestures) add("gestures")
            if (diag.canTakeScreenshot) add("vision")
        }.joinToString(", ").ifBlank { "basic" }
        _uiState.update {
            it.copy(
                statusBanner = "Verified ($capsSummary): reading $count elements in $pkg."
            )
        }
    }

    fun dismissStatusBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun cancelActiveRun() {
        activeRunJob?.cancel()
        activeRunJob = null
        NocaLiveAgentService.activeInstance?.setTaskExecuting(false)
        _uiState.update {
            it.copy(
                isRunning = false,
                statusBanner = "Stopped current action."
            )
        }
        if (NocaLiveAgentService.isCallActive.value) {
            NocaLiveAgentService.activeInstance?.listenNextTurn(delayMs = 300L)
        }
    }

    fun isInlineVoiceAvailable(): Boolean =
        runCatching { android.speech.SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    fun buildVoiceInputIntent(): Intent =
        Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault())
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak a task for NOCA Pocket")
            if (!router.isDeviceOnline()) {
                putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }

    fun startLiveCall(): Boolean {
        if (!isInlineVoiceAvailable()) return false
        _uiState.update { it.copy(voiceRepliesEnabled = true) }
        NocaLiveAgentService.preferOfflineProvider = { !router.isDeviceOnline() }
        NocaLiveAgentService.onSpokenCommand = { spoken -> runAgentTask(spoken, fromVoice = true) }
        NocaLiveAgentService.startLiveCall(appContext)
        return true
    }

    fun endLiveCall(announce: Boolean = false) {
        activeRunJob?.cancel()
        activeRunJob = null
        _uiState.update { it.copy(isRunning = false) }
        NocaLiveAgentService.endLiveCall(appContext, announce = announce)
    }

    fun interruptLiveCallAndListen() {
        NocaLiveAgentService.interruptLiveCall(appContext)
    }

    fun toggleVoiceReplies() {
        _uiState.update { prev ->
            val enabled = !prev.voiceRepliesEnabled
            prefs.edit().putBoolean("voiceRepliesEnabled", enabled).apply()
            if (!enabled) NocaLiveAgentService.activeInstance?.stopSpeaking()
            prev.copy(voiceRepliesEnabled = enabled)
        }
    }

    fun speakText(text: String) {
        NocaLiveAgentService.activeInstance?.speakOnce(text)
    }

    fun stopSpeaking() {
        NocaLiveAgentService.activeInstance?.stopSpeaking()
    }

    fun clearVoiceError() {
        NocaLiveAgentService.activeInstance?.clearError()
    }

    private fun loadInitialState(): NocaUiState {
        val savedPolicy = prefs.getString("policy", null)?.let {
            runCatching { json.decodeFromString<OpenShellPolicy>(it) }.getOrNull()
        } ?: OpenShellPolicy()

        val savedAliases = prefs.getString("aliases", null)?.let {
            runCatching { json.decodeFromString<RouterAliases>(it) }.getOrNull()
        } ?: RouterAliases()

        val defaults = router.defaultModels()
        val savedModels = prefs.getString("models", null)?.let {
            runCatching { json.decodeFromString<List<ModelEntry>>(it) }.getOrNull()
        }
        val mergedModels = if (savedModels != null) {
            val savedIds = savedModels.map { it.id }.toSet()
            savedModels + defaults.filter { it.id !in savedIds }
        } else {
            defaults
        }

        return NocaUiState(
            models = mergedModels,
            aliases = savedAliases,
            policy = savedPolicy,
            localEndpointUrl = prefs.getString("localEndpointUrl", "http://127.0.0.1:11434/v1")
                ?: "http://127.0.0.1:11434/v1",
            localModelId = prefs.getString("localModelId", "nemotron-mini") ?: "nemotron-mini",
            cloudBridgeUrl = prefs.getString("cloudBridgeUrl", "") ?: "",
            sandboxFiles = sandbox.listSandboxedFiles().map {
                it.relativeTo(sandbox.sandboxRoot).path
            },
            isOnline = router.isDeviceOnline(),
            geminiAppInstalled = GeminiAppBridge.isGeminiAppInstalled(appContext),
            nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
            vaultSlots = keyVault.getStatusSnapshot(),
            nativeLlamaAvailable = NativeLlamaBridge.isNativeLibraryAvailable(),
            voiceRepliesEnabled = prefs.getBoolean("voiceRepliesEnabled", true)
        )
    }

    fun saveVaultSecret(slot: VaultSecretSlot, rawValue: String) {
        val result = keyVault.saveSecret(slot, rawValue)
        _uiState.update { prev ->
            if (result.isSuccess) {
                val preferredCloudId = NocaModelRouter.preferredModelIdForSlot(slot)
                val currentModel = prev.models.firstOrNull { it.id == prev.aliases.planning }
                val nextAliases = if (preferredCloudId != null && (currentModel == null || !currentModel.provider.isCloud())) {
                    prev.aliases.copy(planning = preferredCloudId)
                } else {
                    prev.aliases
                }
                val nextPolicy = if (prev.policy.networkMode != NetworkPolicyMode.CLOUD_ALLOWLIST) {
                    prev.policy.copy(networkMode = NetworkPolicyMode.CLOUD_ALLOWLIST)
                } else {
                    prev.policy
                }
                val routedLabel = prev.models.firstOrNull { it.id == nextAliases.planning }?.name
                val next = prev.copy(
                    aliases = nextAliases,
                    policy = nextPolicy,
                    nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
                    vaultSlots = keyVault.getStatusSnapshot(),
                    statusBanner = if (routedLabel != null && nextAliases != prev.aliases) {
                        "Saved ${slot.displayName} and switched active route to $routedLabel."
                    } else {
                        "Encrypted & saved ${slot.displayName} in Android Keystore Vault."
                    }
                )
                persistSettings(next)
                next
            } else {
                prev.copy(
                    nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
                    vaultSlots = keyVault.getStatusSnapshot(),
                    statusBanner = result.exceptionOrNull()?.message ?: "Unable to save credential."
                )
            }
        }
    }

    fun testVaultSlot(slot: VaultSecretSlot) {
        coordinatorScope.launch {
            _uiState.update { it.copy(statusBanner = "Testing ${slot.displayName}…") }
            val result = withContext(Dispatchers.IO) {
                router.cloudClient.testVaultSlot(slot)
            }
            _uiState.update { prev ->
                prev.copy(
                    statusBanner = if (result.isSuccess) {
                        "${slot.displayName} connected and ready."
                    } else {
                        result.error ?: "${slot.displayName} test failed."
                    }
                )
            }
        }
    }

    fun clearVaultSecret(slot: VaultSecretSlot) {
        keyVault.clearSecret(slot)
        _uiState.update { prev ->
            prev.copy(
                nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
                vaultSlots = keyVault.getStatusSnapshot(),
                statusBanner = "Removed ${slot.displayName} from Keystore Vault."
            )
        }
    }

    fun wipeAllVaultSecrets() {
        keyVault.wipeAllSecrets()
        _uiState.update { prev ->
            prev.copy(
                nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
                vaultSlots = keyVault.getStatusSnapshot(),
                statusBanner = "Wiped all API keys from Android Keystore Vault."
            )
        }
    }

    private fun persistSettings(state: NocaUiState) {
        prefs.edit()
            .putString("policy", json.encodeToString(state.policy))
            .putString("aliases", json.encodeToString(state.aliases))
            .putString("models", json.encodeToString(state.models))
            .putString("localEndpointUrl", state.localEndpointUrl)
            .putString("localModelId", state.localModelId)
            .putString("cloudBridgeUrl", state.cloudBridgeUrl)
            .apply()
    }

    fun setExecutionMode(mode: ExecutionMode) {
        _uiState.update { it.copy(mode = mode, isOnline = router.isDeviceOnline()) }
    }

    fun updatePolicy(transform: (OpenShellPolicy) -> OpenShellPolicy) {
        _uiState.update { prev ->
            val next = prev.copy(policy = transform(prev.policy))
            persistSettings(next)
            next
        }
    }

    fun setNetworkMode(networkMode: NetworkPolicyMode) {
        updatePolicy { it.copy(networkMode = networkMode) }
    }

    fun updatePlanningAlias(modelId: String) {
        _uiState.update { prev ->
            val selected = prev.models.firstOrNull { it.id == modelId }
            val nextPolicy = if (selected?.provider?.isCloud() == true &&
                prev.policy.networkMode != NetworkPolicyMode.CLOUD_ALLOWLIST
            ) {
                prev.policy.copy(networkMode = NetworkPolicyMode.CLOUD_ALLOWLIST)
            } else {
                prev.policy
            }
            val next = prev.copy(
                aliases = prev.aliases.copy(planning = modelId),
                policy = nextPolicy
            )
            persistSettings(next)
            next
        }
    }

    fun updateEndpoints(localUrl: String, localModel: String, cloudUrl: String) {
        val cleanedLocal = localUrl.trim()
        val cleanedModel = localModel.trim()
        val cleanedCloud = cloudUrl.trim()

        val localCheck = SecureKeyVault.validateLocalEndpointUrl(cleanedLocal)
        if (localCheck.isFailure) {
            _uiState.update {
                it.copy(statusBanner = localCheck.exceptionOrNull()?.message ?: "Invalid local endpoint URL.")
            }
            return
        }
        if (cleanedCloud.isNotEmpty()) {
            val cloudCheck = SecureKeyVault.validateExternalHttpsUrl(cleanedCloud)
            if (cloudCheck.isFailure) {
                _uiState.update {
                    it.copy(statusBanner = cloudCheck.exceptionOrNull()?.message ?: "Invalid cloud bridge URL.")
                }
                return
            }
        }

        _uiState.update { prev ->
            val next = prev.copy(
                localEndpointUrl = localCheck.getOrThrow(),
                localModelId = cleanedModel.ifBlank { "nemotron-mini" },
                cloudBridgeUrl = cleanedCloud.trimEnd('/'),
                statusBanner = "Saved verified router endpoints."
            )
            persistSettings(next)
            next
        }
    }

    fun openGeminiApp() {
        val result = GeminiAppBridge.launchGeminiApp(appContext)
        _uiState.update {
            it.copy(
                geminiAppInstalled = GeminiAppBridge.isGeminiAppInstalled(appContext),
                statusBanner = result.getOrElse { err -> "Could not open Gemini app: ${err.message}" }
            )
        }
    }

    fun launchGeminiVoice() {
        val result = GeminiAppBridge.launchGeminiVoiceAssistant(appContext)
        _uiState.update {
            it.copy(statusBanner = result.getOrElse { err -> "Voice assistant unavailable: ${err.message}" })
        }
    }

    fun handoffToGemini(prompt: String) {
        val result = GeminiAppBridge.handoffPromptToGemini(appContext, prompt)
        _uiState.update {
            it.copy(statusBanner = result.getOrElse { err -> "Gemini handoff failed: ${err.message}" })
        }
    }

    fun importGgufFromUri(uri: Uri) {
        coordinatorScope.launch(Dispatchers.IO) {
            var displayName = "imported-model.gguf"
            var sizeBytes = 0L

            appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex >= 0) displayName = cursor.getString(nameIndex) ?: displayName
                    if (sizeIndex >= 0) sizeBytes = cursor.getLong(sizeIndex)
                }
            }

            val baseName = File(displayName).name
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trimStart('.')
                .take(120)
                .ifBlank { "imported-${System.currentTimeMillis()}.gguf" }

            val modelsRootCanonical = router.modelsDir.canonicalPath
            val modelsRootPrefix = if (modelsRootCanonical.endsWith(File.separator)) {
                modelsRootCanonical
            } else {
                "$modelsRootCanonical${File.separator}"
            }
            val dest = File(router.modelsDir, baseName).canonicalFile
            if (!dest.path.startsWith(modelsRootPrefix)) {
                _uiState.update {
                    it.copy(statusBanner = "Blocked model import: unsafe filename.")
                }
                return@launch
            }

            appContext.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            displayName = baseName

            val validHeader = NativeLlamaBridge.verifyGgufCheckpoint(dest)
            val sizeGb = (sizeBytes.coerceAtLeast(dest.length()).toDouble() / (1024.0 * 1024.0 * 1024.0))
                .coerceAtLeast(0.1)

            val entry = ModelEntry(
                id = "local-${System.currentTimeMillis()}",
                name = displayName.removeSuffix(".gguf"),
                family = if (validHeader) "Verified GGUF" else "Local Checkpoint",
                quantization = "On-Device File",
                sizeGb = String.format("%.2f", sizeGb).toDouble(),
                ramRequiredGb = String.format("%.1f", sizeGb * 1.4).toDouble(),
                provider = ModelProvider.ON_DEVICE,
                cachedOffline = true,
                contextWindow = "32K",
                localFilePath = dest.absolutePath,
                license = "Local Weights"
            )

            _uiState.update { prev ->
                val next = prev.copy(
                    models = listOf(entry) + prev.models,
                    statusBanner = "Imported ${entry.name} to on-device storage."
                )
                persistSettings(next)
                next
            }
        }
    }

    fun runAgentTask(prompt: String, fromVoice: Boolean = false) {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) return

        refreshAccessibilityStatus()
        if (NocaLiveAgentService.isCallActive.value) {
            NocaLiveAgentService.activeInstance?.setTaskExecuting(true, "Planning: ${cleaned.take(36)}")
        } else {
            NocaLiveAgentService.keepAliveForTask(appContext)
        }

        activeRunJob?.cancel()
        activeRunJob = coordinatorScope.launch {
            _uiState.update { it.copy(isRunning = true, isOnline = router.isDeviceOnline()) }

            val installedApps = withContext(Dispatchers.IO) {
                NocaAccessibilityService.listInstalledAppNames(appContext, 60)
            }

            val runId = "run-${System.currentTimeMillis()}"
            val allExecutedSteps = mutableListOf<AgentStep>()
            val newAudits = mutableListOf<AuditEntry>()
            val previousActions = mutableListOf<String>()

            var latestBackend = "On-Device"
            var latestModel = "Nemotron-Mini-4B-Instruct"
            var latestAlias = "noca/planning"
            var latestResponse = "Done."
            var latestCloudError: String? = null

            val maxTurns = 10
            var turn = 0
            while (turn < maxTurns) {
                turn += 1
                val current = _uiState.value
                val svc = NocaAccessibilityService.instance
                val fgPkg = svc?.currentForegroundPackage().orEmpty()
                val liveNodes = svc?.captureUiTree(65).orEmpty()
                val liveScreen = svc?.formatUiTreeForModel(65).orEmpty()

                // Capture live multimodal screenshot when acting inside external apps or sparse UI trees
                val shouldCaptureVision = svc != null &&
                    current.mode != ExecutionMode.OFFLINE &&
                    current.policy.networkMode == NetworkPolicyMode.CLOUD_ALLOWLIST &&
                    (turn > 1 || (fgPkg.isNotBlank() && fgPkg != appContext.packageName) || liveNodes.size < 6)
                val screenshotBase64 = if (shouldCaptureVision) {
                    svc?.captureScreenBase64()
                } else {
                    null
                }

                NocaLiveAgentService.activeInstance?.setTaskExecuting(
                    true,
                    if (turn == 1) "Working on it…" else "Step $turn in active app…"
                )

                val plan = router.planTask(
                    prompt = cleaned,
                    mode = current.mode,
                    aliases = current.aliases,
                    models = current.models,
                    policy = current.policy,
                    localEndpointUrl = current.localEndpointUrl,
                    localModelId = current.localModelId,
                    screenSnapshot = liveScreen,
                    previousActions = previousActions,
                    installedApps = installedApps,
                    screenshotBase64 = screenshotBase64,
                    cloudBridgeUrl = current.cloudBridgeUrl
                )

                latestBackend = plan.backendLabel
                latestModel = plan.modelName
                latestAlias = plan.aliasUsed
                latestResponse = plan.finalResponse
                if (plan.cloudError != null) {
                    latestCloudError = plan.cloudError
                }

                var awaitingApproval = false
                for (rawStep in plan.steps) {
                    NocaLiveAgentService.activeInstance?.setTaskExecuting(true, rawStep.title.take(38))
                    val step = rawStep.copy(
                        id = "$runId-t$turn-${allExecutedSteps.size + 1}",
                        index = allExecutedSteps.size + 1
                    )
                    val eval = sandbox.evaluateStep(step, current.policy)
                    newAudits.add(
                        AuditEntry(
                            id = "audit-${step.id}",
                            timestampMs = System.currentTimeMillis(),
                            summary = step.title,
                            decision = eval.decision,
                            reason = eval.reason
                        )
                    )

                    val finishedStep = when (eval.decision) {
                        PolicyDecision.BLOCKED -> {
                            previousActions.add("${step.title} -> BLOCKED (${eval.reason})")
                            step.copy(
                                policyDecision = eval.decision,
                                policyReason = eval.reason,
                                status = StepStatus.BLOCKED
                            )
                        }

                        PolicyDecision.REQUIRES_APPROVAL -> {
                            awaitingApproval = true
                            previousActions.add("${step.title} -> AWAITING APPROVAL")
                            step.copy(
                                policyDecision = eval.decision,
                                policyReason = eval.reason,
                                status = StepStatus.AWAITING_APPROVAL
                            )
                        }

                        PolicyDecision.ALLOWED -> {
                            val output = executeStepOnAndroid(step, current.policy)
                            previousActions.add("${step.title} -> $output")
                            step.copy(
                                policyDecision = eval.decision,
                                policyReason = eval.reason,
                                status = StepStatus.COMPLETED,
                                output = output
                            )
                        }
                    }
                    allExecutedSteps.add(finishedStep)
                }

                val canContinueMultiTurn = !plan.done &&
                    !plan.isOfflineFallback &&
                    !awaitingApproval &&
                    NocaAccessibilityService.instance != null &&
                    turn < maxTurns

                if (!canContinueMultiTurn) break
                delay(550)
            }

            val launchError = allExecutedSteps.firstOrNull {
                it.type == AgentActionType.APP_LAUNCH &&
                    (it.output?.startsWith("Couldn't open", ignoreCase = true) == true ||
                        it.output?.contains("couldn't find", ignoreCase = true) == true)
            }?.output
            val finalSpoken = launchError ?: latestResponse

            val run = AgentRun(
                id = runId,
                prompt = cleaned,
                backendLabel = latestBackend,
                modelName = latestModel,
                aliasUsed = latestAlias,
                steps = allExecutedSteps,
                finalResponse = finalSpoken
            )

            _uiState.update { prev ->
                prev.copy(
                    isRunning = false,
                    runs = (listOf(run) + prev.runs).take(25),
                    auditLog = (newAudits + prev.auditLog).take(60),
                    sandboxFiles = sandbox.listSandboxedFiles().map {
                        it.relativeTo(sandbox.sandboxRoot).path
                    },
                    statusBanner = latestCloudError ?: prev.statusBanner
                )
            }

            val inCall = NocaLiveAgentService.isCallActive.value
            val shouldSpeak = _uiState.value.voiceRepliesEnabled || inCall || fromVoice
            NocaLiveAgentService.activeInstance?.setTaskExecuting(false)
            NocaLiveAgentService.activeInstance?.speakAndMaybeResume(run.finalResponse, shouldSpeak)
        }
    }

    fun approveStep(runId: String, stepId: String) {
        coordinatorScope.launch {
            val policy = _uiState.value.policy
            val targetStep = _uiState.value.runs
                .firstOrNull { it.id == runId }
                ?.steps
                ?.firstOrNull { it.id == stepId } ?: return@launch

            val output = executeStepOnAndroid(targetStep, policy)

            _uiState.update { prev ->
                val updatedRuns = prev.runs.map { run ->
                    if (run.id != runId) run
                    else run.copy(
                        steps = run.steps.map { step ->
                            if (step.id == stepId) {
                                step.copy(status = StepStatus.COMPLETED, output = output)
                            } else step
                        }
                    )
                }
                val audit = AuditEntry(
                    id = "audit-approve-${System.currentTimeMillis()}",
                    timestampMs = System.currentTimeMillis(),
                    summary = "Approved: ${targetStep.title}",
                    decision = PolicyDecision.ALLOWED,
                    reason = "Explicit human approval granted."
                )
                prev.copy(
                    runs = updatedRuns,
                    auditLog = (listOf(audit) + prev.auditLog).take(60),
                    sandboxFiles = sandbox.listSandboxedFiles().map {
                        it.relativeTo(sandbox.sandboxRoot).path
                    }
                )
            }
        }
    }

    fun rejectStep(runId: String, stepId: String) {
        _uiState.update { prev ->
            prev.copy(
                runs = prev.runs.map { run ->
                    if (run.id != runId) run
                    else run.copy(
                        steps = run.steps.map { step ->
                            if (step.id == stepId) {
                                step.copy(status = StepStatus.REJECTED, output = "Cancelled by user.")
                            } else step
                        }
                    )
                }
            )
        }
    }

    fun executeShellCli(command: String) {
        if (command.isBlank()) return
        coordinatorScope.launch {
            val res = sandbox.runSandboxedShell(command, _uiState.value.policy)
            _uiState.update { prev ->
                prev.copy(
                    shellOutput = "${prev.shellOutput}\n\n$ $command\n${res.output}",
                    sandboxFiles = sandbox.listSandboxedFiles().map {
                        it.relativeTo(sandbox.sandboxRoot).path
                    }
                )
            }
        }
    }

    private suspend fun executeStepOnAndroid(step: AgentStep, policy: OpenShellPolicy): String {
        return when (step.type) {
            AgentActionType.OBSERVE -> {
                val svc = NocaAccessibilityService.instance
                if (svc != null) {
                    val pkg = svc.currentForegroundPackage()
                    val nodes = svc.captureUiTree(65)
                    "Read ${nodes.size} screen elements ($pkg)."
                } else {
                    "Accessibility is not connected yet."
                }
            }

            AgentActionType.PLAN -> "Planned next step."

            AgentActionType.APP_LAUNCH -> {
                val beforePkg = NocaAccessibilityService.instance?.currentForegroundPackage()
                    ?: NocaAccessibilityService.activePackage.value
                val target = step.target ?: android.provider.Settings.ACTION_SETTINGS
                val launchResult = withContext(Dispatchers.Main) {
                    NocaAccessibilityService.launchAppByNameOrPackage(appContext, target)
                }
                launchResult.fold(
                    onSuccess = { msg ->
                        if (NocaAccessibilityService.instance != null) {
                            NocaAccessibilityService.waitForPackageChange(beforePkg, 2600L)
                        } else {
                            delay(900)
                        }
                        msg
                    },
                    onFailure = { "Couldn't open $target: ${it.message}" }
                )
            }

            AgentActionType.GEMINI_HANDOFF -> withContext(Dispatchers.Main) {
                val payload = step.fileContent ?: step.detail
                GeminiAppBridge.handoffPromptToGemini(appContext, payload)
                    .getOrElse { "Gemini handoff failed: ${it.message}" }
            }

            AgentActionType.UI_TAP -> {
                val svc = NocaAccessibilityService.instance
                if (svc == null) {
                    "Enable Accessibility in Android Settings so I can tap buttons."
                } else {
                    val tapped = (!step.target.isNullOrBlank() && svc.tapNodeByText(step.target)) ||
                        (step.tapX != null && step.tapY != null && svc.dispatchTapGestureAndAwait(step.tapX, step.tapY))
                    if (tapped) {
                        delay(500)
                        if (!step.target.isNullOrBlank()) {
                            "Tapped \"${step.target}\"."
                        } else {
                            "Tapped screen."
                        }
                    } else {
                        "Couldn't find \"${step.target ?: "that button"}\" on screen."
                    }
                }
            }

            AgentActionType.UI_TYPE -> {
                val svc = NocaAccessibilityService.instance
                val text = step.textInput ?: step.fileContent ?: ""
                val shouldSubmit = step.target?.contains("search", ignoreCase = true) == true ||
                    step.title.contains("search", ignoreCase = true)
                if (svc == null) {
                    "Enable Accessibility to type into apps."
                } else if (text.isBlank()) {
                    "No text to type."
                } else if (svc.typeTextReliable(text, step.target, submit = shouldSubmit)) {
                    delay(450)
                    "Typed \"$text\"."
                } else if (svc.tapNodeByText(step.target ?: "Search")) {
                    delay(550)
                    if (svc.typeTextReliable(text, step.target, submit = shouldSubmit)) {
                        delay(450)
                        "Opened search and typed \"$text\"."
                    } else {
                        "Tapped search, but no text box opened."
                    }
                } else {
                    "No text box found on screen."
                }
            }

            AgentActionType.UI_SCROLL -> {
                val svc = NocaAccessibilityService.instance
                val dir = step.target ?: "down"
                if (svc != null && svc.scrollScreen(dir)) {
                    delay(500)
                    "Scrolled $dir."
                } else {
                    "Enable Accessibility to scroll."
                }
            }

            AgentActionType.WAIT -> {
                val ms = step.target?.toLongOrNull()?.coerceIn(150L, 4000L) ?: 800L
                delay(ms)
                "Waited for screen."
            }

            AgentActionType.GLOBAL_NAV -> {
                val svc = NocaAccessibilityService.instance
                val target = step.target ?: "home"
                if (svc != null && svc.navigateGlobal(target)) {
                    delay(500)
                    "Navigated $target."
                } else {
                    "Enable Accessibility for system navigation."
                }
            }

            AgentActionType.UI_LONG_PRESS -> {
                val svc = NocaAccessibilityService.instance
                if (svc == null) {
                    "Enable Accessibility to long-press buttons."
                } else {
                    val ok = (!step.target.isNullOrBlank() && svc.longPressNodeByText(step.target)) ||
                        (step.tapX != null && step.tapY != null && svc.dispatchLongPressGesture(step.tapX, step.tapY))
                    if (ok) {
                        delay(450)
                        "Long-pressed ${step.target ?: "screen"}."
                    } else {
                        "Couldn't find \"${step.target ?: "that item"}\" to long-press."
                    }
                }
            }

            AgentActionType.DEVICE_CONTROL -> withContext(Dispatchers.Main) {
                NocaDeviceActions.executeDeviceControl(appContext, step.target ?: "")
            }

            AgentActionType.OPEN_URL -> withContext(Dispatchers.Main) {
                NocaDeviceActions.openSafeUrl(appContext, step.target ?: "")
            }

            AgentActionType.SET_ALARM -> withContext(Dispatchers.Main) {
                NocaDeviceActions.setAlarm(appContext, step.target ?: "", step.fileContent ?: "")
            }

            AgentActionType.SET_TIMER -> withContext(Dispatchers.Main) {
                NocaDeviceActions.setTimer(appContext, step.target ?: "", step.fileContent ?: "")
            }

            AgentActionType.SEND_SMS -> withContext(Dispatchers.Main) {
                NocaDeviceActions.composeSms(appContext, step.target ?: "", step.fileContent ?: step.textInput ?: "")
            }

            AgentActionType.DIAL_PHONE -> withContext(Dispatchers.Main) {
                NocaDeviceActions.openDialer(appContext, step.target ?: "")
            }

            AgentActionType.FILE_WRITE -> {
                val target = step.target ?: "documents/output.txt"
                val content = step.fileContent ?: step.detail
                sandbox.writeSandboxedFile(target, content, policy).fold(
                    onSuccess = { file -> "Saved ${file.name}." },
                    onFailure = { err -> "Write blocked: ${err.message}" }
                )
            }

            AgentActionType.SHELL_EXEC -> {
                val res = sandbox.runSandboxedShell(step.command ?: "ls", policy)
                res.output
            }

            AgentActionType.RESPOND -> "Done."
        }
    }

    companion object {
        @Volatile
        private var instance: NocaAgentCoordinator? = null

        fun getInstance(context: Context): NocaAgentCoordinator {
            return instance ?: synchronized(this) {
                instance ?: NocaAgentCoordinator(context.applicationContext).also { instance = it }
            }
        }
    }
}
