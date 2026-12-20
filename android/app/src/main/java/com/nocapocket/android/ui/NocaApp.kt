package com.nocapocket.android.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.VolumeUp
import android.app.Activity
import android.speech.RecognizerIntent
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.nocapocket.android.model.ExecutionMode
import com.nocapocket.android.model.NetworkPolicyMode
import com.nocapocket.android.model.StepStatus
import com.nocapocket.android.security.VaultSecretSlot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NocaApp(
    viewModel: NocaViewModel,
    onScreenSecurityChanged: (Boolean) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val accessibilityConnected by viewModel.accessibilityConnected.collectAsState()
    val activePackage by viewModel.activePackage.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    // Protect API Key Vault tab against screenshots and Recents thumbnails via FLAG_SECURE
    DisposableEffect(selectedTab) {
        onScreenSecurityChanged(selectedTab == 1)
        onDispose { onScreenSecurityChanged(false) }
    }

    val tabs = listOf(
        Triple("Agent", Icons.Outlined.SmartToy, "Agent Studio"),
        Triple("Router", Icons.Outlined.Memory, "Model Router"),
        Triple("Sandbox", Icons.Outlined.Security, "OpenShell Sandbox"),
        Triple("Device", Icons.Outlined.Smartphone, "Android Controller")
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "NOCA Pocket · ${tabs[selectedTab].third}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, (label, icon, _) ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> AgentTab(
                state = state,
                accessibilityConnected = accessibilityConnected,
                modifier = Modifier.padding(innerPadding),
                onModeChange = viewModel::setExecutionMode,
                onRunTask = viewModel::runAgentTask,
                onStopTask = viewModel::cancelActiveRun,
                onApprove = viewModel::approveStep,
                onReject = viewModel::rejectStep,
                onHandoffToGemini = viewModel::handoffToGemini,
                onBuildVoiceIntent = viewModel::buildVoiceInputIntent,
                onToggleVoiceReplies = viewModel::toggleVoiceReplies,
                onSpeakText = viewModel::speakText
            )

            1 -> RouterTab(
                state = state,
                modifier = Modifier.padding(innerPadding),
                onSelectPlanningModel = viewModel::updatePlanningAlias,
                onSaveEndpoints = viewModel::updateEndpoints,
                onImportGguf = viewModel::importGgufFromUri,
                onSaveVaultSecret = viewModel::saveVaultSecret,
                onClearVaultSecret = viewModel::clearVaultSecret,
                onWipeVault = viewModel::wipeAllVaultSecrets
            )

            2 -> SandboxTab(
                state = state,
                modifier = Modifier.padding(innerPadding),
                onNetworkMode = viewModel::setNetworkMode,
                onToggleUi = { viewModel.updatePolicy { p -> p.copy(allowUiAutomation = !p.allowUiAutomation) } },
                onToggleShell = { viewModel.updatePolicy { p -> p.copy(allowShellExec = !p.allowShellExec) } },
                onToggleDestructive = { viewModel.updatePolicy { p -> p.copy(requireApprovalForDestructive = !p.requireApprovalForDestructive) } },
                onRunShell = viewModel::executeShellCli
            )

            3 -> DeviceControllerTab(
                state = state,
                accessibilityConnected = accessibilityConnected,
                activePackage = activePackage,
                modifier = Modifier.padding(innerPadding),
                onOpenGemini = viewModel::openGeminiApp,
                onLaunchGeminiVoice = viewModel::launchGeminiVoice,
                onHandoffToGemini = viewModel::handoffToGemini
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentTab(
    state: NocaUiState,
    accessibilityConnected: Boolean,
    modifier: Modifier,
    onModeChange: (ExecutionMode) -> Unit,
    onRunTask: (String) -> Unit,
    onStopTask: () -> Unit,
    onApprove: (String, String) -> Unit,
    onReject: (String, String) -> Unit,
    onHandoffToGemini: (String) -> Unit,
    onBuildVoiceIntent: () -> Intent,
    onToggleVoiceReplies: () -> Unit,
    onSpeakText: (String) -> Unit
) {
    val context = LocalContext.current
    var prompt by remember { mutableStateOf("") }
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                prompt = if (prompt.isBlank()) spoken else "$prompt $spoken"
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!accessibilityConnected) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Enable Full Phone Control",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Turn on NOCA Pocket in Android Accessibility Settings so the agent can read screens, open apps, tap buttons, type, and scroll on your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        ) {
                            Text("Open Accessibility Settings")
                        }
                    }
                }
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (state.isOnline) "Online · Hybrid routing available" else "Offline · On-device mode",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ExecutionMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = state.mode == mode,
                                onClick = { onModeChange(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ExecutionMode.entries.size)
                            ) {
                                Text(mode.label)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("Android Agent Task") },
                        placeholder = { Text("Open Settings, hand off to Gemini app, or write a report...") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Speak replies",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Switch(
                                checked = state.voiceRepliesEnabled,
                                onCheckedChange = { onToggleVoiceReplies() }
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching { voiceLauncher.launch(onBuildVoiceIntent()) }
                            }
                        ) {
                            Icon(Icons.Outlined.Mic, contentDescription = "Voice input")
                            Spacer(modifier = Modifier.padding(2.dp))
                            Text("Voice")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        if (state.isRunning) {
                            OutlinedButton(onClick = onStopTask) {
                                Text("Stop Takeover")
                            }
                        } else {
                            OutlinedButton(
                                enabled = prompt.isNotBlank(),
                                onClick = { onHandoffToGemini(prompt) }
                            ) {
                                Text("Gemini App")
                            }
                        }
                        Button(
                            enabled = !state.isRunning && prompt.isNotBlank(),
                            onClick = {
                                onRunTask(prompt)
                                prompt = ""
                            }
                        ) {
                            Text(if (state.isRunning) "Controlling..." else "Run Agent")
                        }
                    }
                }
            }
        }

        items(state.runs, key = { it.id }) { run ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${run.aliasUsed} · ${run.modelName} · ${run.backendLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = run.prompt,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    HorizontalDivider()
                    run.steps.forEach { step ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${step.index}. ${step.title} — ${step.status.name}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                            step.output?.let { out ->
                                Text(
                                    text = out,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (step.status == StepStatus.AWAITING_APPROVAL) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { onApprove(run.id, step.id) }) {
                                        Text("Approve")
                                    }
                                    OutlinedButton(onClick = { onReject(run.id, step.id) }) {
                                        Text("Reject")
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = run.finalResponse,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { onSpeakText(run.finalResponse) }) {
                            Icon(Icons.Outlined.VolumeUp, contentDescription = "Listen to reply")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouterTab(
    state: NocaUiState,
    modifier: Modifier,
    onSelectPlanningModel: (String) -> Unit,
    onSaveEndpoints: (String, String, String) -> Unit,
    onImportGguf: (android.net.Uri) -> Unit,
    onSaveVaultSecret: (VaultSecretSlot, String) -> Unit,
    onClearVaultSecret: (VaultSecretSlot) -> Unit,
    onWipeVault: () -> Unit
) {
    var localUrl by remember(state.localEndpointUrl) { mutableStateOf(state.localEndpointUrl) }
    var localModel by remember(state.localModelId) { mutableStateOf(state.localModelId) }
    var cloudUrl by remember(state.cloudBridgeUrl) { mutableStateOf(state.cloudBridgeUrl) }
    var selectedSlot by remember { mutableStateOf(VaultSecretSlot.NVIDIA) }
    var secretDraft by remember { mutableStateOf("") }

    val ggufPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportGguf(uri)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Hardware-Backed API Key Vault (Android Keystore AES-256)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Keys are encrypted on-device with Android Keystore AES-256-GCM, excluded from cloud backup, and protected by FLAG_SECURE against screen capture. Saved values are write-only and never displayed again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    state.vaultSlots.forEach { status ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(status.slot.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "${status.maskedPreview} · ${status.sourceLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = {
                                    selectedSlot = status.slot
                                    secretDraft = ""
                                }) {
                                    Text(if (selectedSlot == status.slot) "Editing" else "Set")
                                }
                                if (status.configured && status.sourceLabel.contains("Vault")) {
                                    OutlinedButton(onClick = { onClearVaultSecret(status.slot) }) {
                                        Text("Clear")
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    OutlinedTextField(
                        value = secretDraft,
                        onValueChange = { secretDraft = it },
                        label = { Text("Enter ${selectedSlot.displayName}") },
                        placeholder = { Text("Starts with ${selectedSlot.hintPrefix}...") },
                        visualTransformation = if (selectedSlot == VaultSecretSlot.CUSTOM_URL) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            enabled = secretDraft.isNotBlank(),
                            onClick = {
                                onSaveVaultSecret(selectedSlot, secretDraft)
                                secretDraft = ""
                            }
                        ) {
                            Text("Encrypt & Save")
                        }
                        OutlinedButton(onClick = onWipeVault) {
                            Text("Wipe Vault")
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "On-Device, NVIDIA NIM (1M) & Cloud Models",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "NVIDIA Build API: ${if (state.nvidiaKeyConfigured) "Encrypted in Keystore Vault" else "Add NVIDIA_API_KEY in Vault above"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = { ggufPicker.launch(arrayOf("*/*")) }) {
                        Text("Import Local .gguf Checkpoint")
                    }
                    state.models.forEach { model ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(model.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "${model.family} · ${model.contextWindow} ctx · ${if (model.cachedOffline) "Offline Ready" else "Cloud"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(onClick = { onSelectPlanningModel(model.id) }) {
                                Text(if (state.aliases.planning == model.id) "Active" else "Route")
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Local Termux & Cloud Endpoints", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = localUrl,
                        onValueChange = { localUrl = it },
                        label = { Text("Local OpenAI Endpoint (Termux / Ollama)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = localModel,
                        onValueChange = { localModel = it },
                        label = { Text("Local Model ID") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = cloudUrl,
                        onValueChange = { cloudUrl = it },
                        label = { Text("Optional NOCA Cloud Bridge URL") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = { onSaveEndpoints(localUrl, localModel, cloudUrl) }) {
                        Text("Save Endpoints")
                    }
                }
            }
        }
    }
}

@Composable
private fun SandboxTab(
    state: NocaUiState,
    modifier: Modifier,
    onNetworkMode: (NetworkPolicyMode) -> Unit,
    onToggleUi: () -> Unit,
    onToggleShell: () -> Unit,
    onToggleDestructive: () -> Unit,
    onRunShell: (String) -> Unit
) {
    var cmd by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("OpenShell Policy Guardrails", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    NetworkPolicyMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mode.label, style = MaterialTheme.typography.bodyMedium)
                                Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = { onNetworkMode(mode) }) {
                                Text(if (state.policy.networkMode == mode) "Selected" else "Use")
                            }
                        }
                    }
                    HorizontalDivider()
                    PolicyToggleRow("Accessibility UI Automation", state.policy.allowUiAutomation, onToggleUi)
                    PolicyToggleRow("Sandboxed Shell Execution", state.policy.allowShellExec, onToggleShell)
                    PolicyToggleRow("Require Approval for Destructive Shell", state.policy.requireApprovalForDestructive, onToggleDestructive)
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Native OpenShell CLI", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = state.shellOutput,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    OutlinedTextField(
                        value = cmd,
                        onValueChange = { cmd = it },
                        label = { Text("Command") },
                        placeholder = { Text("ls -la sandbox documents") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        enabled = cmd.isNotBlank(),
                        onClick = {
                            onRunShell(cmd)
                            cmd = ""
                        }
                    ) {
                        Text("Execute")
                    }
                }
            }
        }
    }
}

@Composable
private fun PolicyToggleRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun DeviceControllerTab(
    state: NocaUiState,
    accessibilityConnected: Boolean,
    activePackage: String,
    modifier: Modifier,
    onOpenGemini: () -> Unit,
    onLaunchGeminiVoice: () -> Unit,
    onHandoffToGemini: (String) -> Unit
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Google Gemini Phone App Bridge", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (state.geminiAppInstalled) {
                            "Installed · Ready to launch or hand off prompts to com.google.android.apps.bard"
                        } else {
                            "Install Google Gemini from Play Store for direct intent handoff (share sheet fallback available)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenGemini) {
                            Text("Open Gemini App")
                        }
                        OutlinedButton(onClick = onLaunchGeminiVoice) {
                            Text("Voice Assist")
                        }
                    }
                    OutlinedButton(onClick = {
                        onHandoffToGemini("Summarize my current NOCA Pocket Android sandbox state and suggest next actions.")
                    }) {
                        Text("Test Prompt Handoff to Gemini")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Android Accessibility Target Controller", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (accessibilityConnected) {
                            "Connected · Active package: $activePackage"
                        } else {
                            "Disconnected · Enable NOCA Pocket Controller in Android Accessibility Settings to allow live UI observation and taps."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = {
                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    }) {
                        Text("Open Android Accessibility Settings")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Native Runtime Telemetry", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "llama.cpp JNI library: ${if (state.nativeLlamaAvailable) "Loaded" else "Not bundled (use Termux 127.0.0.1 or bundle libllama_android.so)"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Sandbox files: ${state.sandboxFiles.size}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    state.sandboxFiles.take(8).forEach { file ->
                        Text(file, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}
