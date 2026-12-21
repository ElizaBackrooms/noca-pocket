import type {
  AgentActionType,
  AgentStep,
  AndroidAppId,
  AndroidDeviceState,
  ExecutionMode,
  LocalEndpointConfig,
  ModelEntry,
  OpenShellPolicy,
  PolicyDecision,
  ResolvedBackend,
  RouterAliases,
  RouterAliasKey,
  SandboxFile,
} from './types';

export function isCloudProvider(provider: ModelEntry['provider']): boolean {
  return provider.startsWith('cloud-');
}

export const DEFAULT_MODELS: ModelEntry[] = [
  {
    id: 'nemotron-mini-4b-q4',
    name: 'Nemotron-Mini-4B-Instruct',
    family: 'NVIDIA Nemotron',
    quantization: 'Q4_K_M GGUF',
    contextWindow: '4K ctx',
    sizeGb: 2.5,
    ramRequiredGb: 4.2,
    provider: 'on-device',
    capabilities: ['planning', 'general', 'tool_use'],
    cachedOffline: true,
    license: 'NVIDIA Open Model',
    notes: 'Compact NVIDIA open weights quantized for Android Vulkan / llama.cpp execution.',
  },
  {
    id: 'qwen25-vl-3b-q4',
    name: 'Qwen2.5-VL-3B-Instruct',
    family: 'Qwen Vision',
    quantization: 'Q4_K_M GGUF',
    sizeGb: 2.1,
    ramRequiredGb: 3.8,
    provider: 'on-device',
    capabilities: ['vision', 'general', 'tool_use'],
    cachedOffline: true,
    license: 'Apache 2.0',
    notes: 'On-device multimodal grounding model for Android UI screenshots and accessibility trees.',
  },
  {
    id: 'llama-32-3b-q4',
    name: 'Llama-3.2-3B-Instruct',
    family: 'Meta Llama',
    quantization: 'Q4_K_M GGUF',
    sizeGb: 2.0,
    ramRequiredGb: 3.5,
    provider: 'on-device',
    capabilities: ['general', 'planning'],
    cachedOffline: false,
    license: 'Llama 3.2 Community',
    notes: 'Fast mobile-first reasoning and offline summarization weights for mid-range phones.',
  },
  {
    id: 'gemma-3-1b-q4',
    name: 'Gemma-3-1B-IT',
    family: 'Google Gemma',
    quantization: 'Q4_K_M GGUF',
    sizeGb: 0.8,
    ramRequiredGb: 1.6,
    provider: 'on-device',
    capabilities: ['general', 'tool_use'],
    cachedOffline: false,
    license: 'Gemma Terms',
    notes: 'Ultra-lightweight 1B footprint for 4 GB RAM Android handsets and instant offline replies.',
  },
  {
    id: 'local-termux-llama',
    name: 'Termux / Ollama Local Server',
    family: 'OpenAI-Compatible',
    quantization: 'Custom Local',
    sizeGb: 0,
    ramRequiredGb: 4.0,
    provider: 'local-http',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: true,
    endpointUrl: 'http://127.0.0.1:11434/v1',
    license: 'Apache 2.0 / MIT',
    notes: 'Routes directly to llama-server, Ollama, or NVIDIA NIM running in Termux or on LAN.',
  },
  {
    id: 'cloud-gemini-helium',
    remoteModelId: 'gemini-helium',
    name: 'Gemini Helium Cloud',
    family: 'Google Gemini API',
    quantization: 'Cloud API',
    contextWindow: '1M ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-gemini',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: false,
    license: 'GEMINI_API_KEY',
    notes: 'Online multi-step planning, screenshot grounding, and synthesis via Gemini Interactions API.',
  },
  {
    id: 'nvidia-nemotron-35-lightning',
    remoteModelId: 'nvidia/nemotron-3.5-lightning',
    name: 'NVIDIA Nemotron 3.5 Lightning',
    family: 'NVIDIA Build (NIM)',
    quantization: 'NIM API',
    contextWindow: '1M ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-nvidia',
    capabilities: ['planning', 'general', 'tool_use'],
    cachedOffline: false,
    endpointUrl: 'https://integrate.api.nvidia.com/v1',
    license: 'NVIDIA_API_KEY',
    notes: 'NVIDIA Developer Program hybrid Mamba-Transformer with 1M token context window.',
  },
  {
    id: 'nvidia-llama-4-scout',
    remoteModelId: 'meta/llama-4-scout-17b-16e-instruct',
    name: 'Llama 4 Scout 17B (NVIDIA NIM)',
    family: 'NVIDIA Build (NIM)',
    quantization: 'NIM API',
    contextWindow: '1M+ ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-nvidia',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: false,
    endpointUrl: 'https://integrate.api.nvidia.com/v1',
    license: 'NVIDIA_API_KEY',
    notes: 'Multimodal ultra-long context model hosted on NVIDIA Build (build.nvidia.com).',
  },
  {
    id: 'nvidia-llama-4-maverick',
    remoteModelId: 'meta/llama-4-maverick-17b-128e-instruct',
    name: 'Llama 4 Maverick 17B (NVIDIA NIM)',
    family: 'NVIDIA Build (NIM)',
    quantization: 'NIM API',
    contextWindow: '1M ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-nvidia',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: false,
    endpointUrl: 'https://integrate.api.nvidia.com/v1',
    license: 'NVIDIA_API_KEY',
    notes: '128-expert MoE multimodal model with 1M context hosted on NVIDIA NIM.',
  },
  {
    id: 'nvidia-deepseek-r1',
    remoteModelId: 'deepseek-ai/deepseek-r1',
    name: 'DeepSeek R1 (NVIDIA NIM)',
    family: 'NVIDIA Build (NIM)',
    quantization: 'NIM API',
    contextWindow: '128K ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-nvidia',
    capabilities: ['planning', 'general'],
    cachedOffline: false,
    endpointUrl: 'https://integrate.api.nvidia.com/v1',
    license: 'NVIDIA_API_KEY',
    notes: 'Open-weights reasoning model served on NVIDIA Developer NIM infrastructure.',
  },
  {
    id: 'openai-gpt-41',
    remoteModelId: 'gpt-4.1',
    name: 'OpenAI GPT-4.1',
    family: 'OpenAI API',
    quantization: 'Cloud API',
    contextWindow: '1M ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-openai',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: false,
    endpointUrl: 'https://api.openai.com/v1',
    license: 'OPENAI_API_KEY',
    notes: '1M-context cloud reasoning & agent tool calling routed through server secret.',
  },
  {
    id: 'openrouter-auto',
    remoteModelId: 'openrouter/auto',
    name: 'OpenRouter Multi-Model',
    family: 'OpenRouter API',
    quantization: 'Cloud API',
    contextWindow: '1M ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-openrouter',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: false,
    endpointUrl: 'https://openrouter.ai/api/v1',
    license: 'OPENROUTER_API_KEY',
    notes: 'Routes across 300+ hosted open and frontier models via a single OpenRouter key.',
  },
  {
    id: 'anthropic-claude-sonnet',
    remoteModelId: 'claude-sonnet-4-20250514',
    name: 'Claude Sonnet (Anthropic)',
    family: 'Anthropic API',
    quantization: 'Cloud API',
    contextWindow: '200K ctx',
    sizeGb: 0,
    ramRequiredGb: 0,
    provider: 'cloud-anthropic',
    capabilities: ['planning', 'general', 'vision', 'tool_use'],
    cachedOffline: false,
    endpointUrl: 'https://api.anthropic.com/v1',
    license: 'ANTHROPIC_API_KEY',
    notes: 'Computer-use & coding reasoning model routed via Anthropic Messages API.',
  },
];

