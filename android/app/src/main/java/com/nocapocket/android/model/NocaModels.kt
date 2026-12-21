package com.nocapocket.android.model

import kotlinx.serialization.Serializable

enum class ExecutionMode(val label: String) {
    OFFLINE("Offline"),
    HYBRID("Hybrid"),
    ONLINE("Online")
}

enum class NetworkPolicyMode(val label: String, val description: String) {
    AIR_GAPPED("Air-Gapped Offline", "Blocks all cloud and LAN traffic"),
    LOCAL_LAN("Local LAN Only", "Allows 127.0.0.1 Termux/Ollama and LAN hosts"),
    CLOUD_ALLOWLIST("Cloud Allowlist", "Allows hybrid online cloud routing")
}

enum class ModelProvider {
    ON_DEVICE,
    LOCAL_HTTP,
    CLOUD_GEMINI,
    CLOUD_NVIDIA,
    CLOUD_OPENAI,
    CLOUD_OPENROUTER,
    CLOUD_ANTHROPIC,
    CLOUD_CUSTOM
}

fun ModelProvider.isCloud(): Boolean = when (this) {
    ModelProvider.CLOUD_GEMINI,
    ModelProvider.CLOUD_NVIDIA,
    ModelProvider.CLOUD_OPENAI,
    ModelProvider.CLOUD_OPENROUTER,
    ModelProvider.CLOUD_ANTHROPIC,
    ModelProvider.CLOUD_CUSTOM -> true
    else -> false
}

enum class PolicyDecision {
    ALLOWED,
    REQUIRES_APPROVAL,
    BLOCKED
}

enum class StepStatus {
    PENDING,
    AWAITING_APPROVAL,
    COMPLETED,
    BLOCKED,
    REJECTED
}

enum class AgentActionType {
    OBSERVE,
    PLAN,
    UI_TAP,
    UI_LONG_PRESS,
    UI_TYPE,
    UI_SCROLL,
    WAIT,
    APP_LAUNCH,
    GEMINI_HANDOFF,
    DEVICE_CONTROL,
    OPEN_URL,
    SET_ALARM,
    SET_TIMER,
    SEND_SMS,
    DIAL_PHONE,
    SHELL_EXEC,
    FILE_WRITE,
    GLOBAL_NAV,
    RESPOND
}

@Serializable
data class ModelEntry(
    val id: String,
    val name: String,
    val family: String,
    val quantization: String,
    val sizeGb: Double,
    val ramRequiredGb: Double,
    val provider: ModelProvider,
    val cachedOffline: Boolean,
    val contextWindow: String = "32K",
    val remoteModelId: String? = null,
    val localFilePath: String? = null,
    val endpointUrl: String? = null,
    val license: String = "Apache 2.0"
)

@Serializable
data class RouterAliases(
    val planning: String = "nemotron-mini-4b-q4",
    val general: String = "nemotron-mini-4b-q4",
    val vision: String = "qwen25-vl-3b-q4"
)

@Serializable
data class OpenShellPolicy(
    val networkMode: NetworkPolicyMode = NetworkPolicyMode.CLOUD_ALLOWLIST,
    val allowUiAutomation: Boolean = true,
    val allowShellExec: Boolean = true,
    val allowAppIntents: Boolean = true,
    val requireApprovalForDestructive: Boolean = true,
    val writableRelativeDirs: List<String> = listOf("sandbox", "documents", "tmp")
)

data class AgentStep(
    val id: String,
    val index: Int,
    val type: AgentActionType,
    val title: String,
    val detail: String,
    val target: String? = null,
    val command: String? = null,
    val fileContent: String? = null,
    val textInput: String? = null,
    val tapX: Float? = null,
    val tapY: Float? = null,
    val policyDecision: PolicyDecision = PolicyDecision.ALLOWED,
    val policyReason: String = "",
    val status: StepStatus = StepStatus.PENDING,
    val output: String? = null
)

data class AgentRun(
    val id: String,
    val prompt: String,
    val backendLabel: String,
    val modelName: String,
    val aliasUsed: String,
    val steps: List<AgentStep>,
    val finalResponse: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class AuditEntry(
    val id: String,
    val timestampMs: Long,
    val summary: String,
    val decision: PolicyDecision,
    val reason: String
)

data class UiNodeSummary(
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: String,
    val centerX: Int,
    val centerY: Int,
    val scrollable: Boolean = false,
    val checked: Boolean? = null,
    val focused: Boolean = false
)
