import React, { useState } from 'react';
import {
  AlarmClock,
  BatteryCharging,
  ExternalLink,
  FileText,
  Flashlight,
  FolderOpen,
  Globe,
  Home,
  Plane,
  Send,
  Settings,
  Sparkles,
  Sun,
  Terminal,
  Timer,
  Volume2,
  Wifi,
  WifiOff,
} from 'lucide-react';
import type { AndroidAppId, AndroidDeviceState, SandboxFile } from '../lib/types';

interface AndroidPhonePreviewProps {
  device: AndroidDeviceState;
  files: SandboxFile[];
  onSwitchApp: (app: AndroidAppId) => void;
  onToggleSetting: (setting: 'batterySaver' | 'wifiEnabled' | 'airplaneMode' | 'flashlight') => void;
  onChangeBrightness: (value: number) => void;
  onGeminiHandoff?: (prompt: string) => void;
  isExecuting?: boolean;
  isLiveCallActive?: boolean;
  callDurationLabel?: string;
}

const APP_TILES: { id: AndroidAppId; label: string; icon: React.ComponentType<{ className?: string }> }[] = [
  { id: 'gemini', label: 'Gemini', icon: Sparkles },
  { id: 'settings', label: 'Settings', icon: Settings },
  { id: 'files', label: 'Files', icon: FolderOpen },
  { id: 'terminal', label: 'Termux', icon: Terminal },
  { id: 'notes', label: 'Notes', icon: FileText },
  { id: 'browser', label: 'Browser', icon: Globe },
];