export const DEFAULT_ROUTER_ALIASES: RouterAliases = {
  planning: 'nemotron-mini-4b-q4',
  general: 'nemotron-mini-4b-q4',
  vision: 'qwen25-vl-3b-q4',
};

export const DEFAULT_LOCAL_ENDPOINT: LocalEndpointConfig = {
  baseUrl: 'http://127.0.0.1:11434/v1',
  modelId: 'nemotron-mini',
  apiStyle: 'openai-compatible',
};

export const DEFAULT_OPENSHELL_POLICY: OpenShellPolicy = {
  networkMode: 'cloud-allowlist',
  allowUiAutomation: true,
  allowShellExec: true,
  allowAppIntents: true,
  allowClipboard: true,
  requireApprovalForDestructive: true,
  writablePaths: ['/sdcard/NocaSandbox', '/sdcard/Documents', '/data/local/tmp'],
};

export const DEFAULT_ANDROID_DEVICE: AndroidDeviceState = {
  batteryLevel: 82,
  batterySaver: false,
  wifiEnabled: true,
  airplaneMode: false,
  brightness: 68,
  flashlight: false,
  volumeLevel: 65,
  activeApp: 'home',
  lastNotification: 'OpenShell Sandbox active · Android Target Controller ready',
  notes: [
    {
      id: 'note-1',
      title: 'Field Deployment Checklist',
      body: '1. Verify Nemotron-Mini-4B Q4_K_M cache before boarding flight.\n2. Confirm OpenShell air-gapped policy.\n3. Export Termux backup script.',
      updatedAt: 'Today, 09:15',
    },
    {
      id: 'note-2',
      title: 'Termux llama-server flags',
      body: 'llama-server -m ~/models/nemotron-mini-4b-q4_k_m.gguf --port 8080 -ngl 99 -c 4096',
      updatedAt: 'Yesterday, 18:40',
    },
  ],
  browserUrl: 'https://developer.nvidia.com/open-computer-agent',
  browserTitle: 'NVIDIA NOCA Documentation',
  geminiAppInstalled: true,
  geminiHandoffs: [],
};

export const DEFAULT_SANDBOX_FILES: SandboxFile[] = [
  {
    path: '/sdcard/NocaSandbox/README.md',
    content:
      '# NOCA Pocket Sandbox\n\nAll Android agent file mutations are jailed inside approved paths under OpenShell policy enforcement.\n',
    updatedAt: '2026-12-20T09:00:00.000Z',
    sizeBytes: 121,
  },
  {
    path: '/sdcard/Documents/field-notes.txt',
    content:
      'Battery telemetry baseline: 82% charge, Vulkan backend healthy.\nOffline model Nemotron-Mini-4B verified on Snapdragon 8 Gen 3.\n',
    updatedAt: '2026-12-20T09:12:00.000Z',
    sizeBytes: 127,
  },
  {
    path: '/data/local/tmp/controller.log',
    content: '[openshell] target controller bound to android-accessibility-bridge\n[router] local cache verified\n',
    updatedAt: '2026-12-20T09:30:00.000Z',
    sizeBytes: 101,
  },
];

export const QUICK_AGENT_TASKS = [
  {
    id: 'battery-report',
    label: 'Enable Battery Saver & write report',
    prompt:
      'Open Android Settings, enable Battery Saver, lower brightness to 40%, and save a status report to /sdcard/Documents/battery-report.txt',
  },
  {
    id: 'termux-backup',
    label: 'Draft offline Termux backup script',
    prompt:
      'Write a Termux shell script to /sdcard/NocaSandbox/backup-dcim.sh that archives photos offline and inspect the sandbox directory.',
  },
  {
    id: 'summarize-notes',
    label: 'Audit field notes & create summary note',
    prompt:
      'Read /sdcard/Documents/field-notes.txt, inspect my Android notes, and create a new action-plan note offline.',
  },
  {
    id: 'cleanup-tmp',
    label: 'Clean temp logs (tests approval gate)',
    prompt:
      'Inspect /data/local/tmp and remove /data/local/tmp/controller.log using OpenShell.',
  },
  {
    id: 'gemini-handoff',
    label: 'Hand off summary to Gemini app on phone',
    prompt:
      'Read /sdcard/Documents/field-notes.txt and hand off a briefing directly to the Gemini app on my phone.',
  },
  {
    id: 'open-noca-docs',
    label: 'Open NOCA docs in Android browser',
    prompt:
      'Open the browser to https://developer.nvidia.com/open-computer-agent to review Android agent docs.',
  },
];

export function isSafeHttpUrl(rawUrl: string): boolean {
  const trimmed = rawUrl.trim();
  if (!trimmed) return false;
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === 'https:' || parsed.protocol === 'http:';
  } catch {
    return false;
  }
}

export function buildLocalEndpointUrl(
  baseUrl: string,
  apiStyle: LocalEndpointConfig['apiStyle'],
  target: 'chat' | 'tags'
): string {
  const cleaned = baseUrl.trim().replace(/\/+$/, '');
  if (apiStyle === 'ollama') {
    const ollamaRoot = cleaned.replace(/\/v1$/i, '').replace(/\/api\/(chat|tags)$/i, '');
    return `${ollamaRoot}/api/${target}`;
  }
  const openAiBase = cleaned.replace(/\/chat\/completions$/i, '').replace(/(\/v1)+$/i, '/v1');
  return target === 'chat' ? `${openAiBase}/chat/completions` : `${openAiBase}/models`;
}

export interface RouteResolution {
  backend: ResolvedBackend;
  model: ModelEntry;
  alias: `noca/${RouterAliasKey}`;
  fallbackReason?: string;
}

