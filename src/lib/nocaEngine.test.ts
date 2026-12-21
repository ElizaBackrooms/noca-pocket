import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildLocalEndpointUrl,
  DEFAULT_ANDROID_DEVICE,
  DEFAULT_LOCAL_ENDPOINT,
  DEFAULT_MODELS,
  DEFAULT_OPENSHELL_POLICY,
  DEFAULT_ROUTER_ALIASES,
  DEFAULT_SANDBOX_FILES,
  evaluateStepPolicy,
  executeAgentStep,
  executeOpenShellCommand,
  generateNocaConfigYaml,
  isPathWritable,
  isSafeHttpUrl,
  planOfflineNocaTask,
  resolveFuzzyAppTarget,
  resolveRoute,
} from './nocaEngine';

test('isPathWritable allows jailed mounts and rejects system or traversal paths', () => {
  const mounts = ['/sdcard/NocaSandbox', '/sdcard/Documents'];
  assert.equal(isPathWritable('/sdcard/NocaSandbox/script.sh', mounts), true);
  assert.equal(isPathWritable('/sdcard/Documents/report.txt', mounts), true);
  assert.equal(isPathWritable('/system/build.prop', mounts), false);
  assert.equal(isPathWritable('/sdcard/Documents/../../etc/passwd', mounts), false);
});

