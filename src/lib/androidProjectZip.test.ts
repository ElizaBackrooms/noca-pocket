import fs from 'fs';
import os from 'os';
import path from 'path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { buildZipBuffer, collectAndroidProjectFiles } from './androidProjectZip';

test('collectAndroidProjectFiles discovers all core native Android Kotlin and Gradle files', () => {
  const androidDir = path.resolve(process.cwd(), 'android');
  const files = collectAndroidProjectFiles(androidDir);
  const paths = files.map((f) => f.relativePath);

  assert.ok(files.length >= 16, `Expected >= 16 native Android files, found ${files.length}`);
  assert.ok(paths.includes('settings.gradle.kts'));
  assert.ok(paths.includes('app/build.gradle.kts'));
  assert.ok(paths.includes('app/src/main/AndroidManifest.xml'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/MainActivity.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/NocaAccessibilityService.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/NocaAgentCoordinator.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/NocaLiveAgentService.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/NocaOverlayController.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/NocaDeviceActions.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/NocaVoiceController.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/agent/GeminiAppBridge.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/sandbox/OpenShellSandbox.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/router/NocaModelRouter.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/router/CloudProviderClient.kt'));
  assert.ok(paths.includes('app/src/main/java/com/nocapocket/android/security/SecureKeyVault.kt'));
  assert.ok(paths.includes('app/src/test/java/com/nocapocket/android/NocaCoreTest.kt'));
  assert.ok(paths.includes('app/src/main/res/xml/data_extraction_rules.xml'));
  assert.ok(paths.includes('app/src/main/res/xml/backup_rules.xml'));
  assert.ok(paths.includes('.github/workflows/build-apk.yml'));
  assert.ok(paths.includes('local.properties.example'));

  const byPath = new Map(files.map((f) => [f.relativePath, f.content]));
  const gradle = byPath.get('app/build.gradle.kts') ?? '';
  assert.ok(gradle.includes('versionCode = 6'));
  assert.ok(gradle.includes('versionName = "1.5.1"'));
  assert.ok(!gradle.includes('applicationIdSuffix = ".debug"'));
  assert.ok(byPath.get('app/src/main/AndroidManifest.xml')?.includes('REQUEST_IGNORE_BATTERY_OPTIMIZATIONS'));
  assert.ok(byPath.get('app/src/main/java/com/nocapocket/android/model/NocaModels.kt')?.includes('NetworkPolicyMode.CLOUD_ALLOWLIST'));
  assert.ok(byPath.get('app/src/main/res/xml/noca_accessibility_service.xml')?.includes('flagDefault|flagReportViewIds'));
  assert.ok(byPath.get('app/src/main/res/xml/noca_accessibility_service.xml')?.includes('android:canTakeScreenshot="true"'));
  const a11ySrc = byPath.get('app/src/main/java/com/nocapocket/android/agent/NocaAccessibilityService.kt') ?? '';
  assert.ok(a11ySrc.includes('captureScreenBase64'));
  assert.ok(a11ySrc.includes('clampGesturePoint'));
  assert.ok(a11ySrc.includes('AccessibilityDiagnostics'));
  assert.ok(a11ySrc.includes('openAccessibilitySettings'));
  assert.ok(a11ySrc.includes('typeTextReliable'));
  assert.ok(byPath.get('.github/workflows/build-apk.yml')?.includes('testDebugUnitTest'));
});

test('collectAndroidProjectFiles excludes local.properties, keystores, .env files, and symlinks', () => {
  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'noca-zip-sec-'));
  try {
    fs.writeFileSync(path.join(tempDir, 'settings.gradle.kts'), 'rootProject.name = "test"');
    fs.writeFileSync(path.join(tempDir, 'local.properties'), 'NVIDIA_API_KEY=nvapi-super-secret');
    fs.writeFileSync(path.join(tempDir, 'release.keystore'), 'fake-keystore');
    fs.writeFileSync(path.join(tempDir, '.env'), 'GEMINI_API_KEY=AIzaSecret');
    fs.writeFileSync(path.join(tempDir, 'google-services.json'), '{}');
    fs.symlinkSync('/etc/hosts', path.join(tempDir, 'escape-link.txt'));

    const files = collectAndroidProjectFiles(tempDir);
    const paths = files.map((f) => f.relativePath);
    assert.deepEqual(paths, ['settings.gradle.kts']);
  } finally {
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
});

test('buildZipBuffer produces a valid PKZIP archive with local header and EOCD signatures', () => {
  const androidDir = path.resolve(process.cwd(), 'android');
  const files = collectAndroidProjectFiles(androidDir);
  const zip = buildZipBuffer(files);

  // Verify PK\x03\x04 local header at offset 0
  assert.equal(zip.readUInt32LE(0), 0x04034b50);
  // Verify PK\x05\x06 EOCD signature at end - 22
  assert.equal(zip.readUInt32LE(zip.length - 22), 0x06054b50);
  // Verify entry count inside EOCD matches file count
  assert.equal(zip.readUInt16LE(zip.length - 12), files.length);
});