export function resolveRoute(
  aliasKey: RouterAliasKey,
  mode: ExecutionMode,
  isOnline: boolean,
  aliases: RouterAliases,
  models: ModelEntry[],
  policy: OpenShellPolicy
): RouteResolution {
  const alias: `noca/${RouterAliasKey}` = `noca/${aliasKey}`;
  const configuredModel = models.find((m) => m.id === aliases[aliasKey]) ?? models[0];
  const preferredCloudModel = isCloudProvider(configuredModel.provider)
    ? configuredModel
    : models.find((m) => m.provider === 'cloud-gemini') ??
      models.find((m) => isCloudProvider(m.provider)) ??
      configuredModel;
  const cachedOnDeviceModel =
    models.find((m) => m.id === configuredModel.id && m.provider === 'on-device' && m.cachedOffline) ??
    models.find((m) => m.provider === 'on-device' && m.cachedOffline && m.capabilities.includes(aliasKey)) ??
    models.find((m) => m.provider === 'on-device' && m.cachedOffline) ??
    models[0];
  const hasCachedOnDevice = models.some((m) => m.provider === 'on-device' && m.cachedOffline);

  const cloudAllowedByPolicy = policy.networkMode === 'cloud-allowlist';
  const lanAllowedByPolicy = policy.networkMode !== 'air-gapped';

  if (mode === 'offline') {
    if (configuredModel.provider === 'local-http' && lanAllowedByPolicy) {
      return { backend: 'local-http', model: configuredModel, alias };
    }
    return {
      backend: 'offline-local',
      model: cachedOnDeviceModel,
      alias,
      fallbackReason: !hasCachedOnDevice
        ? `No on-device models are cached offline; falling back to ${cachedOnDeviceModel.name}.`
        : isCloudProvider(configuredModel.provider)
          ? 'Offline mode active: rerouted from cloud model to cached on-device weights.'
          : !configuredModel.cachedOffline && configuredModel.provider === 'on-device'
            ? `${configuredModel.name} is not cached yet; using ${cachedOnDeviceModel.name}.`
            : undefined,
    };
  }

  if (mode === 'online') {
    if (!isOnline) {
      return {
        backend: 'offline-local',
        model: cachedOnDeviceModel,
        alias,
        fallbackReason: 'Device is offline: automatically fell back to on-device NOCA runtime.',
      };
    }
    if (!cloudAllowedByPolicy) {
      return {
        backend: 'offline-local',
        model: cachedOnDeviceModel,
        alias,
        fallbackReason: `OpenShell network policy is "${policy.networkMode}": cloud calls blocked, running locally.`,
      };
    }
    return { backend: 'online-cloud', model: preferredCloudModel, alias };
  }

  // Hybrid Auto mode: respect configured route when permitted, fall back gracefully when offline
  if (isCloudProvider(configuredModel.provider)) {
    if (isOnline && cloudAllowedByPolicy) {
      return { backend: 'online-cloud', model: configuredModel, alias };
    }
    return {
      backend: 'offline-local',
      model: cachedOnDeviceModel,
      alias,
      fallbackReason: !isOnline
        ? 'Hybrid failover: offline detected, switched to cached on-device model.'
        : 'Hybrid failover: OpenShell policy restricts cloud access, running locally.',
    };
  }

  if (configuredModel.provider === 'local-http') {
    if (lanAllowedByPolicy) {
      return { backend: 'local-http', model: configuredModel, alias };
    }
    return {
      backend: 'offline-local',
      model: cachedOnDeviceModel,
      alias,
      fallbackReason: 'OpenShell is air-gapped: using in-process on-device weights instead of LAN HTTP.',
    };
  }

  if (configuredModel.cachedOffline) {
    return { backend: 'offline-local', model: configuredModel, alias };
  }

  if (isOnline && cloudAllowedByPolicy) {
    return {
      backend: 'online-cloud',
      model: preferredCloudModel,
      alias,
      fallbackReason: `${configuredModel.name} is not cached offline yet; using online cloud route.`,
    };
  }

  return {
    backend: 'offline-local',
    model: cachedOnDeviceModel,
    alias,
    fallbackReason: `${configuredModel.name} is not cached; fell back to ${cachedOnDeviceModel.name}.`,
  };
}

export function isPathWritable(targetPath: string, writablePaths: string[]): boolean {
  const normalized = targetPath.trim().replace(/\/+/g, '/');
  if (!normalized.startsWith('/')) return false;
  if (normalized.includes('..')) return false;
  return writablePaths.some((prefix) => {
    const cleanPrefix = prefix.replace(/\/+$/, '');
    return normalized === cleanPrefix || normalized.startsWith(`${cleanPrefix}/`);
  });
}

export function isDestructiveCommand(command: string): boolean {
  const lower = command.toLowerCase();
  return (
    /\brm\b/.test(lower) ||
    /\bformat\b/.test(lower) ||
    /\breboot\b/.test(lower) ||
    /\bdd\b/.test(lower) ||
    /\bwipe\b/.test(lower) ||
    /\bkill\b/.test(lower)
  );
}

export function evaluateStepPolicy(
  step: Pick<AgentStep, 'type' | 'target' | 'command'>,
  policy: OpenShellPolicy
): { decision: PolicyDecision; reason: string } {
  if (step.type === 'observe' || step.type === 'plan' || step.type === 'respond') {
    return { decision: 'allowed', reason: 'Read-only reasoning step permitted inside OpenShell.' };
  }

  if (step.type === 'ui_tap' || step.type === 'ui_toggle') {
    if (!policy.allowUiAutomation) {
      return {
        decision: 'blocked',
        reason: 'Blocked by OpenShell: Android Accessibility UI automation is disabled.',
      };
    }
    return { decision: 'allowed', reason: 'Android Accessibility controller permitted.' };
  }

  if (step.type === 'app_launch' || step.type === 'note_create' || step.type === 'gemini_handoff') {
    if (!policy.allowAppIntents) {
      return {
        decision: 'blocked',
        reason: 'Blocked by OpenShell: Android App Intent launcher is disabled.',
      };
    }
    return {
      decision: 'allowed',
      reason:
        step.type === 'gemini_handoff'
          ? 'Android Gemini App Intent handoff (com.google.android.apps.bard) permitted.'
          : 'Android App Intent action permitted.',
    };
  }

  if (step.type === 'browser_open') {
    if (policy.networkMode === 'air-gapped') {
      return {
        decision: 'blocked',
        reason: 'Blocked by OpenShell: Air-Gapped offline policy forbids external browser requests.',
      };
    }
    const targetUrl = step.target ?? '';
    if (targetUrl && !isSafeHttpUrl(targetUrl)) {
      return {
        decision: 'blocked',
        reason: 'Blocked by OpenShell: Only http:// and https:// URLs are permitted in the Android browser.',
      };
    }
    return { decision: 'allowed', reason: `Browser navigation permitted under ${policy.networkMode} policy.` };
  }

  if (step.type === 'file_write') {
    const targetPath = step.target ?? '';
    if (!isPathWritable(targetPath, policy.writablePaths)) {
      return {
        decision: 'blocked',
        reason: `Blocked by OpenShell: Path "${targetPath || 'unknown'}" is outside writable sandbox mounts.`,
      };
    }
    return { decision: 'allowed', reason: `Write permitted inside jailed mount (${targetPath}).` };
  }

  if (step.type === 'shell_exec') {
    if (!policy.allowShellExec) {
      return {
        decision: 'blocked',
        reason: 'Blocked by OpenShell: Termux / OpenShell command execution is disabled.',
      };
    }
    const cmd = step.command ?? '';
    if (isDestructiveCommand(cmd) && policy.requireApprovalForDestructive) {
      return {
        decision: 'requires_approval',
        reason: 'OpenShell guardrail: Destructive shell command requires explicit human approval.',
      };
    }
    return { decision: 'allowed', reason: 'Sandboxed OpenShell command permitted.' };
  }

  return { decision: 'allowed', reason: 'Permitted by default OpenShell profile.' };
}

interface RawStepSpec {
  type: AgentActionType;
  title: string;
  detail: string;
  target?: string;
  command?: string;
  payload?: Record<string, string | number | boolean>;
}

export function buildStepsWithPolicy(rawSteps: RawStepSpec[], policy: OpenShellPolicy, runId: string): AgentStep[] {
  return rawSteps.map((raw, index) => {
    const evalResult = evaluateStepPolicy(raw, policy);
    return {
      id: `${runId}-step-${index + 1}`,
      index: index + 1,
      type: raw.type,
      title: raw.title,
      detail: raw.detail,
      target: raw.target,
      command: raw.command,
      payload: raw.payload,
      policyDecision: evalResult.decision,
      policyReason: evalResult.reason,
      status:
        evalResult.decision === 'blocked'
          ? 'blocked'
          : evalResult.decision === 'requires_approval'
            ? 'awaiting_approval'
            : 'pending',
      durationMs: 90 + ((index * 47) % 140),
    };
  });
}

export interface FuzzyAppMatch {
  appId: AndroidAppId;
  displayName: string;
}

const APP_FILLER_WORDS = new Set([
  'the',
  'my',
  'a',
  'an',
  'app',
  'application',
  'program',
  'please',
  'now',
  'for',
  'me',
  'on',
  'phone',
  'android',
  'mobile',
]);