test('OpenShell policy blocks shell execution when disabled and gates destructive rm commands', () => {
  const disabledPolicy = { ...DEFAULT_OPENSHELL_POLICY, allowShellExec: false };
  const blocked = evaluateStepPolicy({ type: 'shell_exec', command: 'ls /sdcard' }, disabledPolicy);
  assert.equal(blocked.decision, 'blocked');

  const gated = evaluateStepPolicy(
    { type: 'shell_exec', command: 'rm /data/local/tmp/controller.log' },
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(gated.decision, 'requires_approval');

  const airGapped = { ...DEFAULT_OPENSHELL_POLICY, networkMode: 'air-gapped' as const };
  const browserBlocked = evaluateStepPolicy(
    { type: 'browser_open', target: 'https://example.com' },
    airGapped
  );
  assert.equal(browserBlocked.decision, 'blocked');
});

test('resolveRoute falls back to cached on-device model when offline or air-gapped', () => {
  const onlineAliases = { ...DEFAULT_ROUTER_ALIASES, planning: 'cloud-gemini-helium' };
  const onlineRes = resolveRoute(
    'planning',
    'online',
    true,
    onlineAliases,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(onlineRes.backend, 'online-cloud');

  const offlineRes = resolveRoute(
    'planning',
    'online',
    false,
    onlineAliases,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(offlineRes.backend, 'offline-local');
  assert.equal(offlineRes.model.cachedOffline, true);

  const airGappedRes = resolveRoute(
    'planning',
    'online',
    true,
    onlineAliases,
    DEFAULT_MODELS,
    { ...DEFAULT_OPENSHELL_POLICY, networkMode: 'air-gapped' }
  );
  assert.equal(airGappedRes.backend, 'offline-local');
});

test('planOfflineNocaTask plans battery saver and report write and updates Android device state', () => {
  const { steps } = planOfflineNocaTask(
    'Open Android Settings, enable Battery Saver, set brightness to 35%, and save report to /sdcard/Documents/diag.txt',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-test'
  );

  assert.ok(steps.some((s) => s.type === 'ui_toggle' && s.target === 'batterySaver'));
  assert.ok(steps.some((s) => s.type === 'file_write' && s.target === '/sdcard/Documents/diag.txt'));

  let device = DEFAULT_ANDROID_DEVICE;
  let files = DEFAULT_SANDBOX_FILES;
  for (const step of steps) {
    if (step.policyDecision === 'allowed') {
      const res = executeAgentStep(step, device, files, DEFAULT_ROUTER_ALIASES, DEFAULT_MODELS, DEFAULT_OPENSHELL_POLICY);
      device = res.device;
      files = res.files;
    }
  }

  assert.equal(device.batterySaver, true);
  assert.equal(device.brightness, 35);
  assert.ok(files.some((f) => f.path === '/sdcard/Documents/diag.txt'));
});

test('executeOpenShellCommand supports ls, echo redirection, cat, rm, and noca router status', () => {
  const writeRes = executeOpenShellCommand(
    'echo "offline-ok" > /sdcard/NocaSandbox/check.txt',
    DEFAULT_SANDBOX_FILES,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY,
    DEFAULT_ANDROID_DEVICE
  );
  assert.equal(writeRes.isError, undefined);
  assert.ok(writeRes.files.some((f) => f.path === '/sdcard/NocaSandbox/check.txt'));

  const catRes = executeOpenShellCommand(
    'cat /sdcard/NocaSandbox/check.txt',
    writeRes.files,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY,
    DEFAULT_ANDROID_DEVICE
  );
  assert.equal(catRes.output, 'offline-ok');

  const routerRes = executeOpenShellCommand(
    'noca router status',
    catRes.files,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY,
    DEFAULT_ANDROID_DEVICE
  );
  assert.ok(routerRes.output.includes('noca/planning'));
  assert.ok(routerRes.output.includes('Nemotron-Mini-4B-Instruct'));
});

test('generateNocaConfigYaml includes active router aliases and OpenShell policy', () => {
  const yaml = generateNocaConfigYaml(
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY,
    DEFAULT_LOCAL_ENDPOINT
  );
  assert.ok(yaml.includes('"noca/planning": "nemotron-mini-4b-q4"'));
  assert.ok(yaml.includes('network_mode: "cloud-allowlist"'));
  assert.ok(yaml.includes('/sdcard/NocaSandbox'));
});

test('resolveRoute routes NVIDIA Build 1M-context models when online and falls back offline', () => {
  const nvidiaAliases = { ...DEFAULT_ROUTER_ALIASES, planning: 'nvidia-nemotron-35-lightning' };
  const onlineRes = resolveRoute(
    'planning',
    'hybrid',
    true,
    nvidiaAliases,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(onlineRes.backend, 'online-cloud');
  assert.equal(onlineRes.model.provider, 'cloud-nvidia');
  assert.equal(onlineRes.model.contextWindow, '1M ctx');

  const offlineRes = resolveRoute(
    'planning',
    'hybrid',
    false,
    nvidiaAliases,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(offlineRes.backend, 'offline-local');
});

test('planOfflineNocaTask supports Gemini phone app handoff and honors allowAppIntents guardrail', () => {
  const { steps } = planOfflineNocaTask(
    'Hand off my field notes to the Gemini app on my phone',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-gem'
  );
  const handoffStep = steps.find((s) => s.type === 'gemini_handoff');
  assert.ok(handoffStep);
  assert.equal(handoffStep.policyDecision, 'allowed');

  const execRes = executeAgentStep(
    handoffStep,
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(execRes.device.activeApp, 'gemini');
  assert.equal(execRes.device.geminiHandoffs?.length, 1);

  const blocked = evaluateStepPolicy(
    { type: 'gemini_handoff', target: 'com.google.android.apps.bard' },
    { ...DEFAULT_OPENSHELL_POLICY, allowAppIntents: false }
  );
  assert.equal(blocked.decision, 'blocked');
});

test('buildLocalEndpointUrl strips /v1 for Ollama and avoids duplicate /v1 for OpenAI-compatible servers', () => {
  assert.equal(
    buildLocalEndpointUrl('http://127.0.0.1:11434/v1', 'ollama', 'chat'),
    'http://127.0.0.1:11434/api/chat'
  );
  assert.equal(
    buildLocalEndpointUrl('http://127.0.0.1:11434/v1/', 'ollama', 'tags'),
    'http://127.0.0.1:11434/api/tags'
  );
  assert.equal(
    buildLocalEndpointUrl('http://127.0.0.1:8080/v1/v1/', 'openai-compatible', 'chat'),
    'http://127.0.0.1:8080/v1/chat/completions'
  );
  assert.equal(
    buildLocalEndpointUrl('http://127.0.0.1:8080/v1', 'openai-compatible', 'tags'),
    'http://127.0.0.1:8080/v1/models'
  );
});

test('planOfflineNocaTask writes accurate brightness in reports and avoids spurious notes on filenames', () => {
  const { steps: reportSteps } = planOfflineNocaTask(
    'Set brightness to 25% and save report to /sdcard/Documents/b25.txt',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-b25'
  );
  const writeStep = reportSteps.find((s) => s.type === 'file_write');
  assert.ok(writeStep);
  assert.ok(String(writeStep.payload?.content).includes('Brightness: 25%'));

  const { steps: logSteps } = planOfflineNocaTask(
    'Save a status report for my 40 logs to /sdcard/Documents/logs40.txt',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-l40'
  );
  const logWrite = logSteps.find((s) => s.type === 'file_write');
  assert.ok(logWrite);
  assert.ok(String(logWrite.payload?.content).includes(`Brightness: ${DEFAULT_ANDROID_DEVICE.brightness}%`));

  const { steps: handoffSteps } = planOfflineNocaTask(
    'Read /sdcard/Documents/field-notes.txt and hand off a briefing directly to the Gemini app on my phone.',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-handoff-clean'
  );
  assert.ok(handoffSteps.some((s) => s.type === 'gemini_handoff'));
  assert.equal(handoffSteps.some((s) => s.type === 'note_create'), false);
});

test('executeOpenShellCommand handles echo overwrite, append (>>), quoted >, and propagates isError', () => {
  const overwrite = executeOpenShellCommand(
    'echo "a > b" > /sdcard/NocaSandbox/echo-test.txt',
    DEFAULT_SANDBOX_FILES,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY,
    DEFAULT_ANDROID_DEVICE
  );
  assert.equal(overwrite.isError, undefined);
  assert.equal(
    overwrite.files.find((f) => f.path === '/sdcard/NocaSandbox/echo-test.txt')?.content,
    'a > b'
  );

  const appended = executeOpenShellCommand(
    'echo line2 >> /sdcard/NocaSandbox/echo-test.txt',
    overwrite.files,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY,
    DEFAULT_ANDROID_DEVICE
  );
  assert.equal(appended.isError, undefined);
  assert.equal(
    appended.files.find((f) => f.path === '/sdcard/NocaSandbox/echo-test.txt')?.content,
    'a > b\nline2'
  );

  const failingStep = executeAgentStep(
    {
      id: 's-fail',
      index: 1,
      type: 'shell_exec',
      title: 'Missing file',
      detail: 'Test failure propagation',
      command: 'cat /sdcard/NocaSandbox/does-not-exist.txt',
      policyDecision: 'allowed',
      policyReason: 'Test',
      status: 'pending',
      durationMs: 10,
    },
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(failingStep.isError, true);
  assert.ok(failingStep.output.includes('No such file'));
});

test('isSafeHttpUrl and browser_open reject javascript: and data: schemes while allowing https:', () => {
  assert.equal(isSafeHttpUrl('https://build.nvidia.com'), true);
  assert.equal(isSafeHttpUrl('http://127.0.0.1:11434'), true);
  assert.equal(isSafeHttpUrl('javascript:alert(1)'), false);
  assert.equal(isSafeHttpUrl('data:text/html,<script>alert(1)</script>'), false);
  assert.equal(isSafeHttpUrl('file:///etc/passwd'), false);

  const jsPolicy = evaluateStepPolicy(
    { type: 'browser_open', target: 'javascript:alert(1)' },
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(jsPolicy.decision, 'blocked');

  const dataPolicy = evaluateStepPolicy(
    { type: 'browser_open', target: 'data:text/html,hi' },
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(dataPolicy.decision, 'blocked');

  const execUnsafe = executeAgentStep(
    {
      id: 's-js',
      index: 1,
      type: 'browser_open',
      title: 'Unsafe link',
      detail: 'Should be blocked',
      target: 'javascript:alert(1)',
      policyDecision: 'allowed',
      policyReason: 'Bypassed check test',
      status: 'pending',
      durationMs: 10,
    },
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_ROUTER_ALIASES,
    DEFAULT_MODELS,
    DEFAULT_OPENSHELL_POLICY
  );
  assert.equal(execUnsafe.isError, true);
  assert.notEqual(execUnsafe.device.browserUrl, 'javascript:alert(1)');
});

test('resolveFuzzyAppTarget matches casual phrasing, brand prefixes, and voice typos', () => {
  assert.deepEqual(resolveFuzzyAppTarget('google chrome app'), { appId: 'browser', displayName: 'Chrome' });
  assert.deepEqual(resolveFuzzyAppTarget('my chrome browser please'), { appId: 'browser', displayName: 'Chrome' });
  assert.deepEqual(resolveFuzzyAppTarget('crome'), { appId: 'browser', displayName: 'Chrome' });
  assert.deepEqual(resolveFuzzyAppTarget('my notes app'), { appId: 'notes', displayName: 'Notes' });
  assert.deepEqual(resolveFuzzyAppTarget('android setings'), { appId: 'settings', displayName: 'Settings' });
  assert.deepEqual(resolveFuzzyAppTarget('google gemini app'), { appId: 'gemini', displayName: 'Gemini' });
  assert.equal(resolveFuzzyAppTarget('app'), null);
});

test('planOfflineNocaTask handles casual app launch phrases and returns clean natural replies', () => {
  const result = planOfflineNocaTask(
    'open google chrome app',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-chrome'
  );
  const launchStep = result.steps.find((s) => s.type === 'app_launch');
  assert.ok(launchStep);
  assert.equal(launchStep.target, 'browser');
  assert.equal(result.finalResponse, 'Opened Chrome.');
  assert.equal(/nemotron|openshell|noca pocket|model/i.test(result.finalResponse), false);
});

test('planOfflineNocaTask and executeAgentStep handle full-device flashlight, volume, timer, and alarm controls', () => {
  const torchPlan = planOfflineNocaTask(
    'turn on flashlight and set a 5 minute timer',
    DEFAULT_ANDROID_DEVICE,
    DEFAULT_SANDBOX_FILES,
    DEFAULT_OPENSHELL_POLICY,
    'run-hw-1'
  );
  let dev = DEFAULT_ANDROID_DEVICE;
  let files = DEFAULT_SANDBOX_FILES;
  for (const step of torchPlan.steps) {
    if (step.policyDecision === 'allowed') {
      const res = executeAgentStep(step, dev, files, DEFAULT_ROUTER_ALIASES, DEFAULT_MODELS, DEFAULT_OPENSHELL_POLICY);
      dev = res.device;
      files = res.files;
    }
  }
  assert.equal(dev.flashlight, true);
  assert.equal(dev.activeTimerLabel, '5 minute');

  const alarmPlan = planOfflineNocaTask(
    'mute phone and set alarm for 7:30 am',
    dev,
    files,
    DEFAULT_OPENSHELL_POLICY,
    'run-hw-2'
  );
  for (const step of alarmPlan.steps) {
    if (step.policyDecision === 'allowed') {
      const res = executeAgentStep(step, dev, files, DEFAULT_ROUTER_ALIASES, DEFAULT_MODELS, DEFAULT_OPENSHELL_POLICY);
      dev = res.device;
      files = res.files;
    }
  }
  assert.equal(dev.volumeLevel, 0);
  assert.equal(dev.activeAlarmLabel, '7:30 am');
});



