import React, { useEffect, useRef, useState } from 'react';
import {
  CheckCircle2,
  Cloud,
  Download,
  HardDrive,
  Link2,
  Loader2,
  Plus,
  RefreshCw,
  Search,
  Trash2,
  Upload,
} from 'lucide-react';
import { buildLocalEndpointUrl, isCloudProvider, isSafeHttpUrl } from '../lib/nocaEngine';
import type {
  LocalEndpointConfig,
  ModelEntry,
  ModelProvider,
  OpenShellPolicy,
  ProviderStatusMap,
  RouterAliases,
  RouterAliasKey,
} from '../lib/types';

interface ModelRouterViewProps {
  models: ModelEntry[];
  aliases: RouterAliases;
  localEndpoint: LocalEndpointConfig;
  policy: OpenShellPolicy;
  providerStatus: ProviderStatusMap;
  onUpdateAlias: (alias: RouterAliasKey, modelId: string) => void;
  onToggleCacheModel: (modelId: string) => void;
  onImportGgufModel: (fileName: string, sizeBytes: number) => void;
  onAddCatalogModel: (model: ModelEntry) => void;
  onRemoveCustomModel: (modelId: string) => void;
  onUpdateLocalEndpoint: (next: LocalEndpointConfig) => void;
}

interface NvidiaCatalogItem {
  id: string;
  ownedBy: string;
  contextHint: string;
}

const ALIAS_ROWS: { key: RouterAliasKey; alias: string; purpose: string }[] = [
  {
    key: 'planning',
    alias: 'noca/planning',
    purpose: 'Multi-step Android task decomposition and tool-call planning',
  },
  {
    key: 'general',
    alias: 'noca/general',
    purpose: 'Fast offline summaries, notes, and Termux script generation',
  },
  {
    key: 'vision',
    alias: 'noca/vision',
    purpose: 'Android screenshot grounding and Accessibility UI inspection',
  },
];

function providerShortLabel(provider: ModelProvider): string {
  switch (provider) {
    case 'cloud-nvidia':
      return 'NVIDIA Build (NIM)';
    case 'cloud-gemini':
      return 'Google Gemini';
    case 'cloud-openai':
      return 'OpenAI';
    case 'cloud-openrouter':
      return 'OpenRouter';
    case 'cloud-anthropic':
      return 'Anthropic';
    case 'cloud-custom':
      return 'Custom Cloud';
    case 'local-http':
      return 'Local HTTP';
    default:
      return 'On-Device';
  }
}