const APP_BRAND_PREFIXES = ['google', 'samsung', 'microsoft', 'android', 'apple'];

const APP_ALIAS_GROUPS: Array<{ appId: AndroidAppId; displayName: string; aliases: string[] }> = [
  {
    appId: 'browser',
    displayName: 'Chrome',
    aliases: ['chrome', 'google chrome', 'browser', 'web browser', 'internet', 'web', 'firefox', 'brave', 'edge'],
  },
  {
    appId: 'settings',
    displayName: 'Settings',
    aliases: ['settings', 'setting', 'preferences', 'prefs', 'system settings', 'phone settings'],
  },
  {
    appId: 'notes',
    displayName: 'Notes',
    aliases: ['notes', 'note', 'notepad', 'keep', 'google keep', 'memo', 'memos'],
  },
  {
    appId: 'files',
    displayName: 'Files',
    aliases: ['files', 'file manager', 'my files', 'storage', 'folders', 'explorer', 'documents'],
  },
  {
    appId: 'terminal',
    displayName: 'Terminal',
    aliases: ['terminal', 'termux', 'shell', 'console', 'openshell', 'command line', 'cli'],
  },
  {
    appId: 'gemini',
    displayName: 'Gemini',
    aliases: ['gemini', 'google gemini', 'bard', 'assistant'],
  },
  {
    appId: 'home',
    displayName: 'Home',
    aliases: ['home', 'home screen', 'homescreen', 'launcher', 'desktop'],
  },
];

function levenshteinDistance(a: string, b: string): number {
  if (a === b) return 0;
  if (!a.length) return b.length;
  if (!b.length) return a.length;
  const prev = new Array<number>(b.length + 1);
  const curr = new Array<number>(b.length + 1);
  for (let j = 0; j <= b.length; j += 1) prev[j] = j;
  for (let i = 1; i <= a.length; i += 1) {
    curr[0] = i;
    for (let j = 1; j <= b.length; j += 1) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost);
    }
    for (let j = 0; j <= b.length; j += 1) prev[j] = curr[j];
  }
  return prev[b.length];
}

export function resolveFuzzyAppTarget(rawQuery: string): FuzzyAppMatch | null {
  const cleanedTokens = rawQuery
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .split(/\s+/)
    .filter((token) => token.length > 0 && !APP_FILLER_WORDS.has(token));

  if (cleanedTokens.length === 0) return null;

  const fullCleaned = cleanedTokens.join(' ');
  const withoutBrandTokens = cleanedTokens.filter((token) => !APP_BRAND_PREFIXES.includes(token));
  const brandStripped = withoutBrandTokens.join(' ');
  const candidates = Array.from(new Set([fullCleaned, brandStripped].filter(Boolean)));

  // 1. Exact alias match
  for (const candidate of candidates) {
    for (const group of APP_ALIAS_GROUPS) {
      if (group.aliases.includes(candidate)) {
        return { appId: group.appId, displayName: group.displayName };
      }
    }
  }

  // 2. Token / substring containment match
  for (const candidate of candidates) {
    const candidateTokens = candidate.split(' ');
    for (const group of APP_ALIAS_GROUPS) {
      for (const alias of group.aliases) {
        if (
          candidateTokens.includes(alias) ||
          (candidate.length >= 4 && alias.includes(candidate)) ||
          (alias.length >= 4 && candidate.includes(alias))
        ) {
          return { appId: group.appId, displayName: group.displayName };
        }
      }
    }
  }

  // 3. Fuzzy typo match (e.g. "crome" -> "chrome", "setings" -> "settings")
  let bestMatch: FuzzyAppMatch | null = null;
  let bestDist = Infinity;
  for (const candidate of candidates) {
    if (candidate.length < 4) continue;
    for (const group of APP_ALIAS_GROUPS) {
      for (const alias of group.aliases) {
        if (alias.includes(' ')) continue;
        const maxDist = alias.length >= 6 ? 2 : 1;
        const dist = levenshteinDistance(candidate, alias);
        if (dist <= maxDist && dist < bestDist) {
          bestDist = dist;
          bestMatch = { appId: group.appId, displayName: group.displayName };
        }
      }
    }
  }

  return bestMatch;
}

