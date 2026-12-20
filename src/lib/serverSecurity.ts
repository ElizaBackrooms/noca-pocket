import { lookup } from 'dns/promises';

export const ALLOWED_CLOUD_PROVIDERS = new Set([
  'cloud-gemini',
  'cloud-nvidia',
  'cloud-openai',
  'cloud-openrouter',
  'cloud-anthropic',
  'cloud-custom',
] as const);

export type AllowedCloudProvider =
  | 'cloud-gemini'
  | 'cloud-nvidia'
  | 'cloud-openai'
  | 'cloud-openrouter'
  | 'cloud-anthropic'
  | 'cloud-custom';

const ALLOWED_IMAGE_MIMES = new Set([
  'image/png',
  'image/jpeg',
  'image/webp',
  'image/gif',
]);

const ALLOWED_NETWORK_MODES = new Set(['air-gapped', 'local-lan', 'cloud-allowlist']);
const MODEL_ID_REGEX = /^[A-Za-z0-9._:/-]{1,120}$/;

function isBlockedIpv4Octets(a: number, b: number, c: number, d: number): boolean {
  if ([a, b, c, d].some((n) => !Number.isInteger(n) || n < 0 || n > 255)) {
    return true;
  }
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT 100.64.0.0/10
  if (a === 169 && b === 254) return true; // Link-local & cloud metadata
  if (a === 172 && b >= 16 && b <= 31) return true; // RFC1918
  if (a === 192 && b === 0 && c === 0) return true; // IETF protocol assignments
  if (a === 192 && b === 168) return true; // RFC1918
  if (a === 198 && (b === 18 || b === 19)) return true; // Benchmark / private testing
  if (a >= 224) return true; // Multicast & reserved (224.0.0.0/4, 240.0.0.0/4)
  return false;
}

