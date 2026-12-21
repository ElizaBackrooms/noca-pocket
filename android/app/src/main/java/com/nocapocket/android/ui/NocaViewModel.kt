package com.nocapocket.android.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import com.nocapocket.android.agent.AccessibilityConnectionState
import com.nocapocket.android.agent.AccessibilityDiagnostics
import com.nocapocket.android.agent.NocaAgentCoordinator
import com.nocapocket.android.agent.VoicePhase
import com.nocapocket.android.model.AgentRun
import com.nocapocket.android.model.AuditEntry
import com.nocapocket.android.model.ExecutionMode
import com.nocapocket.android.model.ModelEntry
import com.nocapocket.android.model.NetworkPolicyMode
import com.nocapocket.android.model.OpenShellPolicy
import com.nocapocket.android.model.RouterAliases
import com.nocapocket.android.security.VaultSecretSlot
import com.nocapocket.android.security.VaultSlotStatus
import kotlinx.coroutines.flow.StateFlow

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

/**
 * Thin Activity-lifecycle ViewModel delegating directly to the Application-scoped
 * NocaAgentCoordinator so background multi-turn tasks and Live Call stay alive
 * even if Android recreates or destroys MainActivity while controlling other apps.
 */
class NocaViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator: NocaAgentCoordinator = NocaAgentCoordinator.getInstance(application)

    val uiState: StateFlow<NocaUiState> = coordinator.uiState
    val accessibilityConnected: StateFlow<Boolean> = coordinator.accessibilityConnected
    val accessibilityState: StateFlow<AccessibilityConnectionState> = coordinator.accessibilityState
    val diagnostics: StateFlow<AccessibilityDiagnostics> = coordinator.diagnostics
    val activePackage: StateFlow<String> = coordinator.activePackage
    val isSpeaking: StateFlow<Boolean> = coordinator.isSpeaking
    val voicePhase: StateFlow<VoicePhase> = coordinator.voicePhase
    val partialTranscript: StateFlow<String> = coordinator.partialTranscript
    val voiceRms: StateFlow<Float> = coordinator.voiceRms
    val voiceError: StateFlow<String?> = coordinator.voiceError

    fun refreshAccessibilityStatus() = coordinator.refreshAccessibilityStatus()
    fun testAccessibilityControl() = coordinator.testAccessibilityControl()
    fun dismissStatusBanner() = coordinator.dismissStatusBanner()
    fun cancelActiveRun() = coordinator.cancelActiveRun()
    fun isInlineVoiceAvailable(): Boolean = coordinator.isInlineVoiceAvailable()
    fun buildVoiceInputIntent(): Intent = coordinator.buildVoiceInputIntent()
    fun startLiveCall(): Boolean = coordinator.startLiveCall()
    fun endLiveCall(announce: Boolean = false) = coordinator.endLiveCall(announce)
    fun interruptLiveCallAndListen() = coordinator.interruptLiveCallAndListen()
    fun toggleVoiceReplies() = coordinator.toggleVoiceReplies()
    fun speakText(text: String) = coordinator.speakText(text)
    fun stopSpeaking() = coordinator.stopSpeaking()
    fun clearVoiceError() = coordinator.clearVoiceError()
    fun saveVaultSecret(slot: VaultSecretSlot, rawValue: String) = coordinator.saveVaultSecret(slot, rawValue)
    fun testVaultSlot(slot: VaultSecretSlot) = coordinator.testVaultSlot(slot)
    fun clearVaultSecret(slot: VaultSecretSlot) = coordinator.clearVaultSecret(slot)
    fun wipeAllVaultSecrets() = coordinator.wipeAllVaultSecrets()
    fun setExecutionMode(mode: ExecutionMode) = coordinator.setExecutionMode(mode)
    fun updatePolicy(transform: (OpenShellPolicy) -> OpenShellPolicy) = coordinator.updatePolicy(transform)
    fun setNetworkMode(networkMode: NetworkPolicyMode) = coordinator.setNetworkMode(networkMode)
    fun updatePlanningAlias(modelId: String) = coordinator.updatePlanningAlias(modelId)
    fun updateEndpoints(localUrl: String, localModel: String, cloudUrl: String) =
        coordinator.updateEndpoints(localUrl, localModel, cloudUrl)
    fun openGeminiApp() = coordinator.openGeminiApp()
    fun launchGeminiVoice() = coordinator.launchGeminiVoice()
    fun handoffToGemini(prompt: String) = coordinator.handoffToGemini(prompt)
    fun importGgufFromUri(uri: Uri) = coordinator.importGgufFromUri(uri)
    fun runAgentTask(prompt: String, fromVoice: Boolean = false) = coordinator.runAgentTask(prompt, fromVoice)
    fun approveStep(runId: String, stepId: String) = coordinator.approveStep(runId, stepId)
    fun rejectStep(runId: String, stepId: String) = coordinator.rejectStep(runId, stepId)
    fun executeShellCli(command: String) = coordinator.executeShellCli(command)
}
