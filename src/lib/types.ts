export type ExecutionMode = 'offline' | 'hybrid' | 'online';

export type ModelProvider =
  | 'on-device'
  | 'local-http'
  | 'cloud-gemini'
  | 'cloud-nvidia'
  | 'cloud-openai'
  | 'cloud-openrouter'
  | 'cloud-anthropic'
  | 'cloud-custom';

export type RouterAliasKey = 'planning' | 'general' | 'vision';

export interface ModelEntry {
  id: string;
  remoteModelId?: string;
  name: string;
  family: string;
  quantization: string;
  contextWindow?: string;
  sizeGb: number;
  ramRequiredGb: number;
  provider: ModelProvider;
  capabilities: ('planning' | 'general' | 'vision' | 'tool_use')[];
  cachedOffline: boolean;
  endpointUrl?: string;
  license: string;
  notes: string;
  isCustom?: boolean;
}

export interface ProviderStatusMap {
  gemini: boolean;
  nvidia: boolean;
  openai: boolean;
  openrouter: boolean;
  anthropic: boolean;
  custom: boolean;
  customBaseUrl?: string;
}

export interface RouterAliases {
  planning: string;
  general: string;
  vision: string;
}

export type NetworkPolicyMode = 'air-gapped' | 'local-lan' | 'cloud-allowlist';

export interface OpenShellPolicy {
  networkMode: NetworkPolicyMode;
  allowUiAutomation: boolean;
  allowShellExec: boolean;
  allowAppIntents: boolean;
  allowClipboard: boolean;
  requireApprovalForDestructive: boolean;
  writablePaths: string[];
}

export interface SandboxFile {
  path: string;
  content: string;
  updatedAt: string;
  sizeBytes: number;
}

export interface AndroidNote {
  id: string;
  title: string;
  body: string;
  updatedAt: string;
}

export type AndroidAppId = 'home' | 'settings' | 'files' | 'terminal' | 'notes' | 'browser' | 'gemini';

export interface GeminiHandoffRecord {
  id: string;
  prompt: string;
  timestamp: string;
  channel: 'android-intent' | 'accessibility-bridge';
}

export interface AndroidDeviceState {
  batteryLevel: number;
  batterySaver: boolean;
  wifiEnabled: boolean;
  airplaneMode: boolean;
  brightness: number;
  flashlight?: boolean;
  volumeLevel?: number;
  activeTimerLabel?: string;
  activeAlarmLabel?: string;
  activeApp: AndroidAppId;
  lastNotification: string;
  notes: AndroidNote[];
  browserUrl: string;
  browserTitle: string;
  geminiAppInstalled?: boolean;
  geminiHandoffs?: GeminiHandoffRecord[];
}

export type AgentActionType =
  | 'observe'
  | 'plan'
  | 'ui_tap'
  | 'ui_toggle'
  | 'app_launch'
  | 'gemini_handoff'
  | 'shell_exec'
  | 'file_write'
  | 'browser_open'
  | 'note_create'
  | 'respond';

export type PolicyDecision = 'allowed' | 'requires_approval' | 'blocked';

export type StepStatus =
  | 'pending'
  | 'running'
  | 'awaiting_approval'
  | 'completed'
  | 'blocked'
  | 'rejected';

export interface AgentStep {
  id: string;
  index: number;
  type: AgentActionType;
  title: string;
  detail: string;
  target?: string;
  command?: string;
  payload?: Record<string, string | number | boolean>;
  policyDecision: PolicyDecision;
  policyReason: string;
  status: StepStatus;
  output?: string;
  durationMs: number;
}

export type ResolvedBackend = 'offline-local' | 'local-http' | 'online-cloud';

export interface AgentRun {
  id: string;
  prompt: string;
  createdAt: string;
  modeUsed: ResolvedBackend;
  modelName: string;
  aliasUsed: `noca/${RouterAliasKey}`;
  steps: AgentStep[];
  finalResponse: string;
  attachmentName?: string;
  error?: string;
}

export interface AuditEntry {
  id: string;
  timestamp: string;
  actionType: AgentActionType | 'shell_cli';
  summary: string;
  decision: PolicyDecision;
  reason: string;
}

export interface LocalEndpointConfig {
  baseUrl: string;
  modelId: string;
  apiStyle: 'openai-compatible' | 'ollama';
  lastVerifiedAt?: string;
  lastLatencyMs?: number;
}

export interface ShellHistoryItem {
  id: string;
  command: string;
  output: string;
  isError?: boolean;
  timestamp: string;
}