export function planOfflineNocaTask(
  prompt: string,
  device: AndroidDeviceState,
  files: SandboxFile[],
  policy: OpenShellPolicy,
  runId: string,
  attachmentName?: string
): { steps: AgentStep[]; finalResponse: string; aliasKey: RouterAliasKey } {
  const lower = prompt.toLowerCase();
  const rawSteps: RawStepSpec[] = [];
  let aliasKey: RouterAliasKey = attachmentName ? 'vision' : 'planning';

  rawSteps.push({
    type: 'observe',
    title: attachmentName ? 'Inspect attached screenshot & UI tree' : 'Observe Android target state',
    detail: attachmentName
      ? `Ground visual elements from "${attachmentName}" alongside current Android screen (${device.activeApp}).`
      : `Capture active Android view (${device.activeApp}), battery (${device.batteryLevel}%), and ${files.length} sandbox files.`,
    target: device.activeApp,
  });

  let summaryParts: string[] = [];
  let plannedBatterySaver = device.batterySaver;
  let plannedBrightness = device.brightness;

  if (lower.includes('battery') || lower.includes('brightness') || lower.includes('wifi') || lower.includes('airplane') || lower.includes('setting')) {
    rawSteps.push({
      type: 'app_launch',
      title: 'Launch Android Settings',
      detail: 'Open com.android.settings via target controller intent.',
      target: 'settings',
    });

    if (lower.includes('battery')) {
      const enable = !lower.includes('disable') && !lower.includes('turn off');
      plannedBatterySaver = enable;
      rawSteps.push({
        type: 'ui_toggle',
        title: enable ? 'Enable Battery Saver' : 'Disable Battery Saver',
        detail: `Toggle Battery Saver switch to ${enable ? 'ON' : 'OFF'} via Accessibility bridge.`,
        target: 'batterySaver',
        payload: { setting: 'batterySaver', value: enable },
      });
      summaryParts.push(`Battery Saver ${enable ? 'enabled' : 'disabled'}`);
    }

    if (lower.includes('airplane')) {
      const enable = !lower.includes('disable') && !lower.includes('turn off');
      rawSteps.push({
        type: 'ui_toggle',
        title: enable ? 'Enable Airplane Mode' : 'Disable Airplane Mode',
        detail: `Switch radio transceiver state to ${enable ? 'Air-Gapped' : 'Connected'}.`,
        target: 'airplaneMode',
        payload: { setting: 'airplaneMode', value: enable },
      });
      summaryParts.push(`Airplane Mode ${enable ? 'enabled' : 'disabled'}`);
    }

    if (lower.includes('wi-fi') || lower.includes('wifi')) {
      const enable = !lower.includes('disable') && !lower.includes('turn off');
      rawSteps.push({
        type: 'ui_toggle',
        title: enable ? 'Enable Wi-Fi' : 'Disable Wi-Fi',
        detail: `Set Android Wi-Fi adapter to ${enable ? 'ON' : 'OFF'}.`,
        target: 'wifiEnabled',
        payload: { setting: 'wifiEnabled', value: enable },
      });
      summaryParts.push(`Wi-Fi ${enable ? 'enabled' : 'disabled'}`);
    }

    const brightnessMatch = lower.match(/brightness(?:\s+to)?\s+(\d{1,3})/);
    if (brightnessMatch || lower.includes('brightness')) {
      const level = brightnessMatch ? Math.min(100, Math.max(10, Number(brightnessMatch[1]))) : 40;
      plannedBrightness = level;
      rawSteps.push({
        type: 'ui_toggle',
        title: `Set display brightness to ${level}%`,
        detail: `Adjust Android screen luminance slider to ${level}%.`,
        target: 'brightness',
        payload: { setting: 'brightness', value: level },
      });
      summaryParts.push(`brightness adjusted to ${level}%`);
    }
  }

  const explicitPathMatch = prompt.match(/(\/[a-zA-Z0-9_./-]+\.[a-zA-Z0-9]+)/);

  if (lower.includes('remove') || lower.includes('delete') || lower.includes('clean') || lower.includes('rm ')) {
    const pathToRemove = explicitPathMatch ? explicitPathMatch[1] : '/data/local/tmp/controller.log';
    rawSteps.push({
      type: 'shell_exec',
      title: 'Inspect directory before cleanup',
      detail: 'List target directory inside OpenShell sandbox.',
      command: 'ls /data/local/tmp',
    });
    rawSteps.push({
      type: 'shell_exec',
      title: `Remove ${pathToRemove}`,
      detail: 'Execute destructive file removal guarded by OpenShell approval gate.',
      command: `rm ${pathToRemove}`,
      target: pathToRemove,
    });
    summaryParts.push(`queued cleanup for ${pathToRemove}`);
  } else if (lower.includes('backup') || lower.includes('script') || lower.includes('termux')) {
    const scriptPath = explicitPathMatch ? explicitPathMatch[1] : '/sdcard/NocaSandbox/backup-dcim.sh';
    const scriptContent = [
      '#!/data/data/com.termux/files/usr/bin/bash',
      '# Generated offline by NOCA Pocket',
      'set -euo pipefail',
      'STAMP=$(date +%Y%m%d-%H%M)',
      'DEST="/sdcard/NocaSandbox/backups/dcim-$STAMP.tar.gz"',
      'mkdir -p /sdcard/NocaSandbox/backups',
      'tar -czf "$DEST" /sdcard/DCIM/Camera',
      'echo "Archived offline to $DEST"',
    ].join('\n');

    rawSteps.push({
      type: 'file_write',
      title: `Write Termux script to ${scriptPath}`,
      detail: 'Create executable offline backup script inside jailed OpenShell path.',
      target: scriptPath,
      payload: { path: scriptPath, content: scriptContent },
    });
    rawSteps.push({
      type: 'shell_exec',
      title: 'Verify sandbox directory listing',
      detail: 'Run ls inside OpenShell to confirm script creation.',
      command: 'ls /sdcard/NocaSandbox',
    });
    summaryParts.push(`wrote offline Termux script to ${scriptPath}`);
  } else if (lower.includes('report') || lower.includes('save') || lower.includes('write')) {
    const outPath = explicitPathMatch ? explicitPathMatch[1] : '/sdcard/Documents/noca-report.txt';
    const reportContent = [
      'NOCA Pocket Android Device Report',
      `Battery: ${device.batteryLevel}%`,
      `Battery Saver: ${plannedBatterySaver ? 'Enabled' : 'Disabled'}`,
      `Brightness: ${plannedBrightness}%`,
      `OpenShell Network Policy: ${policy.networkMode}`,
      `Cached Sandbox Files: ${files.length}`,
    ].join('\n');

    rawSteps.push({
      type: 'file_write',
      title: `Save report to ${outPath}`,
      detail: 'Persist device status report inside approved Android sandbox path.',
      target: outPath,
      payload: { path: outPath, content: reportContent },
    });
    summaryParts.push(`saved report to ${outPath}`);
  }

  const lowerWithoutPaths = lower.replace(/\/[a-z0-9_./-]+/g, ' ');
  const wantsNoteAction =
    /\b(summarize|audit)\b/.test(lowerWithoutPaths) ||
    /\b(create|new|take|write|inspect|add)\s+(?:an?\s+|new\s+|my\s+|action-plan\s+|android\s+)*notes?\b/.test(
      lowerWithoutPaths
    );

  if (wantsNoteAction) {
    rawSteps.push({
      type: 'shell_exec',
      title: 'Read sandbox field notes',
      detail: 'Inspect /sdcard/Documents/field-notes.txt locally.',
      command: 'cat /sdcard/Documents/field-notes.txt',
    });
    rawSteps.push({
      type: 'note_create',
      title: 'Create Android action-plan note',
      detail: 'Write structured offline summary directly into Android Notes app.',
      target: 'notes',
      payload: {
        title: 'NOCA Offline Action Summary',
        body: `Reviewed ${device.notes.length} notes and field telemetry (${device.batteryLevel}% battery). Next: keep Nemotron-Mini-4B cached, verify OpenShell air-gapped mounts, and run scheduled Termux backup.`,
      },
    });
    summaryParts.push('created offline summary note in Android Notes');
  }

  if (lower.includes('gemini') || lower.includes('hand off') || lower.includes('handoff')) {
    rawSteps.push({
      type: 'gemini_handoff',
      title: 'Hand off prompt to Android Gemini App',
      detail: 'Dispatch Android ACTION_SEND / Assist intent to com.google.android.apps.bard.',
      target: 'com.google.android.apps.bard',
      payload: {
        prompt,
      },
    });
    summaryParts.push('handed off prompt to the Gemini app on Android');
  }

  if (lower.includes('browser') || lower.includes('open web') || lower.includes('search web') || lower.includes('url')) {
    const urlMatch = prompt.match(/https?:\/\/[^\s]+/);
    const url = urlMatch ? urlMatch[0] : 'https://developer.nvidia.com/open-computer-agent';
    rawSteps.push({
      type: 'browser_open',
      title: `Open ${url}`,
      detail: 'Launch Android browser controller to inspect target URL.',
      target: url,
      payload: { url },
    });
    summaryParts.push(`opened ${url}`);
  }

  // Full-device hardware & clock commands (flashlight, volume, timer, alarm)
  if (lower.includes('flashlight') || lower.includes('torch')) {
    const enable = !lower.includes('turn off') && !lower.includes('disable') && !/\boff\b/.test(lower);
    rawSteps.push({
      type: 'ui_toggle',
      title: enable ? 'Turn on flashlight' : 'Turn off flashlight',
      detail: `Set rear camera torch to ${enable ? 'ON' : 'OFF'}.`,
      target: 'flashlight',
      payload: { setting: 'flashlight', value: enable },
    });
    summaryParts.push(`turned ${enable ? 'on' : 'off'} the flashlight`);
  }

  if (lower.includes('mute') || lower.includes('volume up') || lower.includes('louder') || lower.includes('volume down') || lower.includes('quieter')) {
    const currentVol = device.volumeLevel ?? 65;
    const nextVol = lower.includes('mute')
      ? 0
      : lower.includes('volume up') || lower.includes('louder')
        ? Math.min(100, currentVol + 20)
        : Math.max(0, currentVol - 20);
    rawSteps.push({
      type: 'ui_toggle',
      title: nextVol === 0 ? 'Mute media volume' : `Set volume to ${nextVol}%`,
      detail: `Adjust Android media audio level to ${nextVol}%.`,
      target: 'volumeLevel',
      payload: { setting: 'volumeLevel', value: nextVol },
    });
    summaryParts.push(nextVol === 0 ? 'muted the phone' : `set volume to ${nextVol}%`);
  }

  const timerMatch = lower.match(/\b(?:set|start)\s+(?:a\s+)?(\d{1,3})[-\s]?(second|sec|minute|min|hour|hr)s?\s+timer\b/);
  if (timerMatch) {
    const label = `${timerMatch[1]} ${timerMatch[2]}`;
    rawSteps.push({
      type: 'ui_toggle',
      title: `Start ${label} timer`,
      detail: `Start a ${label} countdown in Android Clock.`,
      target: 'activeTimerLabel',
      payload: { setting: 'activeTimerLabel', value: label },
    });
    summaryParts.push(`started a ${label} timer`);
  }

  const alarmMatch = lower.match(/\balarm\s+(?:for|at)\s+(\d{1,2}(?::\d{2})?\s*(?:am|pm)?)/);
  if (alarmMatch) {
    const timeStr = alarmMatch[1].trim();
    rawSteps.push({
      type: 'ui_toggle',
      title: `Set alarm for ${timeStr}`,
      detail: `Create an Android Clock alarm for ${timeStr}.`,
      target: 'activeAlarmLabel',
      payload: { setting: 'activeAlarmLabel', value: timeStr },
    });
    summaryParts.push(`set an alarm for ${timeStr}`);
  }

  const openAppMatch = prompt.match(
    /\b(?:open|launch|start|go to|pull up|bring up|switch to|show me|head to|load)\s+([^,.!?;\n]+?)(?:\s+and\s+|$)/i
  );
  if (openAppMatch && rawSteps.length === 1) {
    const rawTarget = openAppMatch[1].trim();
    const matched = resolveFuzzyAppTarget(rawTarget);
    if (matched) {
      rawSteps.push({
        type: 'app_launch',
        title: `Open ${matched.displayName}`,
        detail: `Matched "${rawTarget}" to ${matched.displayName}.`,
        target: matched.appId,
      });
      summaryParts.push(`opened ${matched.displayName}`);
    }
  }

  if (rawSteps.length === 1) {
    aliasKey = attachmentName ? 'vision' : 'general';
    rawSteps.push({
      type: 'plan',
      title: 'Plan phone task',
      detail: 'Decompose request into Android actions.',
    });
    if (attachmentName) {
      rawSteps.push({
        type: 'note_create',
        title: `Log visual analysis for ${attachmentName}`,
        detail: 'Save observation note inside Android Notes.',
        target: 'notes',
        payload: {
          title: `Visual Capture: ${attachmentName}`,
          body: `Visual analysis saved for "${attachmentName}". Request: ${prompt}`,
        },
      });
      summaryParts.push(`analyzed "${attachmentName}" and saved a note`);
    } else {
      rawSteps.push({
        type: 'shell_exec',
        title: 'Check phone status',
        detail: 'Inspect active routes and device state.',
        command: 'noca router status',
      });
      summaryParts.push('checked your device status');
    }
  }

  rawSteps.push({
    type: 'respond',
    title: 'Reply to user',
    detail: 'Confirm completed actions.',
  });

  const steps = buildStepsWithPolicy(rawSteps, policy, runId);
  const blockedCount = steps.filter((s) => s.policyDecision === 'blocked').length;
  const approvalCount = steps.filter((s) => s.policyDecision === 'requires_approval').length;

  const summarySentence =
    summaryParts.length > 0
      ? summaryParts.join(', ').replace(/^[a-z]/, (c) => c.toUpperCase())
      : 'Done';

  let finalResponse = `${summarySentence}.`;
  if (approvalCount > 0) {
    finalResponse += ` ${approvalCount} step${approvalCount > 1 ? 's need' : ' needs'} your approval first.`;
  }
  if (blockedCount > 0) {
    finalResponse += ` ${blockedCount} step${blockedCount > 1 ? 's were' : ' was'} blocked by your safety rules.`;
  }

  return { steps, finalResponse, aliasKey };
}

