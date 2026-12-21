import React, { useEffect, useState } from 'react';
import {
  Bot,
  Cpu,
  Moon,
  Shield,
  Smartphone,
  Sun,
  WifiOff,
} from 'lucide-react';
import { AgentStudioView } from './components/AgentStudioView';
import { AndroidSetupView } from './components/AndroidSetupView';
import { ModelRouterView } from './components/ModelRouterView';
import { OpenShellSandboxView } from './components/OpenShellSandboxView';
import { PWAInstallButton } from './components/PWAInstallButton';
import { useOnlineStatus } from './hooks/usePWAInstall';
import { useVoiceAgent } from './hooks/useVoiceAgent';
import {
  buildLocalEndpointUrl,
  buildStepsWithPolicy,
  executeAgentStep,
  executeOpenShellCommand,
  isSafeHttpUrl,
  planOfflineNocaTask,
  resolveRoute,
} from './lib/nocaEngine';
import {
  clearPersistedState,
  loadPersistedState,
  savePersistedState,
  type PersistedNocaState,
} from './lib/storage';
import type {
  AgentActionType,
  AgentRun,
  AgentStep,
  AndroidAppId,
  AuditEntry,
  ExecutionMode,
  LocalEndpointConfig,
  ModelEntry,
  OpenShellPolicy,
  ProviderStatusMap,
  RouterAliasKey,
  ShellHistoryItem,
} from './lib/types';

type ActiveTab = 'agent' | 'router' | 'sandbox' | 'setup';

const NAV_ITEMS: {
  id: ActiveTab;
  label: string;
  shortLabel: string;
  icon: React.ComponentType<{ className?: string }>;
}[] = [
  { id: 'agent', label: 'Agent Studio', shortLabel: 'Agent', icon: Bot },
  { id: 'router', label: 'Model Router', shortLabel: 'Router', icon: Cpu },
  { id: 'sandbox', label: 'OpenShell Sandbox', shortLabel: 'Sandbox', icon: Shield },
  { id: 'setup', label: 'Android Setup', shortLabel: 'Setup', icon: Smartphone },
];

const VALID_STEP_TYPES = new Set<AgentActionType>([
  'observe',
  'plan',
  'ui_tap',
  'ui_toggle',
  'app_launch',
  'gemini_handoff',
  'shell_exec',
  'file_write',
  'browser_open',
  'note_create',
  'respond',
]);

const DEFAULT_PROVIDER_STATUS: ProviderStatusMap = {
  gemini: false,
  nvidia: false,
  openai: false,
  openrouter: false,
  anthropic: false,
  custom: false,
  customBaseUrl: undefined,
};

let idCounter = 0;
function nextId(prefix: string): string {
  idCounter += 1;
  return `${prefix}-${Date.now()}-${idCounter}`;
}

