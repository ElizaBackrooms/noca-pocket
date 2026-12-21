import React, { useEffect, useState } from 'react';
import {
  BookOpen,
  Check,
  Code2,
  Copy,
  Download,
  FolderArchive,
  RotateCcw,
  ShieldCheck,
  Smartphone,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { generateAndroidTermuxScript, generateNocaConfigYaml } from '../lib/nocaEngine';
import type {
  LocalEndpointConfig,
  ModelEntry,
  OpenShellPolicy,
  RouterAliases,
} from '../lib/types';
import { PWAInstallButton } from './PWAInstallButton';
import setupInstallApkImg from '../assets/images/setup_step_install_apk_1797808301174.jpg';
import setupRestrictedImg from '../assets/images/setup_step_restricted_settings_1797808302326.jpg';
import setupAccessibilityImg from '../assets/images/setup_step_accessibility_1797808303209.jpg';
import setupLiveCallImg from '../assets/images/setup_step_live_call_1797808304442.jpg';

const BEGINNER_SETUP_STEPS = [
  {
    step: 'Step 1',
    title: 'Download & Install the App on Your Phone',
    image: setupInstallApkImg,
    imageAlt: 'Android APK installation screen showing Allow from this source and the Install button',
    bullets: [
      'Tap "Download Android Project (.zip)" below and build the APK (either push to GitHub so Actions builds app-debug.apk automatically, or open in Android Studio).',
      'Transfer app-debug.apk to your Android phone and tap it in your Files or Downloads app.',
      'If Android asks to allow installing unknown apps, tap Settings -> turn on "Allow from this source", then tap Install.',
    ],
  },
  {
    step: 'Step 2',
    title: 'Unlock "Restricted Settings" (Android 13, 14, 15)',
    image: setupRestrictedImg,
    imageAlt: 'Android App Info screen showing the top-right three-dot menu and Allow restricted settings option',
    bullets: [
      'Because this app was installed directly (not from the Play Store), Android blocks Accessibility until you unlock it once.',
      'Open your phone Settings -> Apps -> See all apps -> tap NOCA Pocket.',
      'Tap the 3-dot menu (⋮) in the top-right corner and tap "Allow restricted settings". Enter your phone PIN or fingerprint.',
      'Tip: If you do not see the 3-dot menu yet, try Step 3 once first — Android shows the option right after your first attempt.',
    ],
  },
  {
    step: 'Step 3',
    title: 'Turn On Phone Control (Accessibility)',
    image: setupAccessibilityImg,
    imageAlt: 'Android Accessibility settings showing Downloaded apps, NOCA Pocket switch turned on, and Allow button',
    bullets: [
      'First uninstall any older NOCA Pocket build so only one "NOCA Pocket Controller" appears in Android Accessibility Settings.',
      'Open NOCA Pocket -> tap "Accessibility Settings" -> tap "Downloaded apps" (Pixel/Android) or "Installed apps" (Samsung) -> tap "NOCA Pocket Controller" -> flip ON -> tap Allow.',
      'Tap "Unrestricted Battery" (or "Fix Battery Sleep" in the Device tab) so Android and Samsung never disconnect Accessibility in the background. You can verify live screen reading in the Device tab Diagnostics card.',
    ],
  },
  {
    step: 'Step 4',
    title: 'Add a Free API Key & Start a Live Voice Call',
    image: setupLiveCallImg,
    imageAlt: 'NOCA Pocket app showing Phone Control Active and a Live Voice Call in progress with End Call button',
    bullets: [
      'Open the Keys tab in NOCA Pocket and paste a free Gemini or NVIDIA Developer API key (your key is encrypted in Android hardware Keystore).',
      'Go to the Agent tab and tap "Start Call" — it works like a live phone call!',
      'Speak naturally ("open google chrome app", "turn on battery saver", "take a note"). Keep giving tasks back-to-back, and say "hang up" or tap End Call when finished.',
    ],
  },
];

interface AndroidProjectFileEntry {
  relativePath: string;
  sizeBytes: number;
  content: string;
}

interface AndroidSetupViewProps {
  browserOnline: boolean;
  forceOffline: boolean;
  onToggleForceOffline: () => void;
  aliases: RouterAliases;
  models: ModelEntry[];
  policy: OpenShellPolicy;
  localEndpoint: LocalEndpointConfig;
  onResetAllData: () => void;
}

export const AndroidSetupView: React.FC<AndroidSetupViewProps> = ({
  browserOnline,
  forceOffline,
  onToggleForceOffline,
  aliases,
  models,
  policy,
  localEndpoint,
  onResetAllData,
}) => {
  const [copiedKey, setCopiedKey] = useState<'yaml' | 'termux' | 'kotlin' | null>(null);
  const [confirmReset, setConfirmReset] = useState(false);
  const [androidFiles, setAndroidFiles] = useState<AndroidProjectFileEntry[]>([]);
  const [selectedAndroidPath, setSelectedAndroidPath] = useState<string>('');
  const [androidLoadError, setAndroidLoadError] = useState<string>('');

  const yamlText = generateNocaConfigYaml(aliases, models, policy, localEndpoint);
  const termuxScript = generateAndroidTermuxScript(aliases, models, localEndpoint);

  useEffect(() => {
    let cancelled = false;
    fetch('/api/android/files')
      .then(async (res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return res.json() as Promise<{ files?: AndroidProjectFileEntry[] }>;
      })
      .then((data) => {
        if (cancelled) return;
        const list = Array.isArray(data.files) ? data.files : [];
        setAndroidFiles(list);
        const preferred =
          list.find((f) => f.relativePath.endsWith('NocaAccessibilityService.kt')) ?? list[0];
        if (preferred) setSelectedAndroidPath(preferred.relativePath);
      })
      .catch(() => {
        if (!cancelled) {
          setAndroidLoadError('Native Android project inspector requires the local server connection.');
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const selectedAndroidFile =
    androidFiles.find((f) => f.relativePath === selectedAndroidPath) ?? androidFiles[0] ?? null;

  const handleCopy = async (key: 'yaml' | 'termux' | 'kotlin', text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedKey(key);
      window.setTimeout(() => setCopiedKey(null), 2000);
    } catch {
      // Clipboard fallback ignored silently
    }
  };

  const handleDownload = (filename: string, content: string) => {
    const blob = new Blob([content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  };

  const effectiveOnline = browserOnline && !forceOffline;

  return (
    <div className="space-y-6">
      {/* Beginner Step-by-Step Visual Setup Guide */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 space-y-5">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <BookOpen className="w-5 h-5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
              <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Step-by-Step Beginner Setup Guide (With Screenshots)
              </h2>
            </div>
            <p className="text-sm text-[#5B5449] dark:text-[#B6AEA0] leading-relaxed">
              Follow these 4 visual steps on your Android phone to install NOCA Pocket, unlock full phone control, and start talking in Live Call mode.
            </p>
          </div>
          <a
            href="/api/android/download-zip"
            download="noca-pocket-android.zip"
            className="inline-flex items-center justify-center gap-2 min-h-[44px] px-4 py-2 rounded-xl bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] text-[#FCF9F2] text-sm font-medium transition-colors whitespace-nowrap shrink-0"
          >
            <Download className="w-4 h-4 shrink-0" aria-hidden="true" />
            <span>Download Android Project</span>
          </a>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-5">
          {BEGINNER_SETUP_STEPS.map((item) => (
            <article
              key={item.step}
              className="rounded-2xl border border-[#E7E0CE] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] overflow-hidden flex flex-col"
            >
              <div className="aspect-[16/10] w-full bg-[#EFE9DC] dark:bg-[#26221D] overflow-hidden border-b border-[#E7E0CE] dark:border-[#332E28]">
                <img
                  src={item.image}
                  alt={item.imageAlt}
                  referrerPolicy="no-referrer"
                  className="w-full h-full object-cover"
                />
              </div>
              <div className="p-4 sm:p-5 space-y-2.5 flex-1">
                <div className="flex items-center gap-2">
                  <span className="inline-flex items-center px-2.5 py-0.5 rounded-md bg-[#EAEFE6] dark:bg-[#263026] text-[#364F38] dark:text-[#B8D6AF] text-xs font-semibold">
                    {item.step}
                  </span>
                  <h3 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                    {item.title}
                  </h3>
                </div>
                <ul className="space-y-1.5 text-xs text-[#4F493F] dark:text-[#C6BEB0] leading-relaxed list-disc pl-4">
                  {item.bullets.map((line, idx) => (
                    <li key={idx}>{line}</li>
                  ))}
                </ul>
              </div>
            </article>
          ))}
        </div>

        <div className="rounded-xl border border-[#D4DEC9] dark:border-[#354635] bg-[#EFF4EC] dark:bg-[#1E271E] p-4 flex items-start gap-3 text-xs text-[#344B36] dark:text-[#BFD9B8] leading-relaxed">
          <ShieldCheck className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
          <div>
            <p className="font-semibold">Quick Troubleshooting Tip</p>
            <p className="mt-0.5">
              Install the latest <strong>v1.5.1</strong> APK (uninstall any older version first so there is no duplicate <code>.debug</code> Accessibility entry). v1.5.1 hardens Accessibility against crashes and background disconnects, fixes Chrome/YouTube typing &amp; overlay focus, adds one-tap <strong>Unrestricted Battery</strong> and <strong>Live Accessibility Diagnostics</strong> in the Device tab, and deep-links straight to NOCA Pocket Controller in Android Settings.
            </p>
          </div>
        </div>
      </section>

      {/* Native Android Studio Project (Kotlin + Jetpack Compose) */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 space-y-5">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <FolderArchive className="w-5 h-5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
              <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Native Android App Project (Kotlin + Jetpack Compose)
              </h2>
            </div>
            <p className="text-xs font-mono text-[#726A5D] dark:text-[#9C9385]">
              com.nocapocket.android · Min SDK 26 · Target SDK 35 · {androidFiles.length || 28} source files
            </p>
            <p className="text-sm text-[#5B5449] dark:text-[#B6AEA0] leading-relaxed max-w-2xl">
              Full native Kotlin + Jetpack Compose Android app with live AccessibilityService screen reading, app launching, tapping, typing, scrolling, voice input/TTS, Google Gemini app bridge, hardware-backed Android Keystore AES-256-GCM API Key Vault, jailed OpenShell sandbox, and a GitHub Actions APK auto-builder.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5 shrink-0">
            <a
              href="/api/android/download-zip"
              download="noca-pocket-android.zip"
              className="inline-flex items-center justify-center gap-2 min-h-[44px] px-4 py-2 rounded-xl bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] text-[#FCF9F2] text-sm font-medium transition-colors whitespace-nowrap shrink-0"
            >
              <Download className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>Download Android Project (.zip)</span>
            </a>
          </div>
        </div>

        {/* 3-Step APK Build Summary */}
        <ol className="grid grid-cols-1 md:grid-cols-3 gap-3 text-xs text-[#5B5449] dark:text-[#C6BEB0]">
          <li className="rounded-xl border border-[#E7E0CE] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] p-3.5">
            <p className="font-semibold text-[#2B2721] dark:text-[#F3EDE2]">01. Build APK (GitHub or Studio)</p>
            <p className="mt-1">Push to GitHub to auto-build app-debug.apk via Actions, or open in Android Studio (JDK 17, SDK 35).</p>
          </li>
          <li className="rounded-xl border border-[#E7E0CE] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] p-3.5">
            <p className="font-semibold text-[#2B2721] dark:text-[#F3EDE2]">02. Install APK on Phone</p>
            <p className="mt-1 font-mono text-[11px]">Tap app-debug.apk or run adb install app-debug.apk</p>
          </li>
          <li className="rounded-xl border border-[#E7E0CE] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] p-3.5">
            <p className="font-semibold text-[#2B2721] dark:text-[#F3EDE2]">03. Enable Accessibility Bridge</p>
            <p className="mt-1">In the native app Device tab, enable NOCA Pocket Controller for live UI taps.</p>
          </li>
        </ol>

        {/* Interactive Native Android Source Inspector */}
        {androidLoadError ? (
          <p className="text-xs text-[#726A5D] dark:text-[#9C9385]">{androidLoadError}</p>
        ) : androidFiles.length > 0 ? (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 pt-1">
            <div className="lg:col-span-5 rounded-xl border border-[#E7E0CE] dark:border-[#332E28] divide-y divide-[#EDE7D7] dark:divide-[#2C2722] max-h-80 overflow-y-auto">
              {androidFiles.map((file) => {
                const isSelected = selectedAndroidFile?.relativePath === file.relativePath;
                return (
                  <button
                    key={file.relativePath}
                    type="button"
                    onClick={() => setSelectedAndroidPath(file.relativePath)}
                    className={`w-full text-left px-3 py-2.5 min-h-[44px] flex items-center justify-between gap-2 transition-colors cursor-pointer ${
                      isSelected
                        ? 'bg-[#EAEFE6] dark:bg-[#263026] text-[#364F38] dark:text-[#B8D6AF]'
                        : 'hover:bg-[#F7F3EA] dark:hover:bg-[#292520] text-[#2B2721] dark:text-[#F3EDE2]'
                    }`}
                  >
                    <span className="text-xs font-mono truncate">{file.relativePath}</span>
                    <span className="text-[11px] font-mono tabular-nums text-[#857C6E] shrink-0">
                      {(file.sizeBytes / 1024).toFixed(1)} KB
                    </span>
                  </button>
                );
              })}
            </div>

            <div className="lg:col-span-7 space-y-2 min-w-0">
              {selectedAndroidFile && (
                <>
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 text-xs font-mono text-[#5B5449] dark:text-[#C6BEB0] truncate">
                      <Code2 className="w-4 h-4 shrink-0" aria-hidden="true" />
                      android/{selectedAndroidFile.relativePath}
                    </span>
                    <button
                      type="button"
                      onClick={() => handleCopy('kotlin', selectedAndroidFile.content)}
                      className="inline-flex items-center gap-1.5 min-h-[36px] px-3 rounded-lg border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] cursor-pointer shrink-0"
                    >
                      {copiedKey === 'kotlin' ? (
                        <Check className="w-3.5 h-3.5 text-[#486349]" aria-hidden="true" />
                      ) : (
                        <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                      )}
                      <span>{copiedKey === 'kotlin' ? 'Copied' : 'Copy File'}</span>
                    </button>
                  </div>
                  <pre className="rounded-xl bg-[#27241F] text-[#ECE6DA] font-mono text-[11px] p-4 max-h-72 overflow-auto leading-relaxed">
                    {selectedAndroidFile.content}
                  </pre>
                </>
              )}
            </div>
          </div>
        ) : null}
      </section>

      {/* Install PWA & Offline Controls */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 flex flex-col justify-between gap-4">
          <div className="space-y-2">
            <div className="flex items-center gap-2">
              <Smartphone className="w-5 h-5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
              <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Instant Web Install (PWA)
              </h2>
            </div>
            <p className="text-sm text-[#5B5449] dark:text-[#B6AEA0] leading-relaxed">
              Test right now on Android Chrome without compiling an APK by installing this offline-cached Progressive Web App to your home screen.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3 pt-2">
            <PWAInstallButton variant="subtle" showFallbackGuide />
          </div>
        </section>

        <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 flex flex-col justify-between gap-4">
          <div className="space-y-2">
            <div className="flex items-center gap-2">
              {effectiveOnline ? (
                <Wifi className="w-5 h-5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
              ) : (
                <WifiOff className="w-5 h-5 text-[#8B6220] dark:text-[#E5C98E]" aria-hidden="true" />
              )}
              <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Offline Connectivity & Reset
              </h2>
            </div>
            <p className="text-sm text-[#5B5449] dark:text-[#B6AEA0] leading-relaxed">
              Network status: <strong>{effectiveOnline ? 'Online' : 'Offline'}</strong>
              {forceOffline ? ' (Simulated Airplane Mode enabled)' : ''}. Toggle Forced Offline to verify air-gapped local model routing at any time.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3 pt-2">
            <button
              type="button"
              role="switch"
              aria-checked={forceOffline}
              onClick={onToggleForceOffline}
              className={`inline-flex items-center gap-2 min-h-[44px] px-4 rounded-xl text-xs font-medium transition-colors cursor-pointer whitespace-nowrap ${
                forceOffline
                  ? 'bg-[#A67834] hover:bg-[#8E652A] text-[#FCF9F2]'
                  : 'border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26]'
              }`}
            >
              <WifiOff className="w-4 h-4" aria-hidden="true" />
              <span>{forceOffline ? 'Disable Forced Offline' : 'Simulate Offline Mode'}</span>
            </button>

            {!confirmReset ? (
              <button
                type="button"
                onClick={() => setConfirmReset(true)}
                className="inline-flex items-center gap-2 min-h-[44px] px-4 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] text-xs font-medium text-[#726A5D] dark:text-[#9C9385] hover:text-[#9E3F37] dark:hover:text-[#E8948C] cursor-pointer whitespace-nowrap"
              >
                <RotateCcw className="w-4 h-4" aria-hidden="true" />
                <span>Reset Local State</span>
              </button>
            ) : (
              <div className="inline-flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => {
                    onResetAllData();
                    setConfirmReset(false);
                  }}
                  className="min-h-[44px] px-3.5 rounded-xl bg-[#9E3F37] hover:bg-[#84332C] text-[#FCF9F2] text-xs font-medium cursor-pointer"
                >
                  Confirm Reset
                </button>
                <button
                  type="button"
                  onClick={() => setConfirmReset(false)}
                  className="min-h-[44px] px-3.5 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] text-xs font-medium cursor-pointer"
                >
                  Cancel
                </button>
              </div>
            )}
          </div>
        </section>
      </div>

      {/* Exportable NOCA YAML Config */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              Generated noca.config.yaml
            </h2>
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
              Reflects your live noca router aliases, cached GGUF models, and OpenShell sandbox policies.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => handleCopy('yaml', yamlText)}
              className="inline-flex items-center gap-1.5 min-h-[40px] px-3.5 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] cursor-pointer"
            >
              {copiedKey === 'yaml' ? (
                <Check className="w-3.5 h-3.5 text-[#486349]" aria-hidden="true" />
              ) : (
                <Copy className="w-3.5 h-3.5" aria-hidden="true" />
              )}
              <span>{copiedKey === 'yaml' ? 'Copied' : 'Copy YAML'}</span>
            </button>
            <button
              type="button"
              onClick={() => handleDownload('noca.config.yaml', yamlText)}
              className="inline-flex items-center gap-1.5 min-h-[40px] px-3.5 rounded-xl bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] text-[#FCF9F2] text-xs font-medium cursor-pointer"
            >
              <Download className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Download</span>
            </button>
          </div>
        </div>

        <pre className="rounded-xl bg-[#27241F] text-[#ECE6DA] font-mono text-xs p-4 overflow-x-auto leading-relaxed">
          {yamlText}
        </pre>
      </section>

      {/* Exportable Android Termux Bootstrap Script */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              Android Termux Local Model Script (install-noca-android.sh)
            </h2>
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
              Compiles llama.cpp with Android Vulkan acceleration in Termux and binds a local 127.0.0.1 OpenAI-compatible router.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => handleCopy('termux', termuxScript)}
              className="inline-flex items-center gap-1.5 min-h-[40px] px-3.5 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] cursor-pointer"
            >
              {copiedKey === 'termux' ? (
                <Check className="w-3.5 h-3.5 text-[#486349]" aria-hidden="true" />
              ) : (
                <Copy className="w-3.5 h-3.5" aria-hidden="true" />
              )}
              <span>{copiedKey === 'termux' ? 'Copied' : 'Copy Script'}</span>
            </button>
            <button
              type="button"
              onClick={() => handleDownload('install-noca-android.sh', termuxScript)}
              className="inline-flex items-center gap-1.5 min-h-[40px] px-3.5 rounded-xl bg-[#2B2721] dark:bg-[#F3EDE2] text-[#FCF9F2] dark:text-[#2B2721] text-xs font-medium cursor-pointer"
            >
              <Download className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Download .sh</span>
            </button>
          </div>
        </div>

        <pre className="rounded-xl bg-[#27241F] text-[#ECE6DA] font-mono text-xs p-4 overflow-x-auto leading-relaxed">
          {termuxScript}
        </pre>
      </section>
    </div>
  );
};
