import 'dotenv/config';
import express from 'express';
import path from 'path';
import { fileURLToPath } from 'url';
import { GoogleGenAI } from '@google/genai';
import { createServer as createViteServer } from 'vite';
import { buildZipBuffer, collectAndroidProjectFiles } from './src/lib/androidProjectZip.ts';
import {
  createSlidingWindowLimiter,
  resolveAndVerifyPublicUrl,
  sanitizeAgentContext,
  scrubSecretTokens,
  validateAgentRunInput,
  validateExternalHttpsBaseUrl,
} from './src/lib/serverSecurity.ts';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = Number(process.env.PORT) || 3000;

function readEnvKey(name: string, placeholder: string): string | null {
  const val = process.env[name]?.trim();
  if (!val || val === placeholder) {
    return null;
  }
  return val;
}

function getProviderStatus() {
  const gemini = Boolean(readEnvKey('GEMINI_API_KEY', 'MY_GEMINI_API_KEY'));
  const nvidia = Boolean(readEnvKey('NVIDIA_API_KEY', 'MY_NVIDIA_API_KEY'));
  const openai = Boolean(readEnvKey('OPENAI_API_KEY', 'MY_OPENAI_API_KEY'));
  const openrouter = Boolean(readEnvKey('OPENROUTER_API_KEY', 'MY_OPENROUTER_API_KEY'));
  const anthropic = Boolean(readEnvKey('ANTHROPIC_API_KEY', 'MY_ANTHROPIC_API_KEY'));
  const rawCustomBase = readEnvKey('CUSTOM_OPENAI_BASE_URL', '') ?? '';
  const customApiKey = readEnvKey('CUSTOM_OPENAI_API_KEY', '');
  const validatedCustom = rawCustomBase ? validateExternalHttpsBaseUrl(rawCustomBase) : null;
  const custom = Boolean(validatedCustom?.ok && customApiKey);

  return {
    gemini,
    nvidia,
    openai,
    openrouter,
    anthropic,
    custom,
    customBaseUrl: custom && validatedCustom?.ok ? new URL(validatedCustom.url).origin : null,
  };
}

function getGeminiClient(): GoogleGenAI | null {
  const apiKey = readEnvKey('GEMINI_API_KEY', 'MY_GEMINI_API_KEY');
  if (!apiKey) {
    return null;
  }
  return new GoogleGenAI({
    apiKey,
    httpOptions: { headers: { 'User-Agent': 'aistudio-build' } },
  });
}

const NOCA_SYSTEM_INSTRUCTION = `You are a calm, helpful Android phone assistant inside NOCA Pocket.
Given a user's casual voice or text request and the current Android device state and file list, reason flexibly about what the user actually means:
- Never require exact app titles or rigid phrasing. For example, "open google chrome app", "launch crome", "open my browser", or "pull up chrome" all mean opening "browser"; "my notes" or "notepad" means "notes"; "phone settings" means "settings"; "my files" means "files"; "gemini app" means "gemini".
- Infer intent from casual spoken English, typos, and follow-up commands.

Produce a concise, structured execution plan using ONLY the allowed step types:
- "observe" (inspect device state or screenshot)
- "plan" (reasoning step)
- "app_launch" (target must be one of: "home", "settings", "files", "terminal", "notes", "browser", "gemini")
- "ui_toggle" (for Android settings: set target to "batterySaver", "wifiEnabled", "airplaneMode", or "brightness", and provide settingValue as string e.g. "true", "false", or "40")
- "file_write" (target is full path like "/sdcard/Documents/report.txt" or "/sdcard/NocaSandbox/script.sh", content is the file text)
- "note_create" (noteTitle and content for Android Notes)
- "shell_exec" (command is a sandbox command such as "ls /sdcard/NocaSandbox", "cat /sdcard/Documents/field-notes.txt", "noca router status", "rm /data/local/tmp/controller.log")
- "browser_open" (target is an https URL)
- "gemini_handoff" (hands off a prompt or summary directly to the Google Gemini app on the Android phone via com.google.android.apps.bard Intent; put the handoff prompt in "content" and target "com.google.android.apps.bard")
- "respond" (final step)

Respond ONLY with valid JSON matching:
{"finalResponse": "string", "steps": [{"type": "...", "title": "...", "detail": "...", "target": "...", "command": "...", "content": "...", "noteTitle": "...", "settingValue": "..."}]}
Keep plans tight (2 to 5 concrete steps).
CRITICAL for finalResponse: Write 1 short, natural spoken sentence confirming what you did (for example: "Opened Chrome." or "Turned on Battery Saver and lowered brightness to 35%."). NEVER mention model names, AI providers, APIs, routing, or sandbox internals.`;

