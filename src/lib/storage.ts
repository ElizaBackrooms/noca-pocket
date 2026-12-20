import {
  DEFAULT_ANDROID_DEVICE,
  DEFAULT_LOCAL_ENDPOINT,
  DEFAULT_MODELS,
  DEFAULT_OPENSHELL_POLICY,
  DEFAULT_ROUTER_ALIASES,
  DEFAULT_SANDBOX_FILES,
} from './nocaEngine';
import type {
  AgentRun,
  AndroidDeviceState,
  AuditEntry,
  ExecutionMode,
  LocalEndpointConfig,
  ModelEntry,
  OpenShellPolicy,
  RouterAliases,
  SandboxFile,
} from './types';

const STORAGE_KEY = 'noca_pocket_state_v1';

export interface PersistedNocaState {
  mode: ExecutionMode;
  forceOffline: boolean;
  darkMode: boolean;
  voiceRepliesEnabled: boolean;
  models: ModelEntry[];
  aliases: RouterAliases;
  localEndpoint: LocalEndpointConfig;
  policy: OpenShellPolicy;
  device: AndroidDeviceState;
  files: SandboxFile[];
  runs: AgentRun[];
  auditLog: AuditEntry[];
}

export function getDefaultPersistedState(): PersistedNocaState {
  return {
    mode: 'hybrid',
    forceOffline: false,
    darkMode: false,
    voiceRepliesEnabled: false,
    models: DEFAULT_MODELS,
    aliases: DEFAULT_ROUTER_ALIASES,
    localEndpoint: DEFAULT_LOCAL_ENDPOINT,
    policy: DEFAULT_OPENSHELL_POLICY,
    device: DEFAULT_ANDROID_DEVICE,
    files: DEFAULT_SANDBOX_FILES,
    runs: [],
    auditLog: [
      {
        id: 'audit-init',
        timestamp: new Date().toISOString(),
        actionType: 'observe',
        summary: 'OpenShell Sandbox initialized with Android Accessibility bridge',
        decision: 'allowed',
        reason: 'Default OpenShell profile verified on startup.',
      },
    ],
  };
}

export function loadPersistedState(): PersistedNocaState {
  const fallback = getDefaultPersistedState();
  if (typeof window === 'undefined') return fallback;
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return fallback;
    const parsed = JSON.parse(raw) as Partial<PersistedNocaState>;
    const savedModels = Array.isArray(parsed.models) && parsed.models.length > 0 ? parsed.models : [];
    const savedIds = new Set(savedModels.map((m) => m.id));
    const mergedModels =
      savedModels.length > 0
        ? [...savedModels, ...DEFAULT_MODELS.filter((m) => !savedIds.has(m.id))]
        : fallback.models;
    return {
      ...fallback,
      ...parsed,
      voiceRepliesEnabled: Boolean(parsed.voiceRepliesEnabled),
      models: mergedModels,
      aliases: parsed.aliases ? { ...fallback.aliases, ...parsed.aliases } : fallback.aliases,
      localEndpoint: parsed.localEndpoint
        ? { ...fallback.localEndpoint, ...parsed.localEndpoint }
        : fallback.localEndpoint,
      policy: parsed.policy ? { ...fallback.policy, ...parsed.policy } : fallback.policy,
      device: parsed.device
        ? { ...fallback.device, ...parsed.device, geminiHandoffs: parsed.device.geminiHandoffs ?? [] }
        : fallback.device,
      files: Array.isArray(parsed.files) ? parsed.files : fallback.files,
      runs: Array.isArray(parsed.runs) ? parsed.runs : fallback.runs,
      auditLog: Array.isArray(parsed.auditLog) ? parsed.auditLog : fallback.auditLog,
    };
  } catch {
    return fallback;
  }
}

export function savePersistedState(state: PersistedNocaState): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Ignore storage quota errors cleanly
  }
}

export function clearPersistedState(): PersistedNocaState {
  if (typeof window !== 'undefined') {
    window.localStorage.removeItem(STORAGE_KEY);
  }
  return getDefaultPersistedState();
}