export function executeAgentStep(
  step: AgentStep,
  device: AndroidDeviceState,
  files: SandboxFile[],
  aliases: RouterAliases,
  models: ModelEntry[],
  policy: OpenShellPolicy
): {
  device: AndroidDeviceState;
  files: SandboxFile[];
  output: string;
  isError?: boolean;
} {
  let nextDevice = { ...device, notes: [...device.notes] };
  let nextFiles = [...files];
  let output = 'Step completed.';
  let isError = false;

  switch (step.type) {
    case 'observe':
      output = `Observed screen="${device.activeApp}", battery=${device.batteryLevel}%, batterySaver=${device.batterySaver}, files=${files.length}`;
      break;
    case 'plan':
      output = 'Generated deterministic Android controller action graph.';
      break;
    case 'app_launch': {
      const rawTarget = String(step.target || 'home');
      const validApps: AndroidAppId[] = ['home', 'settings', 'files', 'terminal', 'notes', 'browser', 'gemini'];
      const fuzzy = validApps.includes(rawTarget as AndroidAppId)
        ? null
        : resolveFuzzyAppTarget(rawTarget);
      const targetApp: AndroidAppId = validApps.includes(rawTarget as AndroidAppId)
        ? (rawTarget as AndroidAppId)
        : (fuzzy?.appId ?? 'home');
      nextDevice.activeApp = targetApp;
      nextDevice.lastNotification = `Opened ${fuzzy?.displayName ?? targetApp}`;
      output = `Foreground app switched to "${targetApp}".`;
      break;
    }
    case 'gemini_handoff': {
      const handoffText = String(step.payload?.prompt ?? step.detail);
      const prevHandoffs = Array.isArray(nextDevice.geminiHandoffs) ? nextDevice.geminiHandoffs : [];
      nextDevice.geminiHandoffs = [
        {
          id: `gem-${Date.now()}`,
          prompt: handoffText,
          timestamp: new Date().toISOString(),
          channel: 'android-intent' as const,
        },
        ...prevHandoffs,
      ].slice(0, 10);
      nextDevice.activeApp = 'gemini';
      nextDevice.lastNotification = `Handed off to Gemini app (com.google.android.apps.bard)`;
      output = `Dispatched ACTION_SEND intent to com.google.android.apps.bard with prompt (${handoffText.length} chars).`;
      break;
    }
    case 'ui_tap':
    case 'ui_toggle': {
      const setting = String(step.payload?.setting ?? step.target ?? '');
      const val = step.payload?.value;
      if (setting === 'batterySaver') {
        nextDevice.batterySaver = typeof val === 'boolean' ? val : !nextDevice.batterySaver;
        nextDevice.activeApp = 'settings';
        output = `Battery Saver is now ${nextDevice.batterySaver ? 'ON' : 'OFF'}.`;
      } else if (setting === 'wifiEnabled') {
        nextDevice.wifiEnabled = typeof val === 'boolean' ? val : !nextDevice.wifiEnabled;
        nextDevice.activeApp = 'settings';
        output = `Wi-Fi is now ${nextDevice.wifiEnabled ? 'ON' : 'OFF'}.`;
      } else if (setting === 'airplaneMode') {
        nextDevice.airplaneMode = typeof val === 'boolean' ? val : !nextDevice.airplaneMode;
        if (nextDevice.airplaneMode) nextDevice.wifiEnabled = false;
        nextDevice.activeApp = 'settings';
        output = `Airplane Mode is now ${nextDevice.airplaneMode ? 'ON' : 'OFF'}.`;
      } else if (setting === 'brightness') {
        const numeric = typeof val === 'number' ? val : 40;
        nextDevice.brightness = Math.min(100, Math.max(10, numeric));
        nextDevice.activeApp = 'settings';
        output = `Display brightness set to ${nextDevice.brightness}%.`;
      } else if (setting === 'flashlight') {
        nextDevice.flashlight = typeof val === 'boolean' ? val : !nextDevice.flashlight;
        output = `Flashlight is now ${nextDevice.flashlight ? 'ON' : 'OFF'}.`;
      } else if (setting === 'volumeLevel') {
        const numeric = typeof val === 'number' ? val : 65;
        nextDevice.volumeLevel = Math.min(100, Math.max(0, numeric));
        output = nextDevice.volumeLevel === 0 ? 'Phone muted.' : `Media volume set to ${nextDevice.volumeLevel}%.`;
      } else if (setting === 'activeTimerLabel') {
        const label = typeof val === 'string' ? val : '5 min';
        nextDevice.activeTimerLabel = label;
        output = `Timer started (${label}).`;
      } else if (setting === 'activeAlarmLabel') {
        const label = typeof val === 'string' ? val : '7:00 am';
        nextDevice.activeAlarmLabel = label;
        output = `Alarm set for ${label}.`;
      } else {
        output = `UI interaction dispatched on ${step.target ?? 'active view'}.`;
      }
      nextDevice.lastNotification = output;
      break;
    }
    case 'file_write': {
      const path = String(step.payload?.path ?? step.target ?? '/sdcard/NocaSandbox/output.txt');
      const content = String(step.payload?.content ?? step.detail);
      const now = new Date().toISOString();
      const existingIdx = nextFiles.findIndex((f) => f.path === path);
      const fileObj: SandboxFile = {
        path,
        content,
        updatedAt: now,
        sizeBytes: new TextEncoder().encode(content).length,
      };
      if (existingIdx >= 0) {
        nextFiles[existingIdx] = fileObj;
      } else {
        nextFiles.unshift(fileObj);
      }
      nextDevice.activeApp = 'files';
      nextDevice.lastNotification = `Saved ${path}`;
      output = `Wrote ${fileObj.sizeBytes} bytes to ${path}.`;
      break;
    }
    case 'note_create': {
      const title = String(step.payload?.title ?? 'NOCA Agent Note');
      const body = String(step.payload?.body ?? step.detail);
      nextDevice.notes = [
        {
          id: `note-${Date.now()}`,
          title,
          body,
          updatedAt: 'Just now',
        },
        ...nextDevice.notes,
      ];
      nextDevice.activeApp = 'notes';
      nextDevice.lastNotification = `Created note "${title}"`;
      output = `Added note "${title}" to Android Notes.`;
      break;
    }
    case 'browser_open': {
      const candidateUrl = String(
        step.payload?.url ?? step.target ?? 'https://developer.nvidia.com/open-computer-agent'
      );
      if (!isSafeHttpUrl(candidateUrl)) {
        output = 'Blocked unsafe URL scheme in Android Browser.';
        isError = true;
        break;
      }
      nextDevice.browserUrl = candidateUrl;
      nextDevice.browserTitle = new URL(candidateUrl).hostname;
      nextDevice.activeApp = 'browser';
      nextDevice.lastNotification = `Opened ${nextDevice.browserTitle}`;
      output = `Navigated Android Browser to ${candidateUrl}.`;
      break;
    }
    case 'shell_exec': {
      const cmd = step.command ?? 'noca router status';
      const cliRes = executeOpenShellCommand(cmd, nextFiles, aliases, models, policy, nextDevice);
      nextFiles = cliRes.files;
      nextDevice.activeApp = 'terminal';
      const firstLine = cliRes.output.split('\n')[0] || 'ok';
      nextDevice.lastNotification = `$ ${cmd}\n${firstLine}`;
      output = cliRes.output;
      isError = Boolean(cliRes.isError);
      break;
    }
    case 'respond':
      output = 'Response delivered to user workspace.';
      break;
  }

  return { device: nextDevice, files: nextFiles, output, ...(isError ? { isError: true } : {}) };
}