const NOCA_PLAN_SCHEMA = {
  type: 'object',
  properties: {
    finalResponse: {
      type: 'string',
      description: 'One short, natural spoken sentence confirming what was done. Never mention model names or technical internals.',
    },
    steps: {
      type: 'array',
      description: 'Ordered list of Android NOCA controller steps to execute.',
      items: {
        type: 'object',
        properties: {
          type: {
            type: 'string',
            enum: [
              'observe',
              'plan',
              'app_launch',
              'ui_toggle',
              'file_write',
              'note_create',
              'shell_exec',
              'browser_open',
              'gemini_handoff',
              'respond',
            ],
          },
          title: { type: 'string' },
          detail: { type: 'string' },
          target: { type: 'string' },
          command: { type: 'string' },
          content: { type: 'string' },
          noteTitle: { type: 'string' },
          settingValue: { type: 'string' },
        },
        required: ['type', 'title', 'detail'],
      },
    },
  },
  required: ['finalResponse', 'steps'],
};

interface ParsedPlan {
  finalResponse?: string;
  steps?: Array<{
    type: string;
    title: string;
    detail: string;
    target?: string;
    command?: string;
    content?: string;
    noteTitle?: string;
    settingValue?: string;
  }>;
}

function parseModelPlanJson(rawText: string, fallbackLabel: string): ParsedPlan {
  const trimmed = rawText.trim();
  const fenceMatch = trimmed.match(/```(?:json)?\s*([\s\S]*?)```/i);
  const candidate = fenceMatch ? fenceMatch[1].trim() : trimmed;
  const start = candidate.indexOf('{');
  const end = candidate.lastIndexOf('}');
  if (start !== -1 && end > start) {
    try {
      const parsed = JSON.parse(candidate.slice(start, end + 1)) as ParsedPlan;
      if (parsed && (typeof parsed.finalResponse === 'string' || Array.isArray(parsed.steps))) {
        return parsed;
      }
    } catch {
      // Fall through to structured fallback
    }
  }

  return {
    finalResponse: trimmed || 'Done.',
    steps: [
      {
        type: 'observe',
        title: 'Read Android context',
        detail: 'Checked current device state.',
      },
      {
        type: 'respond',
        title: 'Deliver reply',
        detail: trimmed.slice(0, 220) || 'Done.',
      },
    ],
  };
}

const FALLBACK_NVIDIA_CATALOG = [
  { id: 'nvidia/nemotron-3.5-lightning', ownedBy: 'nvidia', contextHint: '1M ctx' },
  { id: 'meta/llama-4-scout-17b-16e-instruct', ownedBy: 'meta', contextHint: '1M ctx' },
  { id: 'meta/llama-4-maverick-17b-128e-instruct', ownedBy: 'meta', contextHint: '1M ctx' },
  { id: 'nvidia/llama-3.3-nemotron-super-49b-v1', ownedBy: 'nvidia', contextHint: '128K ctx' },
  { id: 'nvidia/llama-3.1-nemotron-ultra-253b-v1', ownedBy: 'nvidia', contextHint: '128K ctx' },
  { id: 'deepseek-ai/deepseek-r1', ownedBy: 'deepseek-ai', contextHint: '128K ctx' },
  { id: 'qwen/qwen2.5-coder-32b-instruct', ownedBy: 'qwen', contextHint: '128K ctx' },
  { id: 'mistralai/mistral-large-2-instruct', ownedBy: 'mistralai', contextHint: '128K ctx' },
  { id: 'google/gemma-3-27b-it', ownedBy: 'google', contextHint: '128K ctx' },
  { id: 'meta/llama-3.3-70b-instruct', ownedBy: 'meta', contextHint: '128K ctx' },
];