export function isBlockedIpAddress(rawIp: string): boolean {
  const ip = rawIp.trim().toLowerCase().replace(/^\[|\]$/g, '');
  if (!ip) return true;

  // Standard IPv4 literal
  const ipv4Match = ip.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (ipv4Match) {
    return isBlockedIpv4Octets(
      Number(ipv4Match[1]),
      Number(ipv4Match[2]),
      Number(ipv4Match[3]),
      Number(ipv4Match[4])
    );
  }

  if (ip.includes(':')) {
    // Strip optional zone ID (e.g. fe80::1%eth0)
    const noZone = ip.split('%')[0];
    if (
      noZone === '::' ||
      noZone === '::1' ||
      noZone === '0:0:0:0:0:0:0:0' ||
      noZone === '0:0:0:0:0:0:0:1'
    ) {
      return true;
    }

    // IPv4-mapped IPv6 in dotted form: ::ffff:127.0.0.1 or ::ffff:0:127.0.0.1
    const mappedDotted = noZone.match(/^::ffff:(?:0:)?(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
    if (mappedDotted) {
      return isBlockedIpv4Octets(
        Number(mappedDotted[1]),
        Number(mappedDotted[2]),
        Number(mappedDotted[3]),
        Number(mappedDotted[4])
      );
    }

    // IPv4-mapped IPv6 normalized by WHATWG URL to hex: ::ffff:7f00:1 or ::ffff:a9fe:a9fe
    const mappedHex = noZone.match(/^::ffff:(?:0:)?([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
    if (mappedHex) {
      const hi = parseInt(mappedHex[1], 16);
      const lo = parseInt(mappedHex[2], 16);
      return isBlockedIpv4Octets((hi >> 8) & 0xff, hi & 0xff, (lo >> 8) & 0xff, lo & 0xff);
    }

    // IPv4-compatible IPv6 ::a.b.c.d or ::xxxx:yyyy
    const compatDotted = noZone.match(/^::(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
    if (compatDotted) {
      return isBlockedIpv4Octets(
        Number(compatDotted[1]),
        Number(compatDotted[2]),
        Number(compatDotted[3]),
        Number(compatDotted[4])
      );
    }

    // Link-local (fe80::/10 -> fe80..febf), unique-local (fc00::/7 -> fc/fd), multicast (ff00::/8)
    const firstHextet = noZone.split(':')[0];
    if (/^fe[89ab][0-9a-f]?$/i.test(firstHextet)) return true;
    if (/^f[cdf][0-9a-f]{2}$/i.test(firstHextet) || noZone.startsWith('fc') || noZone.startsWith('fd') || noZone.startsWith('ff')) {
      return true;
    }

    return false;
  }

  return false;
}

function isBlockedHost(hostname: string): boolean {
  const host = hostname.toLowerCase().replace(/^\[|\]$/g, '').replace(/\.+$/, '');
  if (
    !host ||
    host === 'localhost' ||
    host.endsWith('.localhost') ||
    host.endsWith('.local') ||
    host.endsWith('.internal') ||
    host.endsWith('.home.arpa') ||
    host === '0.0.0.0' ||
    host === '::1' ||
    host === '::'
  ) {
    return true;
  }

  return isBlockedIpAddress(host);
}

export function validateExternalHttpsBaseUrl(
  rawUrl: string
): { ok: true; url: string } | { ok: false; error: string } {
  const trimmed = rawUrl.trim();
  if (!trimmed) {
    return { ok: false, error: 'Custom endpoint URL is empty.' };
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return { ok: false, error: 'Custom endpoint URL is not a valid URL.' };
  }

  if (parsed.protocol !== 'https:') {
    return { ok: false, error: 'Custom cloud endpoint must use HTTPS.' };
  }

  if (parsed.username || parsed.password) {
    return { ok: false, error: 'Custom cloud endpoint must not embed credentials in the URL.' };
  }

  if (isBlockedHost(parsed.hostname)) {
    return {
      ok: false,
      error: 'Custom cloud endpoint cannot target localhost, private network, or metadata addresses.',
    };
  }

  return { ok: true, url: parsed.toString().replace(/\/+$/, '') };
}

export async function resolveAndVerifyPublicUrl(
  rawUrl: string
): Promise<{ ok: true; url: string } | { ok: false; error: string }> {
  const baseCheck = validateExternalHttpsBaseUrl(rawUrl);
  if (!baseCheck.ok) return baseCheck;

  const parsed = new URL(baseCheck.url);
  const host = parsed.hostname.replace(/^\[|\]$/g, '');

  // If hostname is already an IP literal, validateExternalHttpsBaseUrl checked it
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(host) || host.includes(':')) {
    return baseCheck;
  }

  try {
    const records = await lookup(host, { all: true, verbatim: true });
    if (!records || records.length === 0) {
      return { ok: false, error: 'Custom cloud endpoint hostname could not be resolved.' };
    }
    for (const rec of records) {
      if (isBlockedIpAddress(rec.address)) {
        return {
          ok: false,
          error: 'Custom cloud endpoint resolved to a blocked private, loopback, or metadata IP address.',
        };
      }
    }
  } catch {
    return { ok: false, error: 'Custom cloud endpoint hostname lookup failed.' };
  }

  return baseCheck;
}

export function sanitizeAgentContext(body: unknown) {
  const record = body && typeof body === 'object' ? (body as Record<string, unknown>) : {};
  const device =
    record.device && typeof record.device === 'object'
      ? (record.device as Record<string, unknown>)
      : {};
  const files = Array.isArray(record.files) ? record.files : [];
  const policy =
    record.policy && typeof record.policy === 'object'
      ? (record.policy as Record<string, unknown>)
      : {};

  const rawNetworkMode = typeof policy.networkMode === 'string' ? policy.networkMode : 'cloud-allowlist';
  const networkMode = ALLOWED_NETWORK_MODES.has(rawNetworkMode) ? rawNetworkMode : 'cloud-allowlist';

  return {
    device: {
      activeApp: typeof device.activeApp === 'string' ? device.activeApp.slice(0, 64) : 'home',
      batteryLevel:
        typeof device.batteryLevel === 'number' && Number.isFinite(device.batteryLevel)
          ? Math.min(100, Math.max(0, Math.round(device.batteryLevel)))
          : 82,
      batterySaver: Boolean(device.batterySaver),
      wifiEnabled: Boolean(device.wifiEnabled),
      airplaneMode: Boolean(device.airplaneMode),
      brightness:
        typeof device.brightness === 'number' && Number.isFinite(device.brightness)
          ? Math.min(100, Math.max(0, Math.round(device.brightness)))
          : 68,
      geminiAppInstalled: device.geminiAppInstalled !== false,
      noteCount: Array.isArray(device.notes) ? Math.min(device.notes.length, 500) : 0,
    },
    sandboxFiles: files.slice(0, 12).map((item) => {
      const f = item && typeof item === 'object' ? (item as Record<string, unknown>) : {};
      return {
        path: typeof f.path === 'string' ? f.path.slice(0, 180) : '',
        sizeBytes:
          typeof f.sizeBytes === 'number' && Number.isFinite(f.sizeBytes) && f.sizeBytes >= 0
            ? Math.min(Math.round(f.sizeBytes), 100_000_000)
            : 0,
      };
    }),
    openShellPolicy: {
      networkMode,
      allowUiAutomation: Boolean(policy.allowUiAutomation),
      allowShellExec: Boolean(policy.allowShellExec),
      allowAppIntents: policy.allowAppIntents !== false,
      writablePaths: Array.isArray(policy.writablePaths)
        ? policy.writablePaths
            .filter((p): p is string => typeof p === 'string')
            .slice(0, 8)
            .map((p) => p.slice(0, 180))
        : [],
    },
  };
}

export function scrubSecretTokens(text: string): string {
  return text
    .replace(/nvapi-[A-Za-z0-9_-]{8,}/g, '[REDACTED_KEY]')
    .replace(/sk-(?:ant-|proj-|or-v1-)?[A-Za-z0-9_-]{8,}/g, '[REDACTED_KEY]')
    .replace(/AIza[A-Za-z0-9_-]{12,}/g, '[REDACTED_KEY]')
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]{8,}/gi, 'Bearer [REDACTED]')
    .replace(/(x-api-key|x-goog-api-key)\s*[:=]\s*[^\s,;]+/gi, '$1: [REDACTED]');
}

export interface ValidatedAgentRunInput {
  prompt: string;
  provider: AllowedCloudProvider;
  modelId?: string;
  imageBase64?: string;
  imageMimeType?: string;
}

export function validateAgentRunInput(
  body: unknown
): { ok: true; value: ValidatedAgentRunInput } | { ok: false; error: string } {
  if (!body || typeof body !== 'object') {
    return { ok: false, error: 'Request body must be a JSON object.' };
  }

  const record = body as Record<string, unknown>;
  const rawPrompt = record.prompt;
  if (typeof rawPrompt !== 'string' || !rawPrompt.trim()) {
    return { ok: false, error: 'Prompt is required.' };
  }
  const prompt = rawPrompt.trim();
  if (prompt.length > 8000) {
    return { ok: false, error: 'Prompt exceeds maximum length (8,000 characters).' };
  }

  const rawProvider = record.provider === undefined ? 'cloud-gemini' : record.provider;
  if (
    typeof rawProvider !== 'string' ||
    !ALLOWED_CLOUD_PROVIDERS.has(rawProvider as AllowedCloudProvider)
  ) {
    return { ok: false, error: 'Unsupported cloud provider.' };
  }
  const provider = rawProvider as AllowedCloudProvider;

  let modelId: string | undefined;
  if (record.modelId !== undefined && record.modelId !== null && record.modelId !== '') {
    if (typeof record.modelId !== 'string' || !MODEL_ID_REGEX.test(record.modelId.trim())) {
      return { ok: false, error: 'Invalid model identifier format.' };
    }
    modelId = record.modelId.trim();
  }

  let imageBase64: string | undefined;
  let imageMimeType: string | undefined;
  if (record.imageBase64 !== undefined && record.imageBase64 !== null && record.imageBase64 !== '') {
    if (typeof record.imageBase64 !== 'string' || record.imageBase64.length > 8 * 1024 * 1024) {
      return { ok: false, error: 'Attached image exceeds maximum size limit.' };
    }
    if (typeof record.imageMimeType !== 'string' || !ALLOWED_IMAGE_MIMES.has(record.imageMimeType)) {
      return { ok: false, error: 'Unsupported image format. Use PNG, JPEG, WebP, or GIF.' };
    }
    imageBase64 = record.imageBase64;
    imageMimeType = record.imageMimeType;
  }

  return {
    ok: true,
    value: {
      prompt,
      provider,
      modelId,
      imageBase64,
      imageMimeType,
    },
  };
}

export function createSlidingWindowLimiter(options: {
  maxRequests: number;
  windowMs: number;
}) {
  const buckets = new Map<string, number[]>();

  return {
    check(key: string, now = Date.now()): { allowed: boolean; retryAfterSec: number } {
      const cutoff = now - options.windowMs;
      const existing = buckets.get(key)?.filter((ts) => ts > cutoff) ?? [];

      if (existing.length >= options.maxRequests) {
        const oldest = existing[0] ?? now;
        const retryAfterSec = Math.max(1, Math.ceil((oldest + options.windowMs - now) / 1000));
        buckets.set(key, existing);
        return { allowed: false, retryAfterSec };
      }

      existing.push(now);
      buckets.set(key, existing);

      // Keep memory bounded if many distinct IPs visit
      if (buckets.size > 2000) {
        for (const [k, stamps] of buckets.entries()) {
          if (stamps.every((ts) => ts <= cutoff)) {
            buckets.delete(k);
          }
        }
      }

      return { allowed: true, retryAfterSec: 0 };
    },
  };
}
