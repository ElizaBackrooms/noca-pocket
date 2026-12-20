package com.nocapocket.android.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nocapocket.android.agent.GeminiAppBridge
import com.nocapocket.android.agent.NocaAccessibilityService
import com.nocapocket.android.agent.NocaVoiceController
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
    val voiceRepliesEnabled: Boolean = false,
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

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<NocaUiState> = _uiState.asStateFlow()

    val accessibilityConnected: StateFlow<Boolean> = NocaAccessibilityService.isConnected
    val activePackage: StateFlow<String> = NocaAccessibilityService.activePackage
    val isSpeaking: StateFlow<Boolean> = voiceController.isSpeaking

    fun cancelActiveRun() {
        activeRunJob?.cancel()
        activeRunJob = null
        _uiState.update {
            it.copy(
                isRunning = false,
                statusBanner = "Stopped active phone control session."
            )
        }
    }

    fun buildVoiceInputIntent(): Intent = voiceController.buildListenIntent()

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

    override fun onCleared() {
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
            voiceRepliesEnabled = prefs.getBoolean("voiceRepliesEnabled", false)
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

    fun runAgentTask(prompt: String) {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) return

        activeRunJob?.cancel()
        activeRunJob = viewModelScope.launch {
            _uiState.update { it.copy(isRunning = true, isOnline = router.isDeviceOnline()) }
            val current = _uiState.value
            val liveScreen = NocaAccessibilityService.instance?.formatUiTreeForModel(40).orEmpty()

            val plan = router.planTask(
                prompt = cleaned,
                mode = current.mode,
                aliases = current.aliases,
                models = current.models,
                policy = current.policy,
                localEndpointUrl = current.localEndpointUrl,
                localModelId = current.localModelId,
                screenSnapshot = liveScreen,
                cloudBridgeUrl = current.cloudBridgeUrl
            )

            val newAudits = mutableListOf<AuditEntry>()
            val executedSteps = plan.steps.map { step ->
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

                when (eval.decision) {
                    PolicyDecision.BLOCKED -> step.copy(
                        policyDecision = eval.decision,
                        policyReason = eval.reason,
                        status = StepStatus.BLOCKED
                    )

                    PolicyDecision.REQUIRES_APPROVAL -> step.copy(
                        policyDecision = eval.decision,
                        policyReason = eval.reason,
                        status = StepStatus.AWAITING_APPROVAL
                    )

                    PolicyDecision.ALLOWED -> {
                        val output = executeStepOnAndroid(step, current.policy)
                        // Brief pause between UI steps so Android windows & animations settle
                        if (step.type in setOf(
                                AgentActionType.APP_LAUNCH,
                                AgentActionType.UI_TAP,
                                AgentActionType.UI_TYPE,
                                AgentActionType.UI_SCROLL,
                                AgentActionType.GLOBAL_NAV
                            )
                        ) {
                            delay(450)
                        }
                        step.copy(
                            policyDecision = eval.decision,
                            policyReason = eval.reason,
                            status = StepStatus.COMPLETED,
                            output = output
                        )
                    }
                }
            }

            val run = AgentRun(
                id = "run-${System.currentTimeMillis()}",
                prompt = cleaned,
                backendLabel = plan.backendLabel,
                modelName = plan.modelName,
                aliasUsed = plan.aliasUsed,
                steps = executedSteps,
                finalResponse = plan.finalResponse
            )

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
            if (_uiState.value.voiceRepliesEnabled) {
                voiceController.speakReply(run.finalResponse)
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
                    val nodes = svc.captureUiTree(25)
                    "Observed ${nodes.size} UI nodes in ${NocaAccessibilityService.activePackage.value}."
                } else {
                    "Accessibility service not enabled yet; observed app sandbox context."
                }
            }

            AgentActionType.PLAN -> "Generated native Android controller execution plan."

            AgentActionType.APP_LAUNCH -> withContext(Dispatchers.Main) {
                val target = step.target ?: android.provider.Settings.ACTION_SETTINGS
                NocaAccessibilityService.launchAppByNameOrPackage(ctx, target)
                    .getOrElse { "Could not launch $target: ${it.message}" }
            }

            AgentActionType.GEMINI_HANDOFF -> withContext(Dispatchers.Main) {
                val payload = step.fileContent ?: step.detail
                GeminiAppBridge.handoffPromptToGemini(ctx, payload)
                    .getOrElse { "Gemini handoff failed: ${it.message}" }
            }

            AgentActionType.UI_TAP -> {
                val svc = NocaAccessibilityService.instance
                if (svc == null) {
                    "Enable NOCA Pocket Accessibility Service in Android Settings to dispatch live taps."
                } else if (!step.target.isNullOrBlank() && svc.tapNodeByText(step.target)) {
                    "Tapped \"${step.target}\" via AccessibilityService."
                } else if (step.tapX != null && step.tapY != null && svc.dispatchTapGesture(step.tapX, step.tapY)) {
                    "Tapped screen coordinates (${step.tapX.toInt()}, ${step.tapY.toInt()})."
                } else {
                    "Target \"${step.target ?: "element"}\" not found on current screen."
                }
            }

            AgentActionType.UI_TYPE -> {
                val svc = NocaAccessibilityService.instance
                val text = step.textInput ?: step.fileContent ?: ""
                if (svc == null) {
                    "Enable NOCA Pocket Accessibility Service to type into apps."
                } else if (text.isBlank()) {
                    "No text provided to enter."
                } else if (svc.typeText(text, step.target)) {
                    "Entered text into ${step.target ?: "active input field"}."
                } else {
                    "No editable field found on screen for typing."
                }
            }

            AgentActionType.UI_SCROLL -> {
                val svc = NocaAccessibilityService.instance
                val dir = step.target ?: "down"
                if (svc != null && svc.scrollScreen(dir)) {
                    "Scrolled screen $dir via touch gesture."
                } else {
                    "Enable Accessibility Service to scroll ($dir)."
                }
            }

            AgentActionType.WAIT -> {
                val ms = step.target?.toLongOrNull()?.coerceIn(150L, 4000L) ?: 800L
                delay(ms)
                "Waited ${ms}ms for Android UI."
            }

            AgentActionType.GLOBAL_NAV -> {
                val svc = NocaAccessibilityService.instance
                val target = step.target ?: "home"
                if (svc != null && svc.navigateGlobal(target)) {
                    "Dispatched Android global navigation: $target"
                } else {
                    "Enable Accessibility Service to execute global navigation ($target)."
                }
            }

            AgentActionType.FILE_WRITE -> {
                val target = step.target ?: "documents/output.txt"
                val content = step.fileContent ?: step.detail
                sandbox.writeSandboxedFile(target, content, policy).fold(
                    onSuccess = { file -> "Wrote ${file.length()} bytes to ${file.relativeTo(sandbox.sandboxRoot).path}" },
                    onFailure = { err -> "Write blocked: ${err.message}" }
                )
            }

            AgentActionType.SHELL_EXEC -> {
                val res = sandbox.runSandboxedShell(step.command ?: "ls", policy)
                res.output
            }

            AgentActionType.RESPOND -> "Delivered execution summary."
        }
    }
}
