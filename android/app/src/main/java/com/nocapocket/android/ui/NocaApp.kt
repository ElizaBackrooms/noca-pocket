package com.nocapocket.android.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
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
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
import com.nocapocket.android.agent.AccessibilityConnectionState
import com.nocapocket.android.agent.AccessibilityDiagnostics
import com.nocapocket.android.agent.NocaAccessibilityService
import com.nocapocket.android.agent.VoicePhase
import com.nocapocket.android.model.ExecutionMode
import com.nocapocket.android.model.NetworkPolicyMode
import com.nocapocket.android.model.StepStatus
import com.nocapocket.android.security.VaultSecretSlot

private fun formatCallTimer(totalSeconds: Int): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return String.format("%02d:%02d", mins, secs)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NocaApp(
    viewModel: NocaViewModel,
    onScreenSecurityChanged: (Boolean) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val accessibilityState by viewModel.accessibilityState.collectAsState()
    val diagnostics by viewModel.diagnostics.collectAsState()
    val activePackage by viewModel.activePackage.collectAsState()
    val voicePhase by viewModel.voicePhase.collectAsState()
    val partialTranscript by viewModel.partialTranscript.collectAsState()
    val voiceRms by viewModel.voiceRms.collectAsState()
    val voiceError by viewModel.voiceError.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner) {
        val banner = state.statusBanner
        if (!banner.isNullOrBlank()) {
            snackbarHostState.showSnackbar(banner)
            viewModel.dismissStatusBanner()
        }
    }

    // Protect API Key Vault tab against screenshots and Recents thumbnails via FLAG_SECURE
    DisposableEffect(selectedTab) {
        onScreenSecurityChanged(selectedTab == 1)
        onDispose { onScreenSecurityChanged(false) }
    }

    val tabs = listOf(
        Triple("Agent", Icons.Outlined.SmartToy, "Agent Studio"),
        Triple("Router", Icons.Outlined.Memory, "Model Router"),
        Triple("Sandbox", Icons.Outlined.Security, "OpenShell Sandbox"),
        Triple("Device", Icons.Outlined.Smartphone, "Setup & Control")
    )

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                accessibilityState = accessibilityState,
                diagnostics = diagnostics,
                activePackage = activePackage,
                voicePhase = voicePhase,
                partialTranscript = partialTranscript,
                voiceRms = voiceRms,
                voiceError = voiceError,
                modifier = Modifier.padding(innerPadding),
                onModeChange = viewModel::setExecutionMode,
                onRunTask = { promptText, fromVoice -> viewModel.runAgentTask(promptText, fromVoice) },
                onStopTask = viewModel::cancelActiveRun,
                onApprove = viewModel::approveStep,
                onReject = viewModel::rejectStep,
                onHandoffToGemini = viewModel::handoffToGemini,
                onRefreshAccessibility = viewModel::refreshAccessibilityStatus,
                onTestAccessibility = viewModel::testAccessibilityControl,
                onStartLiveCall = viewModel::startLiveCall,
                onEndLiveCall = { viewModel.endLiveCall(announce = false) },
                onInterruptCall = viewModel::interruptLiveCallAndListen,
                onBuildVoiceIntent = viewModel::buildVoiceInputIntent,
                onToggleVoiceReplies = viewModel::toggleVoiceReplies,
                onSpeakText = viewModel::speakText,
                onClearVoiceError = viewModel::clearVoiceError
            )

            1 -> RouterTab(
                state = state,
                modifier = Modifier.padding(innerPadding),
                onSelectPlanningModel = viewModel::updatePlanningAlias,
                onSaveEndpoints = viewModel::updateEndpoints,
                onImportGguf = viewModel::importGgufFromUri,
                onSaveVaultSecret = viewModel::saveVaultSecret,
                onTestVaultSlot = viewModel::testVaultSlot,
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
                accessibilityState = accessibilityState,
                diagnostics = diagnostics,
                activePackage = activePackage,
                modifier = Modifier.padding(innerPadding),
                onOpenGemini = viewModel::openGeminiApp,
                onLaunchGeminiVoice = viewModel::launchGeminiVoice,
                onHandoffToGemini = viewModel::handoffToGemini,
                onRefreshAccessibility = viewModel::refreshAccessibilityStatus,
                onTestAccessibility = viewModel::testAccessibilityControl
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentTab(
    state: NocaUiState,
    accessibilityState: AccessibilityConnectionState,
    diagnostics: AccessibilityDiagnostics,
    activePackage: String,
    voicePhase: VoicePhase,
    partialTranscript: String,
    voiceRms: Float,
    voiceError: String?,
    modifier: Modifier,
    onModeChange: (ExecutionMode) -> Unit,
    onRunTask: (String, Boolean) -> Unit,
    onStopTask: () -> Unit,
    onApprove: (String, String) -> Unit,
    onReject: (String, String) -> Unit,
    onHandoffToGemini: (String) -> Unit,
    onRefreshAccessibility: () -> Unit,
    onTestAccessibility: () -> Unit,
    onStartLiveCall: () -> Boolean,
    onEndLiveCall: () -> Unit,
    onInterruptCall: () -> Unit,
    onBuildVoiceIntent: () -> Intent,
    onToggleVoiceReplies: () -> Unit,
    onSpeakText: (String) -> Unit,
    onClearVoiceError: () -> Unit
) {
    val context = LocalContext.current
    var prompt by remember { mutableStateOf("") }

    val fallbackVoiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                onRunTask(spoken, true)
            }
        }
    }

    fun launchCallOrFallback() {
        onClearVoiceError()
        val started = onStartLiveCall()
        if (!started) {
            runCatching { fallbackVoiceLauncher.launch(onBuildVoiceIntent()) }
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            launchCallOrFallback()
        } else {
            runCatching { fallbackVoiceLauncher.launch(onBuildVoiceIntent()) }
        }
    }

    fun handleStartLiveCallTap() {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val needsNotif = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED

        if (hasMic && !needsNotif) {
            launchCallOrFallback()
        } else {
            val requestList = buildList {
                if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
                if (needsNotif) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray()
            permissionsLauncher.launch(requestList)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (accessibilityState != AccessibilityConnectionState.CONNECTED) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (accessibilityState == AccessibilityConnectionState.ENABLED_WAITING_BIND) {
                                "Accessibility Enabled — Re-Toggle Once to Bind"
                            } else {
                                "Turn On Phone Control (Quick Fix)"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (accessibilityState == AccessibilityConnectionState.ENABLED_WAITING_BIND) {
                                "Android shows NOCA Pocket turned ON in Settings, but stopped the background binding (often due to Battery Optimization or an APK reinstall). Tap 'Unrestricted Battery' below, then open Accessibility Settings and flip NOCA Pocket OFF and back ON once."
                            } else {
                                "1) Tap Accessibility Settings -> Downloaded apps (Pixel) or Installed apps (Samsung) -> tap NOCA Pocket Controller.\n2) If Android 13–15 says 'Restricted setting', tap App Info below -> tap the 3-dot menu top right -> Allow restricted settings -> then go back and flip the switch ON."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { NocaAccessibilityService.openAccessibilitySettings(context) }
                            ) {
                                Text("Accessibility Settings")
                            }
                            OutlinedButton(onClick = onRefreshAccessibility) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh status")
                                Spacer(modifier = Modifier.padding(2.dp))
                                Text("Refresh")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { NocaAccessibilityService.openAppDetailsSettings(context) }
                            ) {
                                Text("App Info (Restricted)")
                            }
                            if (!diagnostics.batteryUnrestricted) {
                                OutlinedButton(
                                    onClick = { NocaAccessibilityService.requestIgnoreBatteryOptimizations(context) }
                                ) {
                                    Text("Unrestricted Battery")
                                }
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Phone Control Active",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Connected · Active app: $activePackage",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(onClick = onTestAccessibility) {
                                Text("Test")
                            }
                        }
                        if (!diagnostics.batteryUnrestricted) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Battery optimization is ON — Android may disconnect Accessibility in the background.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.padding(4.dp))
                                OutlinedButton(
                                    onClick = { NocaAccessibilityService.requestIgnoreBatteryOptimizations(context) }
                                ) {
                                    Text("Fix Battery")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live Phone Call Card — continuous conversation until user taps End Call
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (state.isLiveCallActive) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.isLiveCallActive) {
                                    "Live Call · ${formatCallTimer(state.callDurationSeconds)}"
                                } else {
                                    "Live Voice Call"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    !state.isLiveCallActive ->
                                        "Tap Start Call to talk continuously across apps. A floating pill stays on top of Chrome, YouTube, or any app you open."
                                    voicePhase == VoicePhase.LISTENING ->
                                        "Listening across apps… say \"hang up\" to end."
                                    voicePhase == VoicePhase.THINKING ->
                                        "Working on it…"
                                    voicePhase == VoicePhase.SPEAKING ->
                                        "Speaking… tap Interrupt to talk over me."
                                    else ->
                                        "Call connected — ready for your next command."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (!state.isLiveCallActive) {
                            Button(onClick = ::handleStartLiveCallTap) {
                                Icon(Icons.Outlined.Call, contentDescription = "Start Live Call")
                                Spacer(modifier = Modifier.padding(3.dp))
                                Text("Start Call")
                            }
                        }
                    }

                    if (state.isLiveCallActive) {
                        if (voicePhase == VoicePhase.LISTENING) {
                            LinearProgressIndicator(
                                progress = { voiceRms.coerceIn(0.1f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = if (partialTranscript.isNotBlank()) {
                                    "\"$partialTranscript\""
                                } else {
                                    "Listening…"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onInterruptCall,
                                modifier = Modifier.weight(1f)
                            ) {
                                val icon = if (voicePhase == VoicePhase.SPEAKING) {
                                    Icons.Outlined.GraphicEq
                                } else {
                                    Icons.Outlined.Mic
                                }
                                val label = when (voicePhase) {
                                    VoicePhase.LISTENING -> "Send Now"
                                    VoicePhase.SPEAKING -> "Interrupt"
                                    else -> "Listen"
                                }
                                Icon(icon, contentDescription = label)
                                Spacer(modifier = Modifier.padding(3.dp))
                                Text(label)
                            }
                            Button(
                                onClick = onEndLiveCall,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.CallEnd, contentDescription = "End Call")
                                Spacer(modifier = Modifier.padding(3.dp))
                                Text("End Call")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Speak replies aloud",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Switch(
                                checked = state.voiceRepliesEnabled,
                                onCheckedChange = { onToggleVoiceReplies() }
                            )
                        }
                    }

                    if (!voiceError.isNullOrBlank() && voicePhase == VoicePhase.IDLE) {
                        Text(
                            text = voiceError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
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
                        label = { Text("Type a Task") },
                        placeholder = { Text("e.g., Open Google Chrome and search for weather...") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        if (state.isRunning) {
                            OutlinedButton(onClick = onStopTask) {
                                Text("Stop")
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
                                onRunTask(prompt, false)
                                prompt = ""
                            }
                        ) {
                            Text(if (state.isRunning) "Working..." else "Run")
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
                        text = run.prompt,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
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
                    if (run.steps.any { it.status == StepStatus.AWAITING_APPROVAL || !it.output.isNullOrBlank() }) {
                        HorizontalDivider()
                        run.steps.forEach { step ->
                            if (step.status == StepStatus.AWAITING_APPROVAL || !step.output.isNullOrBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "${step.index}. ${step.title}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    step.output?.let { out ->
                                        Text(
                                            text = out,
                                            style = MaterialTheme.typography.bodySmall,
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
    onTestVaultSlot: (VaultSecretSlot) -> Unit,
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
                                if (status.configured && status.slot != VaultSecretSlot.CUSTOM_URL) {
                                    OutlinedButton(onClick = { onTestVaultSlot(status.slot) }) {
                                        Text("Test")
                                    }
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
    accessibilityState: AccessibilityConnectionState,
    diagnostics: AccessibilityDiagnostics,
    activePackage: String,
    modifier: Modifier,
    onOpenGemini: () -> Unit,
    onLaunchGeminiVoice: () -> Unit,
    onHandoffToGemini: (String) -> Unit,
    onRefreshAccessibility: () -> Unit,
    onTestAccessibility: () -> Unit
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
                    Text("Android Accessibility Phone Control", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = when (accessibilityState) {
                            AccessibilityConnectionState.CONNECTED ->
                                "Connected · Active app: $activePackage"
                            AccessibilityConnectionState.ENABLED_WAITING_BIND ->
                                "Enabled in Settings, waiting to bind · Tap Unrestricted Battery, then toggle NOCA Pocket OFF and back ON in Accessibility Settings."
                            AccessibilityConnectionState.DISABLED ->
                                "Not connected yet · Follow the steps below to unlock Restricted Settings and enable full phone control."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { NocaAccessibilityService.openAccessibilitySettings(context) }) {
                            Text("Accessibility Settings")
                        }
                        OutlinedButton(onClick = onRefreshAccessibility) {
                            Text("Refresh")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (accessibilityState == AccessibilityConnectionState.CONNECTED) {
                            OutlinedButton(onClick = onTestAccessibility) {
                                Text("Test Live Phone Control")
                            }
                        } else {
                            OutlinedButton(onClick = { NocaAccessibilityService.openAppDetailsSettings(context) }) {
                                Text("App Info (Restricted)")
                            }
                        }
                        OutlinedButton(onClick = { NocaAccessibilityService.requestIgnoreBatteryOptimizations(context) }) {
                            Text(if (diagnostics.batteryUnrestricted) "Battery: Unrestricted" else "Fix Battery Sleep")
                        }
                    }
                }
            }
        }

        // Live Accessibility Diagnostics Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Live Accessibility Diagnostics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Service bound: ${if (diagnostics.serviceBound) "Yes" else "No"} · Enabled in Android Settings: ${if (diagnostics.enabledInSettings) "Yes" else "No"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Battery Unrestricted: ${if (diagnostics.batteryUnrestricted) "Yes" else "No (recommended!)"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Capabilities: Windows=${if (diagnostics.canRetrieveWindows) "ON" else "OFF"} · Gestures=${if (diagnostics.canPerformGestures) "ON" else "OFF"} · Vision=${if (diagnostics.canTakeScreenshot) "ON" else "OFF"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Readable screen elements: ${diagnostics.visibleNodeCount} (${diagnostics.activePackage})",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!diagnostics.lastError.isNullOrBlank()) {
                        Text(
                            text = "Last caught issue: ${diagnostics.lastError}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // Beginner Step-by-Step Guide right inside the native app
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Beginner Step-by-Step Setup (Pixel & Samsung)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Step 1: Uninstall any older NOCA Pocket build first so only one 'NOCA Pocket Controller' appears in Android Accessibility Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Step 2: Tap \"Accessibility Settings\" -> tap \"Downloaded apps\" (Pixel/Android) or \"Installed apps\" (Samsung) -> tap \"NOCA Pocket Controller\". If Android 13–15 says 'Restricted setting', dismiss the popup, then tap \"App Info (Restricted)\" above -> tap the 3-dot menu top right -> \"Allow restricted settings\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Step 3: Return to Accessibility Settings -> flip \"Use NOCA Pocket Controller\" ON -> tap \"Allow\". Also tap \"Fix Battery Sleep\" above and choose Unrestricted so Android never disconnects Accessibility in the background.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Step 4: Open the Router tab -> paste a free Gemini or NVIDIA API key and tap \"Encrypt & Save\", then go to the Agent tab and tap \"Start Call\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Google Gemini Phone App Bridge", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (state.geminiAppInstalled) {
                            "Installed · Ready to launch or hand off prompts to Google Gemini"
                        } else {
                            "Install Google Gemini from Play Store for direct handoff (share sheet fallback available)."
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Local Runtime & Sandbox", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "On-device llama.cpp: ${if (state.nativeLlamaAvailable) "Loaded" else "Use Termux 127.0.0.1 or cloud key in Router tab"}",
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