export const ModelRouterView: React.FC<ModelRouterViewProps> = ({
  models,
  aliases,
  localEndpoint,
  policy,
  providerStatus,
  onUpdateAlias,
  onToggleCacheModel,
  onImportGgufModel,
  onAddCatalogModel,
  onRemoveCustomModel,
  onUpdateLocalEndpoint,
}) => {
  const [cachingId, setCachingId] = useState<string | null>(null);
  const [endpointDraft, setEndpointDraft] = useState(localEndpoint);
  const [probeState, setProbeState] = useState<{
    status: 'idle' | 'probing' | 'ok' | 'error';
    message: string;
  }>({ status: 'idle', message: '' });

  useEffect(() => {
    setEndpointDraft(localEndpoint);
  }, [localEndpoint]);

  const [nvidiaCatalog, setNvidiaCatalog] = useState<NvidiaCatalogItem[] | null>(null);
  const [catalogMeta, setCatalogMeta] = useState<{ live: boolean; loading: boolean; error: string }>({
    live: false,
    loading: false,
    error: '',
  });
  const [catalogSearch, setCatalogSearch] = useState('');

  const ggufInputRef = useRef<HTMLInputElement | null>(null);

  const cachedOnDevice = models.filter((m) => m.provider === 'on-device' && m.cachedOffline);
  const totalCachedGb = cachedOnDevice.reduce((sum, m) => sum + m.sizeGb, 0);
  const cloudModels = models.filter((m) => isCloudProvider(m.provider));

  const providerRows: {
    id: keyof Omit<ProviderStatusMap, 'customBaseUrl'>;
    label: string;
    envVar: string;
    note: string;
    configured: boolean;
  }[] = [
    {
      id: 'nvidia',
      label: 'NVIDIA Developer Program (NIM)',
      envVar: 'NVIDIA_API_KEY',
      note: 'build.nvidia.com · 1M-context Nemotron 3.5, Llama 4 Scout & Maverick, DeepSeek R1',
      configured: providerStatus.nvidia,
    },
    {
      id: 'gemini',
      label: 'Google Gemini API',
      envVar: 'GEMINI_API_KEY',
      note: 'Gemini Helium Cloud · 1M context multimodal vision & planning',
      configured: providerStatus.gemini,
    },
    {
      id: 'openai',
      label: 'OpenAI',
      envVar: 'OPENAI_API_KEY',
      note: 'GPT-4.1 · 1M context OpenAI-compatible routing',
      configured: providerStatus.openai,
    },
    {
      id: 'openrouter',
      label: 'OpenRouter',
      envVar: 'OPENROUTER_API_KEY',
      note: 'Unified multi-model router across 200+ open & frontier models',
      configured: providerStatus.openrouter,
    },
    {
      id: 'anthropic',
      label: 'Anthropic',
      envVar: 'ANTHROPIC_API_KEY',
      note: 'Claude Sonnet 4 · 200K context reasoning & tool execution',
      configured: providerStatus.anthropic,
    },
    {
      id: 'custom',
      label: 'Custom OpenAI-Compatible Endpoint',
      envVar: 'CUSTOM_OPENAI_BASE_URL + CUSTOM_OPENAI_API_KEY',
      note: providerStatus.customBaseUrl
        ? `Active base URL: ${providerStatus.customBaseUrl}`
        : 'Groq, Together, Fireworks, or self-hosted vLLM/NIM',
      configured: providerStatus.custom,
    },
  ];

  const handleCacheClick = (model: ModelEntry) => {
    if (model.cachedOffline) {
      onToggleCacheModel(model.id);
      return;
    }
    setCachingId(model.id);
    window.setTimeout(() => {
      onToggleCacheModel(model.id);
      setCachingId(null);
    }, 550);
  };

  const handleGgufUpload = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    onImportGgufModel(file.name, file.size);
    if (ggufInputRef.current) ggufInputRef.current.value = '';
  };

  const handleFetchNvidiaCatalog = async () => {
    setCatalogMeta({ live: false, loading: true, error: '' });
    try {
      const res = await fetch('/api/providers/nvidia/models');
      if (!res.ok) {
        throw new Error(`Catalog returned HTTP ${res.status}`);
      }
      const data = (await res.json()) as {
        live: boolean;
        models: NvidiaCatalogItem[];
      };
      setNvidiaCatalog(Array.isArray(data.models) ? data.models : []);
      setCatalogMeta({ live: Boolean(data.live), loading: false, error: '' });
    } catch (err: unknown) {
      setCatalogMeta({
        live: false,
        loading: false,
        error: err instanceof Error ? err.message : 'Unable to reach NVIDIA catalog proxy.',
      });
    }
  };

  const handleAddNvidiaModel = (item: NvidiaCatalogItem) => {
    const cleanId = `nvidia-cat-${item.id.replace(/[^a-z0-9]+/gi, '-').toLowerCase()}`;
    const displayName = item.id
      .split('/')
      .pop()
      ?.replace(/-/g, ' ')
      .replace(/\b\w/g, (c) => c.toUpperCase()) || item.id;

    onAddCatalogModel({
      id: cleanId,
      name: `${displayName} (NIM)`,
      family: 'NVIDIA Build (NIM)',
      quantization: 'NIM Cloud FP8',
      sizeGb: 0,
      ramRequiredGb: 0,
      provider: 'cloud-nvidia',
      remoteModelId: item.id,
      contextWindow: item.contextHint.replace(/\s*ctx$/i, ''),
      capabilities: ['planning', 'general', 'tool_use'],
      cachedOffline: false,
      license: 'NVIDIA Developer API',
      notes: `Added from NVIDIA Build catalog (${item.id}). Routed server-side via NVIDIA_API_KEY.`,
      isCustom: true,
    });
  };

  const handleSaveEndpoint = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isSafeHttpUrl(endpointDraft.baseUrl)) {
      setProbeState({
        status: 'error',
        message: 'Local endpoint URL must be a valid http:// or https:// address.',
      });
      return;
    }
    onUpdateLocalEndpoint(endpointDraft);
    setProbeState({
      status: 'ok',
      message: `Saved local route ${endpointDraft.baseUrl} (${endpointDraft.modelId}).`,
    });
  };

  const handleTestEndpoint = async () => {
    if (!isSafeHttpUrl(endpointDraft.baseUrl)) {
      setProbeState({
        status: 'error',
        message: 'Local endpoint URL must be a valid http:// or https:// address.',
      });
      return;
    }
    if (policy.networkMode === 'air-gapped') {
      setProbeState({
        status: 'error',
        message:
          'OpenShell network policy is Air-Gapped. Switch to Local LAN Only in Sandbox to probe 127.0.0.1 or LAN endpoints.',
      });
      return;
    }

    const probeUrl = buildLocalEndpointUrl(
      endpointDraft.baseUrl,
      endpointDraft.apiStyle,
      'tags'
    );
    setProbeState({ status: 'probing', message: `Probing ${probeUrl}...` });
    const start = performance.now();

    try {
      const controller = new AbortController();
      const timer = window.setTimeout(() => controller.abort(), 3500);
      const res = await fetch(probeUrl, { signal: controller.signal });
      window.clearTimeout(timer);
      const elapsed = Math.round(performance.now() - start);
      if (!res.ok) {
        setProbeState({
          status: 'error',
          message: `Endpoint responded with HTTP ${res.status} (${elapsed} ms).`,
        });
        return;
      }
      onUpdateLocalEndpoint({
        ...endpointDraft,
        lastVerifiedAt: new Date().toISOString(),
        lastLatencyMs: elapsed,
      });
      setProbeState({
        status: 'ok',
        message: `Connected to local inference server in ${elapsed} ms.`,
      });
    } catch {
      setProbeState({
        status: 'error',
        message:
          'Could not reach local server from browser. Start llama-server or Ollama with CORS enabled on your Android Termux host or LAN PC.',
      });
    }
  };

  const filteredNvidiaCatalog = (nvidiaCatalog ?? []).filter((item) => {
    if (!catalogSearch.trim()) return true;
    const q = catalogSearch.toLowerCase();
    return item.id.toLowerCase().includes(q) || item.ownedBy.toLowerCase().includes(q);
  });

  return (
    <div className="space-y-6">
      {/* Section 1: NOCA Router Alias Table */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <div>
            <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              NOCA Model Router
            </h2>
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
              Map each NOCA task alias to cached on-device GGUF weights, a local Termux/Ollama server, NVIDIA Build (1M ctx), Gemini, or other cloud APIs.
            </p>
          </div>
          <span className="text-xs font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385]">
            {cachedOnDevice.length} cached · {totalCachedGb.toFixed(1)} GB local · {cloudModels.length} cloud
          </span>
        </div>

        <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] mt-2">
          {ALIAS_ROWS.map((row) => (
            <div
              key={row.key}
              className="py-4 flex flex-col md:flex-row md:items-center justify-between gap-3"
            >
              <div>
                <label
                  htmlFor={`router-select-${row.key}`}
                  className="font-mono text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]"
                >
                  {row.alias}
                </label>
                <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">{row.purpose}</p>
              </div>

              <select
                id={`router-select-${row.key}`}
                value={aliases[row.key]}
                onChange={(e) => onUpdateAlias(row.key, e.target.value)}
                className="min-h-[44px] md:w-[420px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3 py-2 text-sm text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53] cursor-pointer"
              >
                {models.map((m) => {
                  const ctxSuffix = m.contextWindow
                    ? ` (${m.contextWindow.replace(/\s*ctx$/i, '')})`
                    : '';
                  const tag =
                    m.provider === 'on-device'
                      ? m.cachedOffline
                        ? ' (Offline)'
                        : ' (Uncached)'
                      : ctxSuffix;
                  return (
                    <option key={m.id} value={m.id}>
                      {m.name} · {providerShortLabel(m.provider)}
                      {tag}
                    </option>
                  );
                })}
              </select>
            </div>
          ))}
        </div>
      </section>

      {/* Section 2: NVIDIA Developer Program (1M Context) & Multi-Provider Cloud Catalog */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 space-y-5">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <div>
            <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              NVIDIA Build (1M Context) & Multi-Provider Cloud APIs
            </h2>
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
              All cloud API keys stay server-side via environment secrets (Settings &gt; Secrets) or android/local.properties for native APK builds.
            </p>
          </div>
          <button
            type="button"
            onClick={handleFetchNvidiaCatalog}
            disabled={catalogMeta.loading}
            className="inline-flex items-center justify-center gap-2 min-h-[44px] px-4 rounded-xl bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] disabled:opacity-60 text-[#FCF9F2] text-xs font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            {catalogMeta.loading ? (
              <>
                <Loader2 className="w-4 h-4 animate-spin" aria-hidden="true" />
                <span>Loading NVIDIA Catalog</span>
              </>
            ) : (
              <>
                <RefreshCw className="w-4 h-4" aria-hidden="true" />
                <span>Browse Live NVIDIA Catalog</span>
              </>
            )}
          </button>
        </div>

        {/* Server-Side Secret Readiness Summary (Read-Only, Zero Key Inputs) */}
        <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] rounded-xl border border-[#EDE7D7] dark:border-[#2C2722] bg-[#F7F3EA]/70 dark:bg-[#1B1815] px-4">
          {providerRows.map((row) => (
            <div
              key={row.id}
              className="py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-2"
            >
              <div className="min-w-0">
                <p className="text-xs font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                  {row.label}
                </p>
                <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
                  <span className="font-mono text-[11px]">{row.envVar}</span> · {row.note}
                </p>
              </div>
              <span
                className={`text-xs font-medium shrink-0 whitespace-nowrap ${
                  row.configured
                    ? 'text-[#486349] dark:text-[#A7C79E]'
                    : 'text-[#857C6E] dark:text-[#9C9385]'
                }`}
              >
                {row.configured ? 'Ready via Secrets' : 'Configure in Settings > Secrets'}
              </span>
            </div>
          ))}
        </div>

        {/* Live NVIDIA Build Model Catalog Browser */}
        {catalogMeta.error && (
          <p className="text-xs text-[#9E3F37] dark:text-[#E8948C]">{catalogMeta.error}</p>
        )}

        {nvidiaCatalog && (
          <div className="rounded-xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#171512] p-4 space-y-3">
            <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
              <p className="text-xs font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                NVIDIA Build Catalog ({filteredNvidiaCatalog.length} models ·{' '}
                {catalogMeta.live ? 'Live integrate.api.nvidia.com' : 'Curated NIM Catalog'})
              </p>
              <div className="relative sm:w-64">
                <Search
                  className="w-3.5 h-3.5 text-[#857C6E] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
                  aria-hidden="true"
                />
                <input
                  type="text"
                  value={catalogSearch}
                  onChange={(e) => setCatalogSearch(e.target.value)}
                  placeholder="Filter models (e.g. llama-4, nemotron)..."
                  aria-label="Filter NVIDIA Build catalog models"
                  className="w-full min-h-[38px] pl-8 pr-3 rounded-lg border border-[#DFD7C5] dark:border-[#3A342D] bg-[#FCF9F2] dark:bg-[#221F1B] text-xs text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53]"
                />
              </div>
            </div>

            <div className="max-h-60 overflow-y-auto divide-y divide-[#EDE7D7] dark:divide-[#2C2722]">
              {filteredNvidiaCatalog.slice(0, 30).map((item) => {
                const alreadyAdded = models.some((m) => m.remoteModelId === item.id);
                return (
                  <div
                    key={item.id}
                    className="py-2.5 flex items-center justify-between gap-3"
                  >
                    <div className="min-w-0">
                      <p className="text-xs font-mono text-[#2B2721] dark:text-[#F3EDE2] truncate">
                        {item.id}
                      </p>
                      <p className="text-[11px] text-[#726A5D] dark:text-[#9C9385]">
                        {item.ownedBy} · {item.contextHint}
                      </p>
                    </div>
                    <button
                      type="button"
                      disabled={alreadyAdded}
                      onClick={() => handleAddNvidiaModel(item)}
                      className="inline-flex items-center gap-1 min-h-[36px] px-3 rounded-lg border border-[#DFD7C5] dark:border-[#3A342D] bg-[#FCF9F2] dark:bg-[#292520] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] disabled:opacity-50 text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] whitespace-nowrap shrink-0 cursor-pointer"
                    >
                      {alreadyAdded ? (
                        <>
                          <CheckCircle2 className="w-3.5 h-3.5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
                          <span>In Router</span>
                        </>
                      ) : (
                        <>
                          <Plus className="w-3.5 h-3.5" aria-hidden="true" />
                          <span>Add to Router</span>
                        </>
                      )}
                    </button>
                  </div>
                );
              })}
            </div>
          </div>
        )}

        {/* Active Cloud Models List */}
        <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722]">
          {cloudModels.map((model) => {
            const isActivePlanning = aliases.planning === model.id;
            return (
              <div
                key={model.id}
                className="py-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
              >
                <div className="space-y-0.5 min-w-0">
                  <div className="flex items-center gap-2">
                    <Cloud className="w-3.5 h-3.5 text-[#486349] dark:text-[#A7C79E] shrink-0" aria-hidden="true" />
                    <h3 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2] truncate">
                      {model.name}
                    </h3>
                  </div>
                  <p className="text-xs font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385]">
                    {providerShortLabel(model.provider)} · {(model.contextWindow || '128K').replace(/\s*ctx$/i, '')} ctx ·{' '}
                    {model.remoteModelId || model.id}
                  </p>
                  <p className="text-xs text-[#5B5449] dark:text-[#B6AEA0]">{model.notes}</p>
                </div>

                <div className="flex items-center gap-2 shrink-0">
                  <button
                    type="button"
                    onClick={() => onUpdateAlias('planning', model.id)}
                    className={`min-h-[40px] px-3.5 rounded-xl text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
                      isActivePlanning
                        ? 'bg-[#EAEFE6] dark:bg-[#263026] text-[#364F38] dark:text-[#B8D6AF] border border-[#CAD6C4] dark:border-[#3A4A3A]'
                        : 'border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26]'
                    }`}
                  >
                    {isActivePlanning ? 'Active on noca/planning' : 'Route to noca/planning'}
                  </button>

                  {model.isCustom && (
                    <button
                      type="button"
                      onClick={() => onRemoveCustomModel(model.id)}
                      aria-label={`Remove model ${model.name}`}
                      className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] text-[#726A5D] hover:text-[#9E3F37] dark:hover:text-[#E8948C] cursor-pointer"
                    >
                      <Trash2 className="w-4 h-4" aria-hidden="true" />
                    </button>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </section>

      {/* Section 3: On-Device Open-Weight Model Library + GGUF Import */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <div>
            <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              On-Device Open-Weight Models
            </h2>
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
              Cache quantized weights for air-gapped Android execution or import a local GGUF checkpoint from device storage.
            </p>
          </div>

          <div>
            <input
              ref={ggufInputRef}
              id="gguf-file-upload"
              type="file"
              accept=".gguf,.bin,.onnx,.safetensors"
              onChange={handleGgufUpload}
              className="sr-only"
            />
            <label
              htmlFor="gguf-file-upload"
              className="inline-flex items-center gap-2 min-h-[44px] px-4 py-2 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] transition-colors cursor-pointer whitespace-nowrap"
            >
              <Upload className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>Import GGUF File</span>
            </label>
          </div>
        </div>

        <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] mt-2">
          {models
            .filter((m) => m.provider === 'on-device')
            .map((model) => {
              const isBusy = cachingId === model.id;
              return (
                <div
                  key={model.id}
                  className="py-4 flex flex-col sm:flex-row sm:items-center justify-between gap-4"
                >
                  <div className="space-y-1 min-w-0">
                    <div className="flex items-center gap-2">
                      <h3 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                        {model.name}
                      </h3>
                      {model.cachedOffline && (
                        <span className="inline-flex items-center gap-1 text-xs font-medium text-[#486349] dark:text-[#A7C79E]">
                          <CheckCircle2 className="w-3.5 h-3.5" aria-hidden="true" />
                          Cached Offline
                        </span>
                      )}
                    </div>
                    <p className="text-xs font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385]">
                      {model.family} · {model.quantization} · {model.sizeGb.toFixed(1)} GB · {model.ramRequiredGb.toFixed(1)} GB RAM · {model.license}
                    </p>
                    <p className="text-xs text-[#5B5449] dark:text-[#B6AEA0]">{model.notes}</p>
                  </div>

                  <div className="flex items-center gap-2 shrink-0">
                    <button
                      type="button"
                      disabled={isBusy}
                      onClick={() => handleCacheClick(model)}
                      className={`inline-flex items-center justify-center gap-2 min-h-[44px] px-4 rounded-xl text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
                        model.cachedOffline
                          ? 'border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-[#5B5449] dark:text-[#C6BEB0] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26]'
                          : 'bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] text-[#FCF9F2]'
                      }`}
                    >
                      {isBusy ? (
                        <>
                          <Loader2 className="w-4 h-4 animate-spin" aria-hidden="true" />
                          <span>Caching Weights</span>
                        </>
                      ) : model.cachedOffline ? (
                        <>
                          <HardDrive className="w-4 h-4" aria-hidden="true" />
                          <span>Remove Cache</span>
                        </>
                      ) : (
                        <>
                          <Download className="w-4 h-4" aria-hidden="true" />
                          <span>Cache Offline</span>
                        </>
                      )}
                    </button>

                    {model.isCustom && (
                      <button
                        type="button"
                        onClick={() => onRemoveCustomModel(model.id)}
                        aria-label={`Delete custom model ${model.name}`}
                        className="min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] text-[#726A5D] hover:text-[#9E3F37] dark:hover:text-[#E8948C] cursor-pointer"
                      >
                        <Trash2 className="w-4 h-4" aria-hidden="true" />
                      </button>
                    )}
                  </div>
                </div>
              );
            })}
        </div>
      </section>

      {/* Section 4: Local Termux / Ollama / NVIDIA NIM Endpoint */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6">
        <div className="pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
            Local HTTP Server Bridge (Termux, Ollama, llama.cpp, Local NIM)
          </h2>
          <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
            Connect directly to an OpenAI-compatible local runtime running on your Android phone (127.0.0.1) or local Wi-Fi RTX workstation.
          </p>
        </div>

        <form onSubmit={handleSaveEndpoint} className="mt-4 grid grid-cols-1 md:grid-cols-3 gap-4">
          <div>
            <label
              htmlFor="local-endpoint-url"
              className="block text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0] mb-1.5"
            >
              Base URL
            </label>
            <input
              id="local-endpoint-url"
              type="url"
              value={endpointDraft.baseUrl}
              onChange={(e) => setEndpointDraft({ ...endpointDraft, baseUrl: e.target.value })}
              placeholder="http://127.0.0.1:11434/v1"
              className="w-full min-h-[44px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3 py-2 text-sm font-mono text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53]"
            />
          </div>

          <div>
            <label
              htmlFor="local-endpoint-model"
              className="block text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0] mb-1.5"
            >
              Local Model Identifier
            </label>
            <input
              id="local-endpoint-model"
              type="text"
              value={endpointDraft.modelId}
              onChange={(e) => setEndpointDraft({ ...endpointDraft, modelId: e.target.value })}
              placeholder="nemotron-mini"
              className="w-full min-h-[44px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3 py-2 text-sm font-mono text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53]"
            />
          </div>

          <div>
            <label
              htmlFor="local-endpoint-style"
              className="block text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0] mb-1.5"
            >
              Protocol
            </label>
            <select
              id="local-endpoint-style"
              value={endpointDraft.apiStyle}
              onChange={(e) =>
                setEndpointDraft({
                  ...endpointDraft,
                  apiStyle: e.target.value as LocalEndpointConfig['apiStyle'],
                })
              }
              className="w-full min-h-[44px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3 py-2 text-sm text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53]"
            >
              <option value="openai-compatible">OpenAI-Compatible (/v1)</option>
              <option value="ollama">Ollama Native (/api)</option>
            </select>
          </div>

          <div className="md:col-span-3 flex flex-wrap items-center justify-between gap-3 pt-1">
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="submit"
                className="min-h-[44px] px-4 rounded-xl bg-[#2B2721] dark:bg-[#F3EDE2] text-[#FCF9F2] dark:text-[#2B2721] text-xs font-medium hover:opacity-90 transition-opacity cursor-pointer"
              >
                Save Endpoint
              </button>
              <button
                type="button"
                onClick={handleTestEndpoint}
                disabled={probeState.status === 'probing'}
                className="inline-flex items-center gap-2 min-h-[44px] px-4 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] cursor-pointer"
              >
                <Link2 className="w-4 h-4" aria-hidden="true" />
                <span>{probeState.status === 'probing' ? 'Testing...' : 'Test Endpoint'}</span>
              </button>
            </div>

            {probeState.message && (
              <p
                className={`text-xs ${
                  probeState.status === 'error'
                    ? 'text-[#9E3F37] dark:text-[#E8948C]'
                    : 'text-[#486349] dark:text-[#A7C79E]'
                }`}
              >
                {probeState.message}
              </p>
            )}
          </div>
        </form>
      </section>
    </div>
  );
};
