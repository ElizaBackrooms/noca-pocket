package com.nocapocket.android.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nocapocket.android.agent.AccessibilityConnectionState
import com.nocapocket.android.agent.GeminiAppBridge
import com.nocapocket.android.agent.NocaAccessibilityService
import com.nocapocket.android.agent.NocaVoiceController
import com.nocapocket.android.agent.VoicePhase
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
import com.nocapocket.android.nativebridge.NativeLlamaBridge
import com.nocapocket.android.router.NocaModelRouter
import com.nocapocket.android.sandbox.OpenShellSandbox
import com.nocapocket.android.security.SecureKeyVault
import com.nocapocket.android.security.VaultSecretSlot
import com.nocapocket.android.security.VaultSlotStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class NocaUiState(
    val mode: ExecutionMode = ExecutionMode.HYBRID,
    val models: List<ModelEntry> = emptyList(),
    val aliases: RouterAliases = RouterAliases(),
    val policy: OpenShellPolicy = OpenShellPolicy(),
    val localEndpointUrl: String = "http://127.0.0.1:11434/v1",
    val localModelId: String = "nemotron-mini",
    val cloudBridgeUrl: String = "",
    val runs: List<AgentRun> = emptyList(),
    val auditLog: List<AuditEntry> = emptyList(),
    val sandboxFiles: List<String> = emptyList(),
    val shellOutput: String = "OpenShell Sandbox ready on Android.\nType a command such as: ls -la",
    val isRunning: Boolean = false,
    val isOnline: Boolean = false,
    val geminiAppInstalled: Boolean = false,
    val nvidiaKeyConfigured: Boolean = false,
    val vaultSlots: List<VaultSlotStatus> = emptyList(),
    val nativeLlamaAvailable: Boolean = false,
    val voiceRepliesEnabled: Boolean = true,
    val isLiveCallActive: Boolean = false,
    val callDurationSeconds: Int = 0,
    val statusBanner: String? = null
)

class NocaViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("noca_pocket_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val keyVault = SecureKeyVault(application)
    private val router = NocaModelRouter(application, keyVault)
    private val sandbox = OpenShellSandbox(application)
    private val voiceController = NocaVoiceController(application)
    private var activeRunJob: Job? = null
    private var callTimerJob: Job? = null
    private var callRearmJob: Job? = null

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<NocaUiState> = _uiState.asStateFlow()

    val accessibilityConnected: StateFlow<Boolean> = NocaAccessibilityService.isConnected
    val accessibilityState: StateFlow<AccessibilityConnectionState> = NocaAccessibilityService.connectionState
    val activePackage: StateFlow<String> = NocaAccessibilityService.activePackage
    val isSpeaking: StateFlow<Boolean> = voiceController.isSpeaking
    val voicePhase: StateFlow<VoicePhase> = voiceController.voicePhase
    val partialTranscript: StateFlow<String> = voiceController.partialTranscript
    val voiceRms: StateFlow<Float> = voiceController.rmsLevel
    val voiceError: StateFlow<String?> = voiceController.voiceError

    init {
        refreshAccessibilityStatus()
    }

    fun refreshAccessibilityStatus() {
        val state = NocaAccessibilityService.refreshConnectionStatus(getApplication())
        if (state == AccessibilityConnectionState.CONNECTED) {
            _uiState.update { prev ->
                if (prev.statusBanner?.contains("Accessibility", ignoreCase = true) == true) {
                    prev.copy(statusBanner = "Phone control connected and ready.")
                } else prev
            }
        }
    }

    fun testAccessibilityControl() {
        val status = NocaAccessibilityService.refreshConnectionStatus(getApplication())
        val svc = NocaAccessibilityService.instance
        if (status != AccessibilityConnectionState.CONNECTED || svc == null) {
            val msg = if (status == AccessibilityConnectionState.ENABLED_WAITING_BIND) {
                "NOCA Pocket is turned ON in Settings, but Android hasn't bound it yet. Toggle it OFF and back ON in Accessibility Settings."
            } else {
                "Accessibility service is still off. Enable NOCA Pocket in Android Accessibility Settings."
            }
            _uiState.update { it.copy(statusBanner = msg) }
            return
        }
        val pkg = svc.currentForegroundPackage()
        val count = svc.captureUiTree(40).size
        _uiState.update {
            it.copy(
                statusBanner = "Live phone control verified: reading $count screen elements in $pkg."
            )
        }
    }

    fun dismissStatusBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun cancelActiveRun() {
        activeRunJob?.cancel()
        activeRunJob = null
        voiceController.setThinking(false)
        _uiState.update {
            it.copy(
                isRunning = false,
                statusBanner = "Stopped current action."
            )
        }
        if (_uiState.value.isLiveCallActive) {
            scheduleLiveCallListen(delayMs = 300L)
        }
    }

    fun isInlineVoiceAvailable(): Boolean = voiceController.isInlineRecognitionAvailable()

    fun buildVoiceInputIntent(): Intent =
        voiceController.buildListenIntent(preferOffline = !router.isDeviceOnline())

    fun startLiveCall(): Boolean {
        if (!voiceController.isInlineRecognitionAvailable()) {
            return false
        }
        voiceController.clearError()
        _uiState.update {
            it.copy(
                isLiveCallActive = true,
                voiceRepliesEnabled = true,
                callDurationSeconds = 0
            )
        }
        startCallTimer()
        listenNextLiveCallTurn()
        return true
    }

    fun endLiveCall(announce: Boolean = false) {
        callTimerJob?.cancel()
        callTimerJob = null
        callRearmJob?.cancel()
        callRearmJob = null
        activeRunJob?.cancel()
        activeRunJob = null
        voiceController.setThinking(false)
        voiceController.stopListening(commitPartialIfPresent = false)
        if (!announce) {
            voiceController.stopSpeaking()
        }
        _uiState.update {
            it.copy(
                isLiveCallActive = false,
                isRunning = false,
                callDurationSeconds = 0
            )
        }
        if (announce) {
            voiceController.speakReply("Call ended.")
        }
    }

    fun interruptLiveCallAndListen() {
        if (!_uiState.value.isLiveCallActive) {
            startLiveCall()
            return
        }
        callRearmJob?.cancel()
        voiceController.stopSpeaking()
        if (voiceController.voicePhase.value == VoicePhase.LISTENING) {
            voiceController.stopListening(commitPartialIfPresent = true)
        } else {
            listenNextLiveCallTurn()
        }
    }

    private fun startCallTimer() {
        callTimerJob?.cancel()
        callTimerJob = viewModelScope.launch {
            while (isActive && _uiState.value.isLiveCallActive) {
                delay(1000L)
                if (_uiState.value.isLiveCallActive) {
                    _uiState.update { it.copy(callDurationSeconds = it.callDurationSeconds + 1) }
                }
            }
        }
    }

    private fun scheduleLiveCallListen(delayMs: Long = 350L) {
        callRearmJob?.cancel()
        callRearmJob = viewModelScope.launch {
            delay(delayMs)
            if (_uiState.value.isLiveCallActive && !_uiState.value.isRunning) {
                listenNextLiveCallTurn()
            }
        }
    }

    private fun listenNextLiveCallTurn() {
        if (!_uiState.value.isLiveCallActive) return
        voiceController.startInlineListening(
            preferOffline = !router.isDeviceOnline(),
            onSilenceOrNoMatch = {
                // Keep the live call connected smoothly while the user thinks
                if (_uiState.value.isLiveCallActive && !_uiState.value.isRunning) {
                    scheduleLiveCallListen(delayMs = 500L)
                }
            },
            onFinalResult = { spoken ->
                val cleaned = spoken.trim()
                if (cleaned.isEmpty()) {
                    scheduleLiveCallListen(delayMs = 400L)
                } else if (isHangUpCommand(cleaned)) {
                    endLiveCall(announce = true)
                } else {
                    runAgentTask(cleaned, fromVoice = true)
                }
            }
        )
    }

    private fun isHangUpCommand(spoken: String): Boolean {
        val norm = spoken.lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()
        return norm in setOf(
            "end call",
            "hang up",
            "stop call",
            "end the call",
            "goodbye",
            "bye",
            "bye noca",
            "stop listening",
            "disconnect"
        )
    }

    fun toggleVoiceReplies() {
        _uiState.update { prev ->
            val enabled = !prev.voiceRepliesEnabled
            prefs.edit().putBoolean("voiceRepliesEnabled", enabled).apply()
            if (!enabled) voiceController.stopSpeaking()
            prev.copy(voiceRepliesEnabled = enabled)
        }
    }

    fun speakText(text: String) {
        voiceController.speakReply(text)
    }

    fun stopSpeaking() {
        voiceController.stopSpeaking()
    }

    fun clearVoiceError() {
        voiceController.clearError()
    }

    override fun onCleared() {
        callTimerJob?.cancel()
        callRearmJob?.cancel()
        voiceController.release()
        super.onCleared()
    }

    private fun loadInitialState(): NocaUiState {
        val ctx = getApplication<Application>()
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
            geminiAppInstalled = GeminiAppBridge.isGeminiAppInstalled(ctx),
            nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
            vaultSlots = keyVault.getStatusSnapshot(),
            nativeLlamaAvailable = NativeLlamaBridge.isNativeLibraryAvailable(),
            voiceRepliesEnabled = prefs.getBoolean("voiceRepliesEnabled", true)
        )
    }

    fun saveVaultSecret(slot: VaultSecretSlot, rawValue: String) {
        val result = keyVault.saveSecret(slot, rawValue)
        _uiState.update { prev ->
            prev.copy(
                nvidiaKeyConfigured = keyVault.isConfigured(VaultSecretSlot.NVIDIA),
                vaultSlots = keyVault.getStatusSnapshot(),
                statusBanner = result.fold(
                    onSuccess = { "Encrypted & saved ${slot.displayName} in Android Keystore Vault." },
                    onFailure = { err -> err.message ?: "Unable to save credential." }
                )
            )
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
            val next = prev.copy(aliases = prev.aliases.copy(planning = modelId))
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
        val ctx = getApplication<Application>()
        val result = GeminiAppBridge.launchGeminiApp(ctx)
        _uiState.update {
            it.copy(
                geminiAppInstalled = GeminiAppBridge.isGeminiAppInstalled(ctx),
                statusBanner = result.getOrElse { err -> "Could not open Gemini app: ${err.message}" }
            )
        }
    }

    fun launchGeminiVoice() {
        val ctx = getApplication<Application>()
        val result = GeminiAppBridge.launchGeminiVoiceAssistant(ctx)
        _uiState.update {
            it.copy(statusBanner = result.getOrElse { err -> "Voice assistant unavailable: ${err.message}" })
        }
    }

    fun handoffToGemini(prompt: String) {
        val ctx = getApplication<Application>()
        val result = GeminiAppBridge.handoffPromptToGemini(ctx, prompt)
        _uiState.update {
            it.copy(statusBanner = result.getOrElse { err -> "Gemini handoff failed: ${err.message}" })
        }
    }

    fun importGgufFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            var displayName = "imported-model.gguf"
            var sizeBytes = 0L

            ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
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

            ctx.contentResolver.openInputStream(uri)?.use { input ->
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
        activeRunJob?.cancel()
        activeRunJob = viewModelScope.launch {
            voiceController.setThinking(true)
            _uiState.update { it.copy(isRunning = true, isOnline = router.isDeviceOnline()) }

            val ctx = getApplication<Application>()
            val installedApps = withContext(Dispatchers.IO) {
                NocaAccessibilityService.listInstalledAppNames(ctx, 60)
            }

            val runId = "run-${System.currentTimeMillis()}"
            val allExecutedSteps = mutableListOf<AgentStep>()
            val newAudits = mutableListOf<AuditEntry>()
            val previousActions = mutableListOf<String>()

            var latestBackend = "On-Device"
            var latestModel = "Nemotron-Mini-4B-Instruct"
            var latestAlias = "noca/planning"
            var latestResponse = "Done."

            val maxTurns = 5
            var turn = 0
            while (turn < maxTurns) {
                turn += 1
                val current = _uiState.value
                val liveScreen = NocaAccessibilityService.instance?.formatUiTreeForModel(50).orEmpty()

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
                    cloudBridgeUrl = current.cloudBridgeUrl
                )

                latestBackend = plan.backendLabel
                latestModel = plan.modelName
                latestAlias = plan.aliasUsed
                latestResponse = plan.finalResponse

                var awaitingApproval = false
                for (rawStep in plan.steps) {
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
                delay(500)
            }

            // If an app launch failed, reflect the real message naturally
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

            voiceController.setThinking(false)
            _uiState.update { prev ->
                prev.copy(
                    isRunning = false,
                    runs = (listOf(run) + prev.runs).take(25),
                    auditLog = (newAudits + prev.auditLog).take(60),
                    sandboxFiles = sandbox.listSandboxedFiles().map {
                        it.relativeTo(sandbox.sandboxRoot).path
                    }
                )
            }

            val inCall = _uiState.value.isLiveCallActive
            val shouldSpeak = _uiState.value.voiceRepliesEnabled || inCall || fromVoice
            if (shouldSpeak) {
                voiceController.speakReply(run.finalResponse) {
                    if (_uiState.value.isLiveCallActive && !_uiState.value.isRunning) {
                        scheduleLiveCallListen(delayMs = 350L)
                    }
                }
            } else if (inCall) {
                scheduleLiveCallListen(delayMs = 350L)
            }
        }
    }

    fun approveStep(runId: String, stepId: String) {
        viewModelScope.launch {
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
        viewModelScope.launch {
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
        val ctx = getApplication<Application>()
        return when (step.type) {
            AgentActionType.OBSERVE -> {
                val svc = NocaAccessibilityService.instance
                if (svc != null) {
                    val pkg = svc.currentForegroundPackage()
                    val nodes = svc.captureUiTree(40)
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
                    NocaAccessibilityService.launchAppByNameOrPackage(ctx, target)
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
                GeminiAppBridge.handoffPromptToGemini(ctx, payload)
                    .getOrElse { "Gemini handoff failed: ${it.message}" }
            }

            AgentActionType.UI_TAP -> {
                val svc = NocaAccessibilityService.instance
                if (svc == null) {
                    "Enable Accessibility in Android Settings so I can tap buttons."
                } else {
                    val tapped = (!step.target.isNullOrBlank() && svc.tapNodeByText(step.target)) ||
                        (step.tapX != null && step.tapY != null && svc.dispatchTapGesture(step.tapX, step.tapY))
                    if (tapped) {
                        delay(550)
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
                } else if (svc.typeText(text, step.target, submit = shouldSubmit)) {
                    delay(450)
                    "Typed \"$text\"."
                } else if (svc.tapNodeByText(step.target ?: "Search")) {
                    delay(550)
                    if (svc.typeText(text, step.target, submit = shouldSubmit)) {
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
}