export const AndroidPhonePreview: React.FC<AndroidPhonePreviewProps> = ({
  device,
  files,
  onSwitchApp,
  onToggleSetting,
  onChangeBrightness,
  onGeminiHandoff,
  isExecuting = false,
  isLiveCallActive = false,
  callDurationLabel = '00:00',
}) => {
  const [geminiPromptDraft, setGeminiPromptDraft] = useState('');
  const handoffs = device.geminiHandoffs ?? [];

  const handleDirectGeminiSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const text = geminiPromptDraft.trim();
    if (!text || !onGeminiHandoff) return;
    onGeminiHandoff(text);
    setGeminiPromptDraft('');
  };

  return (
    <section
      aria-label="Android Target Controller"
      className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 flex flex-col"
    >
      <div className="flex items-center justify-between gap-3 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
        <div>
          <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
            Android Target Controller
          </h2>
          <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
            {isExecuting ? 'Dispatching Accessibility actions' : 'Accessibility + Gemini bridge ready'} · API 35
          </p>
        </div>
        <button
          type="button"
          onClick={() => onSwitchApp('home')}
          aria-label="Return Android screen to home"
          className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-lg border border-[#E5DEC9] dark:border-[#3A342D] text-[#5B5449] dark:text-[#C6BEB0] hover:bg-[#F2ECE0] dark:hover:bg-[#292520] transition-colors cursor-pointer"
        >
          <Home className="w-4 h-4" aria-hidden="true" />
        </button>
      </div>

      {/* Tactile Android handset frame */}
      <div className="mt-4 mx-auto w-full max-w-[310px] rounded-[28px] border-[6px] border-[#342F28] dark:border-[#3C362E] bg-[#27241F] text-[#F3EDE2] overflow-hidden shadow-md">
        {/* Android Status Bar */}
        <div className="flex items-center justify-between px-4 py-2 text-[11px] font-mono tabular-nums text-[#D4CCB9] bg-[#2C2822]">
          <span>12:46</span>
          <div className="flex items-center gap-2">
            {device.flashlight && (
              <Flashlight className="w-3.5 h-3.5 text-[#E5C98E]" aria-label="Flashlight On" />
            )}
            {device.airplaneMode ? (
              <Plane className="w-3.5 h-3.5 text-[#E5C98E]" aria-label="Airplane Mode On" />
            ) : device.wifiEnabled ? (
              <Wifi className="w-3.5 h-3.5 text-[#A9C69F]" aria-label="Wi-Fi On" />
            ) : (
              <WifiOff className="w-3.5 h-3.5 text-[#9C9385]" aria-label="Wi-Fi Off" />
            )}
            <span className="inline-flex items-center gap-1">
              <BatteryCharging
                className={`w-3.5 h-3.5 ${device.batterySaver ? 'text-[#E5C98E]' : 'text-[#A9C69F]'}`}
                aria-hidden="true"
              />
              {device.batteryLevel}%
            </span>
          </div>
        </div>

        {/* Android Viewport Screen */}
        <div className="min-h-[340px] max-h-[390px] overflow-y-auto bg-[#F7F3EA] dark:bg-[#1A1815] text-[#2B2721] dark:text-[#F3EDE2] p-3.5 flex flex-col justify-between">
          {isLiveCallActive && (
            <div className="mb-2.5 rounded-full border border-[#C7BFA9] dark:border-[#453E35] bg-[#FCF9F2] dark:bg-[#26221D] px-3 py-1.5 flex items-center justify-between gap-2 shadow-xs">
              <span className="inline-flex items-center gap-1.5 text-[11px] font-semibold text-[#2B2721] dark:text-[#F3EDE2] truncate">
                <span className="w-2 h-2 rounded-full bg-[#526B53] animate-pulse shrink-0" />
                Live Call · {callDurationLabel}
              </span>
              <span className="text-[10px] font-medium text-[#526B53] dark:text-[#A7C79E] shrink-0">
                Active over apps
              </span>
            </div>
          )}

          {device.activeApp === 'home' && (
            <div className="space-y-3.5">
              <div className="rounded-xl bg-[#FCF9F2] dark:bg-[#221F1B] border border-[#E5DEC9] dark:border-[#332E28] p-3">
                <p className="text-[11px] font-medium text-[#726A5D] dark:text-[#9C9385]">
                  Last controller event
                </p>
                <p className="text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] mt-1 leading-relaxed">
                  {device.lastNotification}
                </p>
                {(device.activeTimerLabel || device.activeAlarmLabel) && (
                  <div className="mt-2 pt-2 border-t border-[#EDE7D7] dark:border-[#2C2722] flex flex-wrap gap-2 text-[10px] font-mono text-[#486349] dark:text-[#A7C79E]">
                    {device.activeTimerLabel && (
                      <span className="inline-flex items-center gap-1">
                        <Timer className="w-3 h-3" aria-hidden="true" />
                        Timer: {device.activeTimerLabel}
                      </span>
                    )}
                    {device.activeAlarmLabel && (
                      <span className="inline-flex items-center gap-1">
                        <AlarmClock className="w-3 h-3" aria-hidden="true" />
                        Alarm: {device.activeAlarmLabel}
                      </span>
                    )}
                  </div>
                )}
              </div>

              <div className="grid grid-cols-3 gap-2.5">
                {APP_TILES.map((app) => {
                  const Icon = app.icon;
                  return (
                    <button
                      key={app.id}
                      type="button"
                      onClick={() => onSwitchApp(app.id)}
                      className="flex flex-col items-center justify-center gap-1.5 min-h-[68px] rounded-xl bg-[#FCF9F2] dark:bg-[#221F1B] border border-[#E5DEC9] dark:border-[#332E28] hover:border-[#8AA187] dark:hover:border-[#6A8469] transition-colors p-2 cursor-pointer"
                    >
                      <Icon className="w-5 h-5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
                      <span className="text-[11px] font-medium text-[#2B2721] dark:text-[#F3EDE2]">
                        {app.label}
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {device.activeApp === 'gemini' && (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <h3 className="text-xs font-semibold flex items-center gap-1.5 text-[#2B2721] dark:text-[#F3EDE2]">
                  <Sparkles className="w-3.5 h-3.5 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
                  Google Gemini App
                </h3>
                <span className="text-[10px] font-mono text-[#726A5D] dark:text-[#9C9385] truncate">
                  apps.bard
                </span>
              </div>

              <div className="rounded-xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-2.5 space-y-2">
                <p className="text-[11px] text-[#5B5449] dark:text-[#C6BEB0] leading-relaxed">
                  Hands off prompts directly to <span className="font-mono">com.google.android.apps.bard</span> via Android Intent / Share Sheet.
                </p>

                <form onSubmit={handleDirectGeminiSubmit} className="flex gap-1.5">
                  <input
                    type="text"
                    value={geminiPromptDraft}
                    onChange={(e) => setGeminiPromptDraft(e.target.value)}
                    placeholder="Send prompt to Gemini app..."
                    aria-label="Prompt to send to Google Gemini app"
                    className="flex-1 min-w-0 min-h-[34px] rounded-lg border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-2.5 text-[11px] text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-1 focus:ring-[#526B53]"
                  />
                  <button
                    type="submit"
                    aria-label="Hand off prompt to Gemini phone app"
                    className="min-h-[34px] min-w-[34px] flex items-center justify-center rounded-lg bg-[#526B53] hover:bg-[#435944] text-[#FCF9F2] cursor-pointer shrink-0"
                  >
                    <Send className="w-3.5 h-3.5" aria-hidden="true" />
                  </button>
                </form>

                <a
                  href="intent://#Intent;package=com.google.android.apps.bard;end"
                  className="inline-flex items-center gap-1 text-[11px] font-medium text-[#486349] dark:text-[#A7C79E] hover:underline"
                >
                  <ExternalLink className="w-3 h-3" aria-hidden="true" />
                  <span>Open Gemini app on this Android phone</span>
                </a>
              </div>

              <div className="space-y-1.5">
                <p className="text-[10px] font-medium uppercase tracking-wide text-[#726A5D] dark:text-[#9C9385]">
                  Recent Handoffs ({handoffs.length})
                </p>
                {handoffs.length === 0 ? (
                  <p className="text-[11px] text-[#857C6E] dark:text-[#9C9385]">
                    No prompts handed off yet. Type above or run the Gemini handoff workflow.
                  </p>
                ) : (
                  handoffs.slice(0, 3).map((item) => (
                    <div
                      key={item.id}
                      className="rounded-lg border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] px-2.5 py-2"
                    >
                      <p className="text-[11px] text-[#2B2721] dark:text-[#F3EDE2] line-clamp-2">
                        {item.prompt}
                      </p>
                      <p className="text-[10px] font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385] mt-0.5">
                        ACTION_SEND · {new Date(item.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                      </p>
                    </div>
                  ))
                )}
              </div>
            </div>
          )}

          {device.activeApp === 'settings' && (
            <div className="space-y-3">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                  Android Settings
                </h3>
                <span className="text-[11px] font-mono text-[#726A5D] dark:text-[#9C9385]">
                  com.android.settings
                </span>
              </div>

              <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] rounded-xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B]">
                {[
                  { key: 'batterySaver' as const, label: 'Battery Saver', value: device.batterySaver },
                  { key: 'wifiEnabled' as const, label: 'Wi-Fi', value: device.wifiEnabled },
                  { key: 'airplaneMode' as const, label: 'Airplane Mode', value: device.airplaneMode },
                  { key: 'flashlight' as const, label: 'Flashlight', value: Boolean(device.flashlight) },
                ].map((item) => (
                  <div key={item.key} className="flex items-center justify-between px-3 py-2.5">
                    <span className="text-xs font-medium">{item.label}</span>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={item.value}
                      aria-label={`Toggle ${item.label}`}
                      onClick={() => onToggleSetting(item.key)}
                      className={`min-h-[32px] px-3 rounded-lg text-[11px] font-mono font-medium transition-colors cursor-pointer ${
                        item.value
                          ? 'bg-[#526B53] text-[#FCF9F2]'
                          : 'bg-[#EDE7D7] dark:bg-[#2E2A24] text-[#5B5449] dark:text-[#B6AEA0]'
                      }`}
                    >
                      {item.value ? 'ON' : 'OFF'}
                    </button>
                  </div>
                ))}

                <div className="px-3 py-2.5">
                  <div className="flex items-center justify-between text-xs mb-1.5">
                    <span className="inline-flex items-center gap-1.5 font-medium">
                      <Sun className="w-3.5 h-3.5 text-[#726A5D]" aria-hidden="true" />
                      Brightness
                    </span>
                    <span className="font-mono tabular-nums text-[11px]">{device.brightness}%</span>
                  </div>
                  <input
                    type="range"
                    min={10}
                    max={100}
                    value={device.brightness}
                    aria-label="Android screen brightness"
                    onChange={(e) => onChangeBrightness(Number(e.target.value))}
                    className="w-full accent-[#526B53] cursor-pointer"
                  />
                </div>

                <div className="px-3 py-2 flex items-center justify-between text-xs text-[#5B5449] dark:text-[#B6AEA0]">
                  <span className="inline-flex items-center gap-1.5 font-medium text-[#2B2721] dark:text-[#F3EDE2]">
                    <Volume2 className="w-3.5 h-3.5 text-[#726A5D]" aria-hidden="true" />
                    Media Volume
                  </span>
                  <span className="font-mono tabular-nums text-[11px]">{device.volumeLevel ?? 65}%</span>
                </div>
              </div>
            </div>
          )}

          {device.activeApp === 'files' && (
            <div className="space-y-2.5">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-semibold">Sandbox Files</h3>
                <span className="text-[11px] font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385]">
                  {files.length} items
                </span>
              </div>
              <div className="space-y-1.5">
                {files.slice(0, 6).map((file) => (
                  <div
                    key={file.path}
                    className="rounded-lg border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] px-2.5 py-2"
                  >
                    <p className="text-[11px] font-mono text-[#2B2721] dark:text-[#F3EDE2] truncate">
                      {file.path}
                    </p>
                    <p className="text-[10px] font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385] mt-0.5">
                      {file.sizeBytes} B
                    </p>
                  </div>
                ))}
              </div>
            </div>
          )}

          {device.activeApp === 'notes' && (
            <div className="space-y-2.5">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-semibold">Android Notes</h3>
                <span className="text-[11px] font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385]">
                  {device.notes.length} notes
                </span>
              </div>
              <div className="space-y-2">
                {device.notes.slice(0, 4).map((note) => (
                  <div
                    key={note.id}
                    className="rounded-lg border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-2.5"
                  >
                    <p className="text-xs font-semibold truncate">{note.title}</p>
                    <p className="text-[11px] text-[#5B5449] dark:text-[#B6AEA0] mt-1 line-clamp-3 whitespace-pre-line">
                      {note.body}
                    </p>
                  </div>
                ))}
              </div>
            </div>
          )}

          {device.activeApp === 'terminal' && (
            <div className="rounded-xl bg-[#27241F] text-[#ECE6DA] font-mono text-[11px] p-3 space-y-1.5 min-h-[260px]">
              <p className="text-[#A9C69F]">u0_a241@android:~/openshell$</p>
              <p className="text-[#ECE6DA] whitespace-pre-line leading-relaxed">{device.lastNotification}</p>
              <p className="text-[#9C9385] pt-2">
                Open the Sandbox tab for full interactive OpenShell CLI input.
              </p>
            </div>
          )}

          {device.activeApp === 'browser' && (
            <div className="space-y-2.5">
              <div className="rounded-lg border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] px-2.5 py-1.5 text-[11px] font-mono truncate text-[#5B5449] dark:text-[#C6BEB0]">
                {device.browserUrl}
              </div>
              <div className="rounded-xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-3">
                <p className="text-xs font-semibold">{device.browserTitle}</p>
                <p className="text-[11px] text-[#726A5D] dark:text-[#9C9385] mt-1.5 leading-relaxed">
                  Controlled via Android CDP / WebView bridge. Governed by OpenShell network policy.
                </p>
              </div>
            </div>
          )}

          {/* Bottom Android Gesture Nav */}
          <div className="pt-4 mt-2 flex items-center justify-center gap-1.5">
            {(['home', 'gemini', 'settings', 'files', 'notes'] as AndroidAppId[]).map((app) => (
              <button
                key={app}
                type="button"
                onClick={() => onSwitchApp(app)}
                className={`px-2 py-1 text-[10px] font-medium rounded-md transition-colors cursor-pointer ${
                  device.activeApp === app
                    ? 'bg-[#526B53] text-[#FCF9F2] dark:bg-[#A7C79E] dark:text-[#1A1815]'
                    : 'text-[#726A5D] dark:text-[#9C9385] hover:bg-[#EAE2D2] dark:hover:bg-[#292520]'
                }`}
              >
                {app.charAt(0).toUpperCase() + app.slice(1)}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* Compact unboxed device summary below handset */}
      <div className="mt-4 pt-3 border-t border-[#EDE7D7] dark:border-[#2C2722] flex flex-wrap items-center justify-between gap-2 text-xs text-[#726A5D] dark:text-[#9C9385]">
        <span className="font-mono tabular-nums">
          Battery {device.batteryLevel}% · {device.batterySaver ? 'Saver On' : 'Standard'}
        </span>
        <span className="font-mono tabular-nums">
          {device.brightness}% lux · {files.length} files
        </span>
      </div>
    </section>
  );
};