export default function App() {
  const [state, setState] = useState<PersistedNocaState>(() => loadPersistedState());
  const [activeTab, setActiveTab] = useState<ActiveTab>('agent');
  const [isRunning, setIsRunning] = useState(false);
  const [showMobileDeviceSheet, setShowMobileDeviceSheet] = useState(false);
  const [isLiveCallActive, setIsLiveCallActive] = useState(false);
  const [callDurationSeconds, setCallDurationSeconds] = useState(0);
  const [providerStatus, setProviderStatus] = useState<ProviderStatusMap>(DEFAULT_PROVIDER_STATUS);
  const [shellHistory, setShellHistory] = useState<ShellHistoryItem[]>([
    {
      id: 'shell-welcome',
      command: 'noca policy check',
      output:
        'OpenShell Sandbox initialized.\nType "help" for commands or run "noca router status".',
      timestamp: new Date().toISOString(),
    },
  ]);

  const browserOnline = useOnlineStatus();
  const effectiveOnline = browserOnline && !state.forceOffline;
  const voice = useVoiceAgent();

  useEffect(() => {
    document.documentElement.classList.toggle('dark', state.darkMode);
    savePersistedState(state);
  }, [state]);

  useEffect(() => {
    window.scrollTo({ top: 0, behavior: 'instant' });
  }, [activeTab]);

  useEffect(() => {
    if (!isLiveCallActive) {
      setCallDurationSeconds(0);
      return;
    }
    const timer = window.setInterval(() => {
      setCallDurationSeconds((prev) => prev + 1);
    }, 1000);
    return () => window.clearInterval(timer);
  }, [isLiveCallActive]);

  useEffect(() => {
    let active = true;
    fetch('/api/providers/status')
      .then((res) => (res.ok ? res.json() : null))
      .then((data: ProviderStatusMap | null) => {
        if (active && data) {
          setProviderStatus(data);
        }
      })
      .catch(() => {
        // Offline or unreachable — keep default status
      });
    return () => {
      active = false;
    };
  }, []);

  const appendAuditEntries = (prev: AuditEntry[], entries: AuditEntry[]) =>
    [...entries, ...prev].slice(0, 80);

  const executeAllowedSteps = (
    steps: AgentStep[],
    currentState: PersistedNocaState
  ): {
    updatedSteps: AgentStep[];
    nextDevice: PersistedNocaState['device'];
    nextFiles: PersistedNocaState['files'];
    newAudits: AuditEntry[];
  } => {
    let nextDevice = currentState.device;
    let nextFiles = currentState.files;
    const newAudits: AuditEntry[] = [];

    const updatedSteps = steps.map((step) => {
      if (step.policyDecision !== 'allowed') {
        newAudits.push({
          id: nextId(`audit-${step.id}`),
          timestamp: new Date().toISOString(),
          actionType: step.type,
          summary: step.title,
          decision: step.policyDecision,
          reason: step.policyReason,
        });
        return step;
      }

      const result = executeAgentStep(
        step,
        nextDevice,
        nextFiles,
        currentState.aliases,
        currentState.models,
        currentState.policy
      );
      nextDevice = result.device;
      nextFiles = result.files;

      newAudits.push({
        id: nextId(`audit-${step.id}`),
        timestamp: new Date().toISOString(),
        actionType: step.type,
        summary: step.title,
        decision: result.isError ? 'blocked' : step.policyDecision,
        reason: result.isError ? result.output : step.policyReason,
      });

      return {
        ...step,
        status: result.isError ? ('blocked' as const) : ('completed' as const),
        ...(result.isError ? { policyReason: result.output } : {}),
        output: result.output,
      };
    });

    return { updatedSteps, nextDevice, nextFiles, newAudits };
  };

  const handleRunPrompt = async (
    prompt: string,
    options?: {
      forceOfflineRun?: boolean;
      attachmentName?: string;
      imageBase64?: string;
      imageMimeType?: string;
      fromVoice?: boolean;
      onSpeechComplete?: () => void;
    }
  ) => {
    setIsRunning(true);
    const shouldSpeakReply = state.voiceRepliesEnabled || Boolean(options?.fromVoice) || isLiveCallActive;
    const speakIfEnabled = (text: string, id: string) => {
      if (shouldSpeakReply && text) {
        voice.speak(text, id, options?.onSpeechComplete);
      } else {
        options?.onSpeechComplete?.();
      }
    };
    const runId = nextId('run');
    const aliasKey: RouterAliasKey = options?.attachmentName ? 'vision' : 'planning';

    const route = resolveRoute(
      aliasKey,
      options?.forceOfflineRun ? 'offline' : state.mode,
      effectiveOnline,
      state.aliases,
      state.models,
      state.policy
    );

    try {
      if (route.backend === 'online-cloud') {
        const res = await fetch('/api/agent/run', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            prompt,
            provider: route.model.provider,
            modelId: route.model.remoteModelId || route.model.id,
            device: state.device,
            files: state.files.map((f) => ({ path: f.path, sizeBytes: f.sizeBytes })),
            policy: state.policy,
            imageBase64: options?.imageBase64,
            imageMimeType: options?.imageMimeType,
          }),
        });

        const data = (await res.json().catch(() => ({}))) as {
          error?: string;
          model?: string;
          finalResponse?: string;
          steps?: Array<{
            type: string;
            title: string;
            detail: string;
            target?: string;
            command?: string;
            content?: string;
            noteTitle?: string;
            settingValue?: string | number | boolean;
          }>;
        };

        if (!res.ok) {
          const failedRun: AgentRun = {
            id: runId,
            prompt,
            createdAt: new Date().toISOString(),
            modeUsed: 'online-cloud',
            modelName: route.model.name,
            aliasUsed: route.alias,
            steps: [],
            finalResponse: '',
            attachmentName: options?.attachmentName,
            error: data.error || `Online cloud bridge returned HTTP ${res.status}.`,
          };
          setState((prev) => ({
            ...prev,
            runs: [failedRun, ...prev.runs].slice(0, 30),
          }));
          speakIfEnabled(failedRun.error || '', failedRun.id);
          return;
        }

        const rawSteps = (Array.isArray(data.steps) ? data.steps : []).map((s) => {
          const stepType: AgentActionType = VALID_STEP_TYPES.has(s.type as AgentActionType)
            ? (s.type as AgentActionType)
            : 'plan';
          const payload: Record<string, string | number | boolean> = {};
          if (stepType === 'ui_toggle' && s.target) {
            const targetKeyMap: Record<string, string> = {
              battery_saver: 'batterySaver',
              wifi_enabled: 'wifiEnabled',
              airplane_mode: 'airplaneMode',
            };
            const normalizedTarget = targetKeyMap[s.target] ?? s.target;
            payload.setting = normalizedTarget;
            if (typeof s.settingValue === 'boolean') {
              payload.value = s.settingValue;
            } else if (typeof s.settingValue === 'number' && Number.isFinite(s.settingValue)) {
              payload.value = s.settingValue;
            } else if (typeof s.settingValue === 'string') {
              const lowerVal = s.settingValue.trim().toLowerCase();
              if (lowerVal === 'true' || lowerVal === 'on') payload.value = true;
              else if (lowerVal === 'false' || lowerVal === 'off') payload.value = false;
              else if (lowerVal !== '' && !Number.isNaN(Number(lowerVal))) {
                payload.value = Number(lowerVal);
              }
            }
          }
          if (stepType === 'file_write') {
            payload.path = s.target || '/sdcard/NocaSandbox/cloud-output.txt';
            payload.content = s.content || s.detail;
          }
          if (stepType === 'note_create') {
            payload.title = s.noteTitle || s.title;
            payload.body = s.content || s.detail;
          }
          if (stepType === 'browser_open' && s.target) {
            payload.url = s.target;
          }
          if (stepType === 'gemini_handoff') {
            payload.prompt = s.content || s.detail || prompt;
          }

          return {
            type: stepType,
            title: s.title || 'Agent step',
            detail: s.detail || '',
            target: s.target,
            command: s.command,
            payload: Object.keys(payload).length > 0 ? payload : undefined,
          };
        });

        const policySteps = buildStepsWithPolicy(rawSteps, state.policy, runId);
        const exec = executeAllowedSteps(policySteps, state);

        const completedRun: AgentRun = {
          id: runId,
          prompt,
          createdAt: new Date().toISOString(),
          modeUsed: 'online-cloud',
          modelName: data.model || route.model.name,
          aliasUsed: route.alias,
          steps: exec.updatedSteps,
          finalResponse: data.finalResponse || 'Done.',
          attachmentName: options?.attachmentName,
        };

        setState((prev) => ({
          ...prev,
          device: exec.nextDevice,
          files: exec.nextFiles,
          runs: [completedRun, ...prev.runs].slice(0, 30),
          auditLog: appendAuditEntries(prev.auditLog, exec.newAudits),
        }));
        speakIfEnabled(completedRun.finalResponse, completedRun.id);
        return;
      }

      if (route.backend === 'local-http') {
        if (!isSafeHttpUrl(state.localEndpoint.baseUrl)) {
          const failedRun: AgentRun = {
            id: runId,
            prompt,
            createdAt: new Date().toISOString(),
            modeUsed: 'local-http',
            modelName: route.model.name,
            aliasUsed: route.alias,
            steps: [],
            finalResponse: '',
            attachmentName: options?.attachmentName,
            error: 'Local HTTP endpoint must be a valid http:// or https:// URL.',
          };
          setState((prev) => ({
            ...prev,
            runs: [failedRun, ...prev.runs].slice(0, 30),
          }));
          return;
        }
        const url = buildLocalEndpointUrl(
          state.localEndpoint.baseUrl,
          state.localEndpoint.apiStyle,
          'chat'
        );
        const controller = new AbortController();
        const timeout = window.setTimeout(() => controller.abort(), 5000);

        try {
          const response = await fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            signal: controller.signal,
            body: JSON.stringify({
              model: state.localEndpoint.modelId,
              messages: [
                {
                  role: 'system',
                  content:
                    'You are NOCA Pocket running locally on Android. Reply concisely with the concrete Android steps.',
                },
                { role: 'user', content: prompt },
              ],
              stream: false,
            }),
          });
          window.clearTimeout(timeout);

          if (!response.ok) {
            throw new Error(`Local endpoint responded with HTTP ${response.status}.`);
          }
          const json = (await response.json()) as {
            choices?: Array<{ message?: { content?: string } }>;
            message?: { content?: string };
          };
          const replyText =
            json.choices?.[0]?.message?.content ||
            json.message?.content ||
            'Received response from local model server.';

          const localPlan = planOfflineNocaTask(
            prompt,
            state.device,
            state.files,
            state.policy,
            runId,
            options?.attachmentName
          );
          const exec = executeAllowedSteps(localPlan.steps, state);

          const completedRun: AgentRun = {
            id: runId,
            prompt,
            createdAt: new Date().toISOString(),
            modeUsed: 'local-http',
            modelName: `${state.localEndpoint.modelId} (Local HTTP)`,
            aliasUsed: route.alias,
            steps: exec.updatedSteps,
            finalResponse: replyText,
            attachmentName: options?.attachmentName,
          };

          setState((prev) => ({
            ...prev,
            device: exec.nextDevice,
            files: exec.nextFiles,
            runs: [completedRun, ...prev.runs].slice(0, 30),
            auditLog: appendAuditEntries(prev.auditLog, exec.newAudits),
          }));
          speakIfEnabled(completedRun.finalResponse, completedRun.id);
          return;
        } catch (localErr: unknown) {
          window.clearTimeout(timeout);
          const msg =
            localErr instanceof Error ? localErr.message : 'Unable to reach local server.';
          const failedRun: AgentRun = {
            id: runId,
            prompt,
            createdAt: new Date().toISOString(),
            modeUsed: 'local-http',
            modelName: route.model.name,
            aliasUsed: route.alias,
            steps: [],
            finalResponse: '',
            attachmentName: options?.attachmentName,
            error: `Local HTTP endpoint (${state.localEndpoint.baseUrl}) is unreachable: ${msg}`,
          };
          setState((prev) => ({
            ...prev,
            runs: [failedRun, ...prev.runs].slice(0, 30),
          }));
          speakIfEnabled(failedRun.error || '', failedRun.id);
          return;
        }
      }

      // Offline On-Device NOCA Runtime
      const offlinePlan = planOfflineNocaTask(
        prompt,
        state.device,
        state.files,
        state.policy,
        runId,
        options?.attachmentName
      );
      const exec = executeAllowedSteps(offlinePlan.steps, state);

      const completedRun: AgentRun = {
        id: runId,
        prompt,
        createdAt: new Date().toISOString(),
        modeUsed: 'offline-local',
        modelName: route.model.name,
        aliasUsed: `noca/${offlinePlan.aliasKey}`,
        steps: exec.updatedSteps,
        finalResponse: offlinePlan.finalResponse,
        attachmentName: options?.attachmentName,
      };

      setState((prev) => ({
        ...prev,
        device: exec.nextDevice,
        files: exec.nextFiles,
        runs: [completedRun, ...prev.runs].slice(0, 30),
        auditLog: appendAuditEntries(prev.auditLog, exec.newAudits),
      }));
      speakIfEnabled(completedRun.finalResponse, completedRun.id);
    } finally {
      setIsRunning(false);
    }
  };

  const handleGeminiAppHandoff = async (promptText: string) => {
    const cleaned = promptText.trim() || 'Summarize my current NOCA Pocket Android sandbox state.';
    if (!state.policy.allowAppIntents) {
      setState((prev) => ({
        ...prev,
        device: {
          ...prev.device,
          lastNotification: 'Blocked by OpenShell: Android App Intent launcher is disabled.',
        },
        auditLog: appendAuditEntries(prev.auditLog, [
          {
            id: nextId('audit-gemini'),
            timestamp: new Date().toISOString(),
            actionType: 'gemini_handoff',
            summary: `Gemini App Handoff: ${cleaned.slice(0, 48)}`,
            decision: 'blocked',
            reason: 'Blocked by OpenShell: App Intent launcher disabled.',
          },
        ]),
      }));
      return;
    }

    const record = {
      id: nextId('gemini'),
      prompt: cleaned,
      timestamp: new Date().toISOString(),
      channel: 'android-intent' as const,
    };

    setState((prev) => ({
      ...prev,
      device: {
        ...prev.device,
        activeApp: 'gemini',
        geminiHandoffs: [record, ...(prev.device.geminiHandoffs ?? [])].slice(0, 12),
        lastNotification: `Handed off prompt to Google Gemini app (com.google.android.apps.bard)`,
      },
      auditLog: appendAuditEntries(prev.auditLog, [
        {
          id: nextId('audit-gemini'),
          timestamp: new Date().toISOString(),
          actionType: 'gemini_handoff',
          summary: `Gemini App Handoff: ${cleaned.slice(0, 48)}`,
          decision: 'allowed',
          reason: 'Dispatched to Google Gemini phone app (com.google.android.apps.bard).',
        },
      ]),
    }));

    // On Android Chrome / PWA, invoke native Android Share Sheet (targets Google Gemini app)
    if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
      try {
        await navigator.share({
          title: 'NOCA Pocket → Google Gemini',
          text: cleaned,
        });
      } catch {
        // User dismissed share sheet or desktop browser disallowed share without gesture
      }
    }
  };

  const handleApproveStep = (runId: string, stepId: string) => {
    setState((prev) => {
      let nextDevice = prev.device;
      let nextFiles = prev.files;
      let approvedStepTitle = '';
      let approvedStepError = '';
      let approvedStepType: AgentActionType = 'shell_exec';

      const nextRuns = prev.runs.map((run) => {
        if (run.id !== runId) return run;
        const nextSteps = run.steps.map((step) => {
          if (step.id !== stepId || step.status !== 'awaiting_approval') return step;
          approvedStepTitle = step.title;
          approvedStepType = step.type;
          const res = executeAgentStep(
            step,
            nextDevice,
            nextFiles,
            prev.aliases,
            prev.models,
            prev.policy
          );
          nextDevice = res.device;
          nextFiles = res.files;
          if (res.isError) {
            approvedStepError = res.output;
          }
          return {
            ...step,
            status: res.isError ? ('blocked' as const) : ('completed' as const),
            ...(res.isError ? { policyReason: res.output } : {}),
            output: res.output,
          };
        });
        const remainingApprovals = nextSteps.filter((s) => s.status === 'awaiting_approval').length;
        const cleanedSummary = run.finalResponse
          .replace(/\s*\d+\s+step(?:\(s\)|s)?\s+(?:paused awaiting your OpenShell approval|needs? your approval first)\./i, '')
          .trim();
        const nextSummary =
          remainingApprovals > 0
            ? `${cleanedSummary} ${remainingApprovals} step${remainingApprovals > 1 ? 's need' : ' needs'} your approval first.`
            : approvedStepError
              ? `${cleanedSummary} Approved step failed: ${approvedStepError}`
              : `${cleanedSummary} Approved and completed.`;
        return {
          ...run,
          steps: nextSteps,
          finalResponse: nextSummary,
        };
      });

      const auditEntry: AuditEntry = {
        id: nextId('audit-approve'),
        timestamp: new Date().toISOString(),
        actionType: approvedStepType,
        summary: `Approved: ${approvedStepTitle || stepId}`,
        decision: approvedStepError ? 'blocked' : 'allowed',
        reason: approvedStepError || 'Explicit human approval granted inside OpenShell.',
      };

      return {
        ...prev,
        device: nextDevice,
        files: nextFiles,
        runs: nextRuns,
        auditLog: appendAuditEntries(prev.auditLog, [auditEntry]),
      };
    });
  };

  const handleRejectStep = (runId: string, stepId: string) => {
    setState((prev) => {
      let rejectedTitle = '';
      const nextRuns = prev.runs.map((run) => {
        if (run.id !== runId) return run;
        const nextSteps = run.steps.map((step) => {
          if (step.id !== stepId) return step;
          rejectedTitle = step.title;
          return {
            ...step,
            status: 'rejected' as const,
            output: 'Action cancelled by user.',
          };
        });
        const cleanedSummary = run.finalResponse
          .replace(/\s*\d+\s+step(?:\(s\)|s)?\s+(?:paused awaiting your OpenShell approval|needs? your approval first)\./i, '')
          .trim();
        return {
          ...run,
          steps: nextSteps,
          finalResponse: `${cleanedSummary} Step cancelled.`,
        };
      });

      return {
        ...prev,
        runs: nextRuns,
        auditLog: appendAuditEntries(prev.auditLog, [
          {
            id: nextId('audit-reject'),
            timestamp: new Date().toISOString(),
            actionType: 'shell_exec',
            summary: `Rejected: ${rejectedTitle || stepId}`,
            decision: 'blocked',
            reason: 'User denied destructive step in OpenShell.',
          },
        ]),
      };
    });
  };

  const handleRunShellCommand = (command: string) => {
    if (!state.policy.allowShellExec) {
      setShellHistory((prev) => [
        ...prev,
        {
          id: nextId('cli'),
          command,
          output: 'openshell: blocked — Termux / OpenShell Execution is disabled in Sandbox policy.',
          isError: true,
          timestamp: new Date().toISOString(),
        },
      ]);
      setState((prev) => ({
        ...prev,
        auditLog: appendAuditEntries(prev.auditLog, [
          {
            id: nextId('audit-cli'),
            timestamp: new Date().toISOString(),
            actionType: 'shell_cli',
            summary: `$ ${command}`,
            decision: 'blocked',
            reason: 'Blocked by OpenShell: shell execution disabled.',
          },
        ]),
      }));
      return;
    }

    const res = executeOpenShellCommand(
      command,
      state.files,
      state.aliases,
      state.models,
      state.policy,
      state.device
    );

    if (res.clear) {
      setShellHistory([]);
      return;
    }

    setShellHistory((prev) => [
      ...prev,
      {
        id: nextId('cli'),
        command,
        output: res.output,
        isError: res.isError,
        timestamp: new Date().toISOString(),
      },
    ]);

    setState((prev) => ({
      ...prev,
      files: res.files,
      auditLog: appendAuditEntries(prev.auditLog, [
        {
          id: nextId('audit-cli'),
          timestamp: new Date().toISOString(),
          actionType: 'shell_cli',
          summary: `$ ${command}`,
          decision: res.isError ? 'blocked' : 'allowed',
          reason: res.isError ? res.output : 'Executed interactively in OpenShell CLI.',
        },
      ]),
    }));
  };

  const handleSwitchApp = (app: AndroidAppId) => {
    setState((prev) => ({
      ...prev,
      device: { ...prev.device, activeApp: app },
    }));
  };

  const handleToggleDeviceSetting = (
    setting: 'batterySaver' | 'wifiEnabled' | 'airplaneMode' | 'flashlight'
  ) => {
    setState((prev) => {
      const nextVal = !prev.device[setting];
      const nextDevice = {
        ...prev.device,
        [setting]: nextVal,
        ...(setting === 'airplaneMode' && nextVal ? { wifiEnabled: false } : {}),
      };
      return { ...prev, device: nextDevice };
    });
  };

  const handleChangeBrightness = (value: number) => {
    setState((prev) => ({
      ...prev,
      device: { ...prev.device, brightness: value },
    }));
  };

  const handleUpdateAlias = (alias: RouterAliasKey, modelId: string) => {
    setState((prev) => ({
      ...prev,
      aliases: { ...prev.aliases, [alias]: modelId },
    }));
  };

  const handleToggleCacheModel = (modelId: string) => {
    setState((prev) => ({
      ...prev,
      models: prev.models.map((m) =>
        m.id === modelId ? { ...m, cachedOffline: !m.cachedOffline } : m
      ),
    }));
  };

  const handleImportGgufModel = (fileName: string, sizeBytes: number) => {
    const cleanName = fileName.replace(/\.(gguf|bin|onnx|safetensors)$/i, '');
    const sizeGb = Math.max(0.1, Number((sizeBytes / 1024 ** 3).toFixed(2)) || 1.4);
    const id = nextId('custom');

    setState((prev) => ({
      ...prev,
      models: [
        {
          id,
          name: cleanName,
          family: 'Imported GGUF',
          quantization: 'Local File',
          sizeGb,
          ramRequiredGb: Number((sizeGb * 1.45).toFixed(1)),
          provider: 'on-device',
          capabilities: ['planning', 'general', 'tool_use'],
          cachedOffline: true,
          contextWindow: '32K',
          license: 'Local Checkpoint',
          notes: `Imported from device storage (${fileName}). Ready for offline routing.`,
          isCustom: true,
        },
        ...prev.models,
      ],
    }));
  };

  const handleAddCatalogModel = (model: ModelEntry) => {
    setState((prev) => {
      if (prev.models.some((m) => m.id === model.id || (model.remoteModelId && m.remoteModelId === model.remoteModelId))) {
        return prev;
      }
      return {
        ...prev,
        models: [...prev.models, model],
      };
    });
  };

  const handleRemoveCustomModel = (modelId: string) => {
    setState((prev) => {
      const remaining = prev.models.filter((m) => m.id !== modelId);
      const fallbackId = remaining[0]?.id ?? 'nemotron-mini-4b-q4';
      return {
        ...prev,
        models: remaining,
        aliases: {
          planning: prev.aliases.planning === modelId ? fallbackId : prev.aliases.planning,
          general: prev.aliases.general === modelId ? fallbackId : prev.aliases.general,
          vision: prev.aliases.vision === modelId ? fallbackId : prev.aliases.vision,
        },
      };
    });
  };

  const handleUpdateLocalEndpoint = (next: LocalEndpointConfig) => {
    setState((prev) => ({
      ...prev,
      localEndpoint: next,
      models: prev.models.map((m) =>
        m.provider === 'local-http' ? { ...m, endpointUrl: next.baseUrl } : m
      ),
    }));
  };

  const handleUpdatePolicy = (next: OpenShellPolicy) => {
    setState((prev) => ({ ...prev, policy: next }));
  };

  const handleDeleteSandboxFile = (path: string) => {
    setState((prev) => ({
      ...prev,
      files: prev.files.filter((f) => f.path !== path),
    }));
  };

  const activeNav = NAV_ITEMS.find((n) => n.id === activeTab) ?? NAV_ITEMS[0];

  return (
    <div className="min-h-screen bg-[#F7F3EA] dark:bg-[#1A1815] text-[#2B2721] dark:text-[#F3EDE2] flex">
      {/* Desktop Left Sidebar Navigation */}
      <aside className="hidden lg:flex lg:flex-col lg:w-64 lg:shrink-0 border-r border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] sticky top-0 h-screen">
        <div className="h-16 px-6 flex items-center border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <a
            href="#top"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('agent');
            }}
            className="font-display text-lg font-bold tracking-tight text-[#2B2721] dark:text-[#F3EDE2] whitespace-nowrap shrink-0"
          >
            NOCA Pocket
          </a>
        </div>

        <nav aria-label="Primary navigation" className="flex-1 px-3 py-5 space-y-1">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const isActive = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                aria-current={isActive ? 'page' : undefined}
                onClick={() => setActiveTab(item.id)}
                className={`w-full flex items-center gap-3 min-h-[44px] px-3.5 py-2.5 rounded-xl text-sm font-medium transition-colors whitespace-nowrap cursor-pointer ${
                  isActive
                    ? 'bg-[#EAEFE6] dark:bg-[#263026] text-[#364F38] dark:text-[#B8D6AF]'
                    : 'text-[#5B5449] dark:text-[#B6AEA0] hover:bg-[#F2ECE0] dark:hover:bg-[#292520] hover:text-[#2B2721] dark:hover:text-[#F3EDE2]'
                }`}
              >
                <Icon className="w-4 h-4 shrink-0" aria-hidden="true" />
                <span>{item.label}</span>
              </button>
            );
          })}
        </nav>

        <div className="p-4 border-t border-[#EDE7D7] dark:border-[#2C2722] space-y-3">
          <div className="text-xs text-[#726A5D] dark:text-[#9C9385] space-y-1 px-1">
            <p className="font-medium text-[#2B2721] dark:text-[#F3EDE2]">
              {effectiveOnline ? 'Online · Hybrid Ready' : 'Offline · Local Runtime'}
            </p>
            <p className="font-mono text-[11px] truncate">
              OpenShell: {state.policy.networkMode}
            </p>
          </div>

          <button
            type="button"
            onClick={() => setState((prev) => ({ ...prev, darkMode: !prev.darkMode }))}
            aria-label={state.darkMode ? 'Switch to light theme' : 'Switch to dark theme'}
            className="w-full flex items-center justify-center gap-2 min-h-[42px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] transition-colors cursor-pointer"
          >
            {state.darkMode ? (
              <>
                <Sun className="w-4 h-4" aria-hidden="true" />
                <span>Light Appearance</span>
              </>
            ) : (
              <>
                <Moon className="w-4 h-4" aria-hidden="true" />
                <span>Dark Appearance</span>
              </>
            )}
          </button>
        </div>
      </aside>

      {/* Main Content Shell */}
      <div className="flex-1 flex flex-col min-w-0">
        {/* Compact Top Header Bar */}
        <header className="sticky top-0 z-30 h-[52px] lg:h-16 bg-[#FCF9F2]/92 dark:bg-[#221F1B]/92 backdrop-blur-md border-b border-[#E5DEC9] dark:border-[#332E28] px-4 sm:px-6 lg:px-8 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3 min-w-0">
            <span className="lg:hidden font-display text-base font-bold tracking-tight text-[#2B2721] dark:text-[#F3EDE2] whitespace-nowrap shrink-0">
              NOCA Pocket
            </span>
            <h1 className="hidden lg:block font-display text-lg font-semibold text-[#2B2721] dark:text-[#F3EDE2] truncate">
              {activeNav.label}
            </h1>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            <div className="hidden sm:block">
              <PWAInstallButton variant="subtle" />
            </div>

            <button
              type="button"
              onClick={() => setState((prev) => ({ ...prev, darkMode: !prev.darkMode }))}
              aria-label={state.darkMode ? 'Switch to light mode' : 'Switch to dark mode'}
              className="lg:hidden min-h-[40px] min-w-[40px] flex items-center justify-center rounded-xl text-[#5B5449] dark:text-[#C6BEB0] hover:bg-[#F2ECE0] dark:hover:bg-[#2E2A24] cursor-pointer"
            >
              {state.darkMode ? (
                <Sun className="w-4 h-4" aria-hidden="true" />
              ) : (
                <Moon className="w-4 h-4" aria-hidden="true" />
              )}
            </button>
          </div>
        </header>

        {/* Scrollable Workspace Content */}
        <main className="flex-1 w-full max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 pt-6 pb-24 lg:pb-12">
          {!effectiveOnline && (
            <div
              role="status"
              className="mb-5 rounded-2xl border border-[#DFC99B] dark:border-[#63502E] bg-[#FBF4E4] dark:bg-[#2A2317] px-4 py-3 flex flex-wrap items-center justify-between gap-2 text-xs text-[#6E5320] dark:text-[#E5C98E]"
            >
              <span className="inline-flex items-center gap-2 font-medium">
                <WifiOff className="w-4 h-4 shrink-0" aria-hidden="true" />
                Offline Mode active — running NOCA Pocket on cached on-device models and local OpenShell storage.
              </span>
              {state.forceOffline && (
                <button
                  type="button"
                  onClick={() => setState((prev) => ({ ...prev, forceOffline: false }))}
                  className="underline font-medium hover:opacity-80 cursor-pointer"
                >
                  Reconnect
                </button>
              )}
            </div>
          )}

          {activeTab === 'agent' && (
            <AgentStudioView
              mode={state.mode}
              onChangeMode={(mode: ExecutionMode) => setState((prev) => ({ ...prev, mode }))}
              effectiveOnline={effectiveOnline}
              aliases={state.aliases}
              models={state.models}
              policy={state.policy}
              device={state.device}
              files={state.files}
              runs={state.runs}
              isRunning={isRunning}
              onRunPrompt={handleRunPrompt}
              onGeminiHandoff={handleGeminiAppHandoff}
              onApproveStep={handleApproveStep}
              onRejectStep={handleRejectStep}
              onClearRuns={() => setState((prev) => ({ ...prev, runs: [] }))}
              onSwitchApp={handleSwitchApp}
              onToggleSetting={handleToggleDeviceSetting}
              onChangeBrightness={handleChangeBrightness}
              showMobileDeviceSheet={showMobileDeviceSheet}
              onCloseMobileDeviceSheet={() => setShowMobileDeviceSheet(false)}
              onOpenMobileDeviceSheet={() => setShowMobileDeviceSheet(true)}
              voiceRepliesEnabled={state.voiceRepliesEnabled}
              onToggleVoiceReplies={() => {
                setState((prev) => {
                  const nextVal = !prev.voiceRepliesEnabled;
                  if (!nextVal) voice.stopSpeaking();
                  return { ...prev, voiceRepliesEnabled: nextVal };
                });
              }}
              isLiveCallActive={isLiveCallActive}
              callDurationSeconds={callDurationSeconds}
              onStartLiveCall={() => {
                setIsLiveCallActive(true);
                if (!state.voiceRepliesEnabled) {
                  setState((s) => ({ ...s, voiceRepliesEnabled: true }));
                }
              }}
              onEndLiveCall={(announce?: boolean) => {
                setIsLiveCallActive(false);
                voice.stopListening(false);
                voice.stopSpeaking();
                if (announce) {
                  voice.speak('Call ended.');
                }
              }}
              voice={voice}
            />
          )}

          {activeTab === 'router' && (
            <ModelRouterView
              models={state.models}
              aliases={state.aliases}
              localEndpoint={state.localEndpoint}
              policy={state.policy}
              providerStatus={providerStatus}
              onUpdateAlias={handleUpdateAlias}
              onToggleCacheModel={handleToggleCacheModel}
              onImportGgufModel={handleImportGgufModel}
              onAddCatalogModel={handleAddCatalogModel}
              onRemoveCustomModel={handleRemoveCustomModel}
              onUpdateLocalEndpoint={handleUpdateLocalEndpoint}
            />
          )}

          {activeTab === 'sandbox' && (
            <OpenShellSandboxView
              policy={state.policy}
              files={state.files}
              auditLog={state.auditLog}
              shellHistory={shellHistory}
              onUpdatePolicy={handleUpdatePolicy}
              onRunShellCommand={handleRunShellCommand}
              onDeleteSandboxFile={handleDeleteSandboxFile}
            />
          )}

          {activeTab === 'setup' && (
            <AndroidSetupView
              browserOnline={browserOnline}
              forceOffline={state.forceOffline}
              onToggleForceOffline={() =>
                setState((prev) => ({ ...prev, forceOffline: !prev.forceOffline }))
              }
              aliases={state.aliases}
              models={state.models}
              policy={state.policy}
              localEndpoint={state.localEndpoint}
              onResetAllData={() => setState(clearPersistedState())}
            />
          )}
        </main>
      </div>

      {/* Fixed Mobile Bottom Navigation Bar */}
      <nav
        aria-label="Mobile navigation"
        className="lg:hidden fixed bottom-0 left-0 right-0 z-40 bg-[#FCF9F2]/95 dark:bg-[#221F1B]/95 backdrop-blur-md border-t border-[#E5DEC9] dark:border-[#332E28] pb-safe"
      >
        <div className="grid grid-cols-4 items-center h-16">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const isActive = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                aria-current={isActive ? 'page' : undefined}
                onClick={() => setActiveTab(item.id)}
                className={`flex flex-col items-center justify-center min-h-[48px] gap-1 transition-colors cursor-pointer ${
                  isActive
                    ? 'text-[#364F38] dark:text-[#A7C79E]'
                    : 'text-[#726A5D] dark:text-[#9C9385]'
                }`}
              >
                <Icon className="w-5 h-5" aria-hidden="true" />
                <span className="text-[11px] font-medium tracking-tight">{item.shortLabel}</span>
              </button>
            );
          })}
        </div>
      </nav>
    </div>
  );
}