export function executeOpenShellCommand(
  rawCmd: string,
  files: SandboxFile[],
  aliases: RouterAliases,
  models: ModelEntry[],
  policy: OpenShellPolicy,
  device: AndroidDeviceState
): { output: string; files: SandboxFile[]; isError?: boolean; clear?: boolean } {
  const trimmed = rawCmd.trim();
  if (!trimmed) {
    return { output: '', files };
  }

  const nextFiles = [...files];
  const [cmd, ...args] = trimmed.split(/\s+/);

  if (cmd === 'clear') {
    return { output: '', files: nextFiles, clear: true };
  }

  if (cmd === 'help') {
    return {
      output: [
        'OpenShell Sandbox CLI (Android / Termux compatible):',
        '  ls [path]             List sandbox files',
        '  cat <path>            Display file contents',
        '  touch <path>          Create an empty file inside writable mount',
        '  echo <text> > <path>  Write text to a sandbox file',
        '  rm <path>             Remove a file from sandbox',
        '  pwd                   Print current sandbox root',
        '  uname -a              Print Android OpenShell kernel info',
        '  noca router status    Show active noca/* model routes',
        '  noca models list      List local & cloud models',
        '  noca policy check     Inspect active OpenShell security policy',
        '  noca device status    Inspect Android target device telemetry',
        '  clear                 Clear terminal history',
      ].join('\n'),
      files: nextFiles,
    };
  }

  if (cmd === 'pwd') {
    return { output: '/sdcard/NocaSandbox', files: nextFiles };
  }

  if (cmd === 'uname') {
    return {
      output: 'Linux android-openshell 6.6.30-android15 aarch64 GNU/Linux (NOCA Sandbox)',
      files: nextFiles,
    };
  }

  if (cmd === 'ls') {
    const filterPrefix = args[0] ? args[0].replace(/\/+$/, '') : '';
    const matching = filterPrefix
      ? nextFiles.filter((f) => f.path === filterPrefix || f.path.startsWith(`${filterPrefix}/`))
      : nextFiles;
    if (matching.length === 0) {
      return { output: `(no files under ${filterPrefix || '/sdcard'})`, files: nextFiles };
    }
    return {
      output: matching
        .map((f) => `${String(f.sizeBytes).padStart(6, ' ')} B  ${f.path}`)
        .join('\n'),
      files: nextFiles,
    };
  }

  if (cmd === 'cat') {
    const target = args[0];
    if (!target) return { output: 'usage: cat <path>', files: nextFiles, isError: true };
    const found = nextFiles.find((f) => f.path === target);
    if (!found) return { output: `cat: ${target}: No such file in OpenShell sandbox`, files: nextFiles, isError: true };
    return { output: found.content, files: nextFiles };
  }

  if (cmd === 'touch') {
    const target = args[0];
    if (!target) return { output: 'usage: touch <path>', files: nextFiles, isError: true };
    if (!isPathWritable(target, policy.writablePaths)) {
      return {
        output: `openshell: permission denied — "${target}" is outside writable mounts`,
        files: nextFiles,
        isError: true,
      };
    }
    if (!nextFiles.some((f) => f.path === target)) {
      nextFiles.unshift({
        path: target,
        content: '',
        updatedAt: new Date().toISOString(),
        sizeBytes: 0,
      });
    }
    return { output: `created ${target}`, files: nextFiles };
  }

  if (cmd === 'echo') {
    const redirectMatch = trimmed.match(/^echo\s+("[^"]*"|'[^']*'|[^<>]+?)\s*(>>|>)\s*([^>\s]+)$/);
    if (redirectMatch) {
      const rawText = redirectMatch[1].trim();
      const operator = redirectMatch[2];
      const target = redirectMatch[3].trim();
      const text =
        (rawText.startsWith('"') && rawText.endsWith('"')) ||
        (rawText.startsWith("'") && rawText.endsWith("'"))
          ? rawText.slice(1, -1)
          : rawText;
      if (!isPathWritable(target, policy.writablePaths)) {
        return {
          output: `openshell: permission denied — "${target}" is outside writable mounts`,
          files: nextFiles,
          isError: true,
        };
      }
      const idx = nextFiles.findIndex((f) => f.path === target);
      const nextContent =
        operator === '>>' && idx >= 0
          ? `${nextFiles[idx].content}${nextFiles[idx].content && !nextFiles[idx].content.endsWith('\n') ? '\n' : ''}${text}`
          : text;
      const bytes = new TextEncoder().encode(nextContent).length;
      const entry: SandboxFile = { path: target, content: nextContent, updatedAt: new Date().toISOString(), sizeBytes: bytes };
      if (idx >= 0) nextFiles[idx] = entry;
      else nextFiles.unshift(entry);
      return {
        output: operator === '>>' ? `appended to ${target} (${bytes} bytes total)` : `wrote ${bytes} bytes to ${target}`,
        files: nextFiles,
      };
    }
    return { output: args.join(' '), files: nextFiles };
  }

  if (cmd === 'rm') {
    const target = args[0];
    if (!target) return { output: 'usage: rm <path>', files: nextFiles, isError: true };
    if (!isPathWritable(target, policy.writablePaths)) {
      return {
        output: `openshell: blocked removal outside writable mount (${target})`,
        files: nextFiles,
        isError: true,
      };
    }
    const idx = nextFiles.findIndex((f) => f.path === target);
    if (idx < 0) return { output: `rm: ${target}: No such file`, files: nextFiles, isError: true };
    nextFiles.splice(idx, 1);
    return { output: `removed ${target}`, files: nextFiles };
  }

  if (cmd === 'noca') {
    const sub = args[0];
    const action = args[1];
    if (sub === 'router' && action === 'status') {
      const lookup = (id: string) => models.find((m) => m.id === id)?.name ?? id;
      return {
        output: [
          'noca router — active model routes:',
          `  noca/planning -> ${lookup(aliases.planning)}`,
          `  noca/general  -> ${lookup(aliases.general)}`,
          `  noca/vision   -> ${lookup(aliases.vision)}`,
        ].join('\n'),
        files: nextFiles,
      };
    }
    if (sub === 'models' && action === 'list') {
      return {
        output: models
          .map(
            (m) =>
              `${m.id.padEnd(22, ' ')} ${m.provider.padEnd(13, ' ')} ${m.cachedOffline ? 'CACHED' : 'REMOTE'}  ${m.name}`
          )
          .join('\n'),
        files: nextFiles,
      };
    }
    if (sub === 'policy' && action === 'check') {
      return {
        output: [
          `network:          ${policy.networkMode}`,
          `ui_automation:    ${policy.allowUiAutomation ? 'enabled' : 'disabled'}`,
          `shell_exec:       ${policy.allowShellExec ? 'enabled' : 'disabled'}`,
          `app_intents:      ${policy.allowAppIntents ? 'enabled' : 'disabled'}`,
          `destructive_gate: ${policy.requireApprovalForDestructive ? 'require_approval' : 'auto'}`,
          `writable_mounts:  ${policy.writablePaths.join(', ')}`,
        ].join('\n'),
        files: nextFiles,
      };
    }
    if (sub === 'device' && action === 'status') {
      return {
        output: [
          `active_app:    ${device.activeApp}`,
          `battery:       ${device.batteryLevel}% (saver: ${device.batterySaver ? 'on' : 'off'})`,
          `connectivity:  wifi=${device.wifiEnabled ? 'on' : 'off'} airplane=${device.airplaneMode ? 'on' : 'off'}`,
          `brightness:    ${device.brightness}%`,
        ].join('\n'),
        files: nextFiles,
      };
    }
    return {
      output: 'noca: try "noca router status", "noca models list", "noca policy check", or "noca device status"',
      files: nextFiles,
    };
  }

  return {
    output: `openshell: command not found: ${cmd} (type "help" for available commands)`,
    files: nextFiles,
    isError: true,
  };
}

export function generateNocaConfigYaml(
  aliases: RouterAliases,
  models: ModelEntry[],
  policy: OpenShellPolicy,
  localEndpoint: LocalEndpointConfig
): string {
  const findName = (id: string) => models.find((m) => m.id === id)?.name ?? id;
  const cachedModels = models.filter((m) => m.provider === 'on-device' && m.cachedOffline);

  return [
    '# NOCA Pocket — Android Open Computer Agent Configuration (Apache 2.0)',
    'version: 1',
    'target:',
    '  platform: android',
    '  controller: accessibility-bridge',
    '  shell: termux-openshell',
    '',
    'router:',
    `  local_endpoint: "${localEndpoint.baseUrl}"`,
    `  local_model_id: "${localEndpoint.modelId}"`,
    '  aliases:',
    `    "noca/planning": "${aliases.planning}" # ${findName(aliases.planning)}`,
    `    "noca/general": "${aliases.general}" # ${findName(aliases.general)}`,
    `    "noca/vision": "${aliases.vision}" # ${findName(aliases.vision)}`,
    '  cached_gguf_models:',
    ...(cachedModels.length > 0
      ? cachedModels.map((m) => `    - id: "${m.id}"\n      quantization: "${m.quantization}"\n      size_gb: ${m.sizeGb}`)
      : ['    []']),
    '',
    'openshell:',
    `  network_mode: "${policy.networkMode}"`,
    `  allow_ui_automation: ${policy.allowUiAutomation}`,
    `  allow_shell_exec: ${policy.allowShellExec}`,
    `  allow_app_intents: ${policy.allowAppIntents}`,
    `  allow_clipboard: ${policy.allowClipboard}`,
    `  require_approval_for_destructive: ${policy.requireApprovalForDestructive}`,
    '  writable_mounts:',
    ...policy.writablePaths.map((p) => `    - "${p}"`),
  ].join('\n');
}

export function generateAndroidTermuxScript(
  aliases: RouterAliases,
  models: ModelEntry[],
  localEndpoint: LocalEndpointConfig
): string {
  const planModel = models.find((m) => m.id === aliases.planning) ?? models[0];
  return [
    '#!/data/data/com.termux/files/usr/bin/bash',
    '# NOCA Pocket — Android Termux Local Runtime Bootstrap',
    'set -euo pipefail',
    '',
    'echo "[1/4] Installing Termux dependencies..."',
    'pkg update -y && pkg install -y git cmake clang vulkan-headers openssl',
    '',
    'echo "[2/4] Building llama.cpp with Android Vulkan / CPU support..."',
    'if [ ! -d "$HOME/llama.cpp" ]; then',
    '  git clone https://github.com/ggml-org/llama.cpp "$HOME/llama.cpp"',
    'fi',
    'cmake -S "$HOME/llama.cpp" -B "$HOME/llama.cpp/build" -DGGML_VULKAN=ON',
    'cmake --build "$HOME/llama.cpp/build" --target llama-server -j$(nproc)',
    '',
    'echo "[3/4] Creating jailed OpenShell sandbox directories..."',
    'mkdir -p /sdcard/NocaSandbox /sdcard/Documents "$HOME/models"',
    '',
    `echo "[4/4] Start local OpenAI-compatible router for ${planModel.name}:"`,
    `echo "  $HOME/llama.cpp/build/bin/llama-server -m $HOME/models/${planModel.id}.gguf --host 127.0.0.1 --port 11434 -c 4096"`,
    `echo "  Then point NOCA Pocket Local Endpoint to ${localEndpoint.baseUrl}"`,
  ].join('\n');
}
