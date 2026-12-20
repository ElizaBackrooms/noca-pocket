import test from 'node:test';
import assert from 'node:assert/strict';
import {
  createSlidingWindowLimiter,
  isBlockedIpAddress,
  resolveAndVerifyPublicUrl,
  sanitizeAgentContext,
  scrubSecretTokens,
  validateAgentRunInput,
  validateExternalHttpsBaseUrl,
} from './serverSecurity';

test('validateExternalHttpsBaseUrl allows public HTTPS endpoints and blocks private/metadata/HTTP/IPv6-mapped URLs', () => {
  const ok = validateExternalHttpsBaseUrl('https://api.groq.com/openai/v1/');
  assert.equal(ok.ok, true);
  if (ok.ok) {
    assert.equal(ok.url, 'https://api.groq.com/openai/v1');
  }

  const blockedCases = [
    'http://api.groq.com/openai/v1',
    'https://127.0.0.1:8080/v1',
    'https://localhost/v1',
    'https://169.254.169.254/latest/meta-data',
    'https://10.0.0.5/v1',
    'https://192.168.1.10/v1',
    'https://172.16.0.9/v1',
    'https://100.64.0.1/v1',
    'https://[::1]/v1',
    'https://[::ffff:127.0.0.1]/v1',
    'https://[::ffff:169.254.169.254]/latest/meta-data',
    'https://[::ffff:10.0.0.1]/v1',
    'https://[::ffff:192.168.1.1]/v1',
    'https://[::ffff:172.16.0.5]/v1',
    'https://[fe80::1]/v1',
    'https://[fd00::1]/v1',
    'https://0x7f000001/v1',
    'https://2130706433/v1',
    'https://user:pass@api.example.com/v1',
    'https://metadata.google.internal/v1',
  ];

  for (const url of blockedCases) {
    const res = validateExternalHttpsBaseUrl(url);
    assert.equal(res.ok, false, `Expected ${url} to be rejected`);
  }
});

test('isBlockedIpAddress blocks hex-encoded IPv4-mapped IPv6 and allows public IPs', () => {
  assert.equal(isBlockedIpAddress('::ffff:7f00:1'), true);
  assert.equal(isBlockedIpAddress('::ffff:a9fe:a9fe'), true);
  assert.equal(isBlockedIpAddress('::ffff:ac10:0001'), true);
  assert.equal(isBlockedIpAddress('fe80::1%eth0'), true);
  assert.equal(isBlockedIpAddress('8.8.8.8'), false);
  assert.equal(isBlockedIpAddress('2606:4700:4700::1111'), false);
});

test('resolveAndVerifyPublicUrl blocks non-public literal and invalid DNS targets', async () => {
  const mapped = await resolveAndVerifyPublicUrl('https://[::ffff:169.254.169.254]/latest');
  assert.equal(mapped.ok, false);
  const local = await resolveAndVerifyPublicUrl('https://localhost/v1');
  assert.equal(local.ok, false);
});

test('sanitizeAgentContext enforces strict bounds and enum allowlists', () => {
  const sanitized = sanitizeAgentContext({
    device: { activeApp: 'x'.repeat(300), batteryLevel: 999, brightness: -50 },
    policy: {
      networkMode: 'arbitrary-evil-mode',
      writablePaths: ['a'.repeat(500), 123, null, '/sdcard/NocaSandbox'],
    },
  });
  assert.equal(sanitized.device.activeApp.length, 64);
  assert.equal(sanitized.device.batteryLevel, 100);
  assert.equal(sanitized.device.brightness, 0);
  assert.equal(sanitized.openShellPolicy.networkMode, 'cloud-allowlist');
  assert.equal(sanitized.openShellPolicy.writablePaths.length, 2);
  assert.equal(sanitized.openShellPolicy.writablePaths[0].length, 180);
});

test('scrubSecretTokens redacts NVIDIA, OpenAI, Anthropic, Gemini, and Bearer credentials', () => {
  const leaked =
    'Upstream error with nvapi-AbCdEf1234567890, sk-proj-998877665544, AIzaSyD1234567890abc, and Bearer eyJhbGciOiJIUzI1NiJ9';
  const scrubbed = scrubSecretTokens(leaked);

  assert.ok(!scrubbed.includes('nvapi-AbCdEf'));
  assert.ok(!scrubbed.includes('sk-proj-9988'));
  assert.ok(!scrubbed.includes('AIzaSyD123'));
  assert.ok(!scrubbed.includes('eyJhbGci'));
  assert.ok(scrubbed.includes('[REDACTED_KEY]'));
  assert.ok(scrubbed.includes('Bearer [REDACTED]'));
});

test('validateAgentRunInput enforces provider allowlist, prompt cap, modelId pattern, and image MIME allowlist', () => {
  const valid = validateAgentRunInput({
    prompt: 'Enable battery saver',
    provider: 'cloud-nvidia',
    modelId: 'nvidia/nemotron-3.5-lightning',
  });
  assert.equal(valid.ok, true);

  const badProvider = validateAgentRunInput({
    prompt: 'Hi',
    provider: 'evil-provider',
  });
  assert.equal(badProvider.ok, false);

  const badModel = validateAgentRunInput({
    prompt: 'Hi',
    provider: 'cloud-nvidia',
    modelId: 'nvidia/model; rm -rf /',
  });
  assert.equal(badModel.ok, false);

  const badMime = validateAgentRunInput({
    prompt: 'Analyze screenshot',
    imageBase64: 'AAAA',
    imageMimeType: 'text/html',
  });
  assert.equal(badMime.ok, false);
});

test('createSlidingWindowLimiter enforces per-client caps and recovers after window expiry', () => {
  const limiter = createSlidingWindowLimiter({ maxRequests: 2, windowMs: 1000 });
  assert.equal(limiter.check('1.2.3.4', 1000).allowed, true);
  assert.equal(limiter.check('1.2.3.4', 1100).allowed, true);
  const blocked = limiter.check('1.2.3.4', 1200);
  assert.equal(blocked.allowed, false);
  assert.ok(blocked.retryAfterSec >= 1);

  // Different client still allowed
  assert.equal(limiter.check('5.6.7.8', 1200).allowed, true);
  // Original client recovers after window passes
  assert.equal(limiter.check('1.2.3.4', 2100).allowed, true);
});