function inferNvidiaContextHint(modelId: string): string {
  const lower = modelId.toLowerCase();
  if (
    lower.includes('llama-4') ||
    lower.includes('nemotron-3.5') ||
    lower.includes('1m') ||
    lower.includes('gemini')
  ) {
    return '1M ctx';
  }
  if (
    lower.includes('nemotron') ||
    lower.includes('deepseek') ||
    lower.includes('qwen') ||
    lower.includes('llama-3.3')
  ) {
    return '128K ctx';
  }
  return 'NIM Cloud';
}

async function runOpenAiCompatibleChat(params: {
  endpointUrl: string;
  apiKey: string;
  modelId: string;
  textPrompt: string;
  providerName: string;
  extraHeaders?: Record<string, string>;
}): Promise<ParsedPlan> {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 30000);
  try {
    const response = await fetch(params.endpointUrl, {
      method: 'POST',
      redirect: 'error',
      signal: controller.signal,
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${params.apiKey}`,
        ...(params.extraHeaders ?? {}),
      },
      body: JSON.stringify({
        model: params.modelId,
        temperature: 0.2,
        max_tokens: 1400,
        messages: [
          { role: 'system', content: NOCA_SYSTEM_INSTRUCTION },
          { role: 'user', content: params.textPrompt },
        ],
      }),
    });

    if (!response.ok) {
      const errText = await response.text().catch(() => '');
      throw new Error(
        scrubSecretTokens(
          `${params.providerName} HTTP ${response.status}: ${errText.slice(0, 180) || response.statusText}`
        )
      );
    }

    const data = (await response.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
    };
    const content = data.choices?.[0]?.message?.content?.trim();
    if (!content) {
      throw new Error(`${params.providerName} returned an empty response.`);
    }
    return parseModelPlanJson(content, `${params.providerName} (${params.modelId})`);
  } finally {
    clearTimeout(timeout);
  }
}

async function runAnthropicChat(params: {
  apiKey: string;
  modelId: string;
  textPrompt: string;
}): Promise<ParsedPlan> {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 30000);
  try {
    const response = await fetch('https://api.anthropic.com/v1/messages', {
      method: 'POST',
      redirect: 'error',
      signal: controller.signal,
      headers: {
        'Content-Type': 'application/json',
        'x-api-key': params.apiKey,
        'anthropic-version': '2023-06-01',
      },
      body: JSON.stringify({
        model: params.modelId,
        max_tokens: 1400,
        system: NOCA_SYSTEM_INSTRUCTION,
        messages: [{ role: 'user', content: params.textPrompt }],
      }),
    });

    if (!response.ok) {
      const errText = await response.text().catch(() => '');
      throw new Error(
        scrubSecretTokens(
          `Anthropic HTTP ${response.status}: ${errText.slice(0, 180) || response.statusText}`
        )
      );
    }

    const data = (await response.json()) as {
      content?: Array<{ type?: string; text?: string }>;
    };
    const textBlock = data.content?.find((b) => b.type === 'text')?.text?.trim();
    if (!textBlock) {
      throw new Error('Anthropic returned an empty response.');
    }
    return parseModelPlanJson(textBlock, `Anthropic (${params.modelId})`);
  } finally {
    clearTimeout(timeout);
  }
}

async function startServer() {
  const app = express();
  app.set('trust proxy', 1);
  app.disable('x-powered-by');
  app.use(express.json({ limit: '10mb' }));

  const agentLimiter = createSlidingWindowLimiter({ maxRequests: 25, windowMs: 60_000 });
  const catalogLimiter = createSlidingWindowLimiter({ maxRequests: 20, windowMs: 60_000 });
  const androidExportLimiter = createSlidingWindowLimiter({ maxRequests: 30, windowMs: 60_000 });

  // Hardened response headers (iframe-compatible: intentionally omits X-Frame-Options)
  app.use((req, res, next) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Referrer-Policy', 'no-referrer');
    res.setHeader('X-DNS-Prefetch-Control', 'off');
    res.setHeader('Permissions-Policy', 'camera=(), microphone=(self), geolocation=()');
    if (req.path.startsWith('/api/')) {
      res.setHeader('Cache-Control', 'no-store');
    }
    next();
  });

  app.get('/api/health', (_req, res) => {
    const providers = getProviderStatus();
    res.json({
      ok: true,
      cloudConfigured: Object.values({
        gemini: providers.gemini,
        nvidia: providers.nvidia,
        openai: providers.openai,
        openrouter: providers.openrouter,
        anthropic: providers.anthropic,
        custom: providers.custom,
      }).some(Boolean),
      providers,
      model: 'gemini-helium',
      timestamp: new Date().toISOString(),
    });
  });

  app.get('/api/providers/status', (_req, res) => {
    res.json(getProviderStatus());
  });

  app.get('/api/providers/nvidia/models', async (req, res) => {
    const clientIp = req.ip || 'unknown';
    const limit = catalogLimiter.check(clientIp);
    if (!limit.allowed) {
      res.setHeader('Retry-After', String(limit.retryAfterSec));
      res.status(429).json({ error: 'Too many catalog requests. Please wait a moment.' });
      return;
    }

    const nvidiaKey = readEnvKey('NVIDIA_API_KEY', 'MY_NVIDIA_API_KEY');
    try {
      const headers: Record<string, string> = {
        Accept: 'application/json',
      };
      if (nvidiaKey) {
        headers.Authorization = `Bearer ${nvidiaKey}`;
      }
      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), 5000);
      let response: Response;
      try {
        response = await fetch('https://integrate.api.nvidia.com/v1/models', {
          headers,
          redirect: 'error',
          signal: controller.signal,
        });
      } finally {
        clearTimeout(timeout);
      }

      if (!response.ok) {
        res.json({
          live: false,
          configured: Boolean(nvidiaKey),
          models: FALLBACK_NVIDIA_CATALOG,
        });
        return;
      }

      const payload = (await response.json()) as {
        data?: Array<{ id?: string; owned_by?: string }>;
      };
      const rawModels = Array.isArray(payload.data) ? payload.data : [];
      const seen = new Set<string>();
      const normalized = rawModels
        .filter((m): m is { id: string; owned_by?: string } => typeof m?.id === 'string' && m.id.length > 0)
        .filter((m) => {
          if (seen.has(m.id)) return false;
          seen.add(m.id);
          return true;
        })
        .map((m) => ({
          id: m.id,
          ownedBy: m.owned_by || m.id.split('/')[0] || 'nvidia',
          contextHint: inferNvidiaContextHint(m.id),
        }));

      res.json({
        live: normalized.length > 0,
        configured: Boolean(nvidiaKey),
        models: normalized.length > 0 ? normalized : FALLBACK_NVIDIA_CATALOG,
      });
    } catch {
      res.json({
        live: false,
        configured: Boolean(nvidiaKey),
        models: FALLBACK_NVIDIA_CATALOG,
      });
    }
  });

  app.get('/api/android/files', (req, res) => {
    const limit = androidExportLimiter.check(req.ip || 'unknown');
    if (!limit.allowed) {
      res.setHeader('Retry-After', String(limit.retryAfterSec));
      res.status(429).json({ error: 'Too many requests. Please wait a moment.' });
      return;
    }
    try {
      const androidDir = path.resolve(__dirname, 'android');
      const files = collectAndroidProjectFiles(androidDir);
      res.json({
        packageName: 'com.nocapocket.android',
        minSdk: 26,
        targetSdk: 35,
        fileCount: files.length,
        files,
      });
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Unable to read Android project files.';
      res.status(500).json({ error: scrubSecretTokens(msg) });
    }
  });

  app.get('/api/android/download-zip', (req, res) => {
    const limit = androidExportLimiter.check(req.ip || 'unknown');
    if (!limit.allowed) {
      res.setHeader('Retry-After', String(limit.retryAfterSec));
      res.status(429).json({ error: 'Too many download requests. Please wait a moment.' });
      return;
    }
    try {
      const androidDir = path.resolve(__dirname, 'android');
      const files = collectAndroidProjectFiles(androidDir);
      if (files.length === 0) {
        res.status(404).json({ error: 'Native Android project directory not found.' });
        return;
      }
      const zipBuffer = buildZipBuffer(files, 'noca-pocket-android');
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader('Content-Disposition', 'attachment; filename="noca-pocket-android.zip"');
      res.setHeader('Content-Length', String(zipBuffer.length));
      res.send(zipBuffer);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Unable to package Android project ZIP.';
      res.status(500).json({ error: scrubSecretTokens(msg) });
    }
  });

  app.post('/api/agent/run', async (req, res) => {
    try {
      const clientIp = req.ip || 'unknown';
      const rateCheck = agentLimiter.check(clientIp);
      if (!rateCheck.allowed) {
        res.setHeader('Retry-After', String(rateCheck.retryAfterSec));
        res.status(429).json({
          error: `Rate limit reached. Please retry in ${rateCheck.retryAfterSec}s.`,
        });
        return;
      }

      const validated = validateAgentRunInput(req.body);
      if (!validated.ok) {
        res.status(400).json({ error: validated.error });
        return;
      }

      const { prompt, provider, modelId, imageBase64, imageMimeType } = validated.value;
      const contextSummary = JSON.stringify(sanitizeAgentContext(req.body), null, 2);

      const textPrompt = `Android target context:\n${contextSummary}\n\nUser request:\n${prompt}`;

      if (provider === 'cloud-nvidia') {
        const nvidiaKey = readEnvKey('NVIDIA_API_KEY', 'MY_NVIDIA_API_KEY');
        if (!nvidiaKey) {
          res.status(503).json({
            error:
              'NVIDIA_API_KEY is not configured in Settings > Secrets. Add your NVIDIA Developer Program key (nvapi-...) from build.nvidia.com, or switch to Offline Local mode.',
          });
          return;
        }
        const targetModel = modelId || 'nvidia/nemotron-3.5-lightning';
        const parsed = await runOpenAiCompatibleChat({
          endpointUrl: 'https://integrate.api.nvidia.com/v1/chat/completions',
          apiKey: nvidiaKey,
          modelId: targetModel,
          textPrompt,
          providerName: 'NVIDIA Build (NIM)',
        });
        res.json({
          model: `NVIDIA NIM · ${targetModel}`,
          finalResponse: parsed.finalResponse || 'Done.',
          steps: Array.isArray(parsed.steps) ? parsed.steps : [],
        });
        return;
      }

      if (provider === 'cloud-openai') {
        const openaiKey = readEnvKey('OPENAI_API_KEY', 'MY_OPENAI_API_KEY');
        if (!openaiKey) {
          res.status(503).json({
            error:
              'OPENAI_API_KEY is not configured in Settings > Secrets. Add your OpenAI API key or switch to Offline Local mode.',
          });
          return;
        }
        const targetModel = modelId || 'gpt-4.1';
        const parsed = await runOpenAiCompatibleChat({
          endpointUrl: 'https://api.openai.com/v1/chat/completions',
          apiKey: openaiKey,
          modelId: targetModel,
          textPrompt,
          providerName: 'OpenAI',
        });
        res.json({
          model: `OpenAI · ${targetModel}`,
          finalResponse: parsed.finalResponse || 'Done.',
          steps: Array.isArray(parsed.steps) ? parsed.steps : [],
        });
        return;
      }

      if (provider === 'cloud-openrouter') {
        const openRouterKey = readEnvKey('OPENROUTER_API_KEY', 'MY_OPENROUTER_API_KEY');
        if (!openRouterKey) {
          res.status(503).json({
            error:
              'OPENROUTER_API_KEY is not configured in Settings > Secrets. Add your OpenRouter key or switch to Offline Local mode.',
          });
          return;
        }
        const targetModel = modelId || 'openrouter/auto';
        const parsed = await runOpenAiCompatibleChat({
          endpointUrl: 'https://openrouter.ai/api/v1/chat/completions',
          apiKey: openRouterKey,
          modelId: targetModel,
          textPrompt,
          providerName: 'OpenRouter',
          extraHeaders: {
            'HTTP-Referer': process.env.APP_URL || 'https://noca-pocket.local',
            'X-Title': 'NOCA Pocket',
          },
        });
        res.json({
          model: `OpenRouter · ${targetModel}`,
          finalResponse: parsed.finalResponse || 'Done.',
          steps: Array.isArray(parsed.steps) ? parsed.steps : [],
        });
        return;
      }

      if (provider === 'cloud-anthropic') {
        const anthropicKey = readEnvKey('ANTHROPIC_API_KEY', 'MY_ANTHROPIC_API_KEY');
        if (!anthropicKey) {
          res.status(503).json({
            error:
              'ANTHROPIC_API_KEY is not configured in Settings > Secrets. Add your Anthropic key or switch to Offline Local mode.',
          });
          return;
        }
        const targetModel = modelId || 'claude-sonnet-4-20250514';
        const parsed = await runAnthropicChat({
          apiKey: anthropicKey,
          modelId: targetModel,
          textPrompt,
        });
        res.json({
          model: `Anthropic · ${targetModel}`,
          finalResponse: parsed.finalResponse || 'Done.',
          steps: Array.isArray(parsed.steps) ? parsed.steps : [],
        });
        return;
      }

      if (provider === 'cloud-custom') {
        const rawBase = readEnvKey('CUSTOM_OPENAI_BASE_URL', '');
        const customKey = readEnvKey('CUSTOM_OPENAI_API_KEY', '');
        if (!rawBase || !customKey) {
          res.status(503).json({
            error:
              'CUSTOM_OPENAI_BASE_URL and CUSTOM_OPENAI_API_KEY are not configured in Settings > Secrets.',
          });
          return;
        }
        const safeUrl = await resolveAndVerifyPublicUrl(rawBase);
        if (!safeUrl.ok) {
          res.status(400).json({ error: safeUrl.error });
          return;
        }
        const endpoint = safeUrl.url.endsWith('/chat/completions')
          ? safeUrl.url
          : `${safeUrl.url}/chat/completions`;
        const targetModel = modelId || 'default';
        const parsed = await runOpenAiCompatibleChat({
          endpointUrl: endpoint,
          apiKey: customKey,
          modelId: targetModel,
          textPrompt,
          providerName: 'Custom OpenAI-Compatible',
        });
        res.json({
          model: `Custom Cloud · ${targetModel}`,
          finalResponse: parsed.finalResponse || 'Done.',
          steps: Array.isArray(parsed.steps) ? parsed.steps : [],
        });
        return;
      }

      // Default: cloud-gemini via @google/genai
      const ai = getGeminiClient();
      if (!ai) {
        res.status(503).json({
          error:
            'GEMINI_API_KEY is not configured in Settings > Secrets. Switch to Offline Local mode or configure a provider secret.',
        });
        return;
      }

      const inputPayload =
        imageBase64 && imageMimeType
          ? [
              {
                type: 'image' as const,
                mime_type: imageMimeType,
                data: imageBase64,
              },
              {
                type: 'text' as const,
                text: textPrompt,
              },
            ]
          : textPrompt;

      const interaction = await ai.interactions.create({
        model: 'gemini-helium',
        input: inputPayload,
        system_instruction: NOCA_SYSTEM_INSTRUCTION,
        generation_config: {
          thinking_level: 'low',
        },
        response_format: {
          type: 'text',
          mime_type: 'application/json',
          schema: NOCA_PLAN_SCHEMA,
        },
        store: false,
      });

      const rawText = interaction.output_text?.trim();
      if (!rawText) {
        res.status(502).json({ error: 'Online cloud model returned an empty response.' });
        return;
      }

      const parsed = parseModelPlanJson(rawText, 'Gemini Helium Cloud');

      res.json({
        model: 'Gemini Helium Cloud',
        finalResponse: parsed.finalResponse || 'Done.',
        steps: Array.isArray(parsed.steps) ? parsed.steps : [],
      });
    } catch (err: unknown) {
      const safeMessage = scrubSecretTokens(
        err instanceof Error ? err.message : 'Unexpected online inference error.'
      );
      console.error('[/api/agent/run] error:', safeMessage);
      res.status(502).json({ error: safeMessage });
    }
  });

  app.all('/api/*', (_req, res) => {
    res.status(404).json({ error: 'API endpoint not found.' });
  });

  if (process.env.NODE_ENV !== 'production') {
    const vite = await createViteServer({
      server: {
        middlewareMode: true,
        hmr: false,
      },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(__dirname, 'dist');
    app.use(express.static(distPath));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distPath, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`NOCA Pocket server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start NOCA Pocket server:', scrubSecretTokens(String(err)));
  process.exit(1);
});
