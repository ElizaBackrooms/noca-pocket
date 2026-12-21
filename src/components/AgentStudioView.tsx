import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  AudioLines,
  CheckCircle2,
  Cloud,
  Cpu,
  ImagePlus,
  Loader2,
  Phone,
  PhoneOff,
  Play,
  ShieldAlert,
  ShieldCheck,
  Smartphone,
  Sparkles,
  Square,
  Trash2,
  Volume2,
  VolumeX,
  WifiOff,
  X,
} from 'lucide-react';
import { QUICK_AGENT_TASKS, resolveRoute } from '../lib/nocaEngine';
import { formatCallDuration, isHangUpPhrase } from '../lib/voiceUtils';
import type { UseVoiceAgentResult } from '../hooks/useVoiceAgent';
import type {
  AgentRun,
  AndroidAppId,
  AndroidDeviceState,
  ExecutionMode,
  ModelEntry,
  OpenShellPolicy,
  RouterAliases,
  SandboxFile,
} from '../lib/types';
import { AndroidPhonePreview } from './AndroidPhonePreview';

interface AgentStudioViewProps {
  mode: ExecutionMode;
  onChangeMode: (mode: ExecutionMode) => void;
  effectiveOnline: boolean;
  aliases: RouterAliases;
  models: ModelEntry[];
  policy: OpenShellPolicy;
  device: AndroidDeviceState;
  files: SandboxFile[];
  runs: AgentRun[];
  isRunning: boolean;
  onRunPrompt: (
    prompt: string,
    options?: {
      forceOfflineRun?: boolean;
      attachmentName?: string;
      imageBase64?: string;
      imageMimeType?: string;
      fromVoice?: boolean;
      onSpeechComplete?: () => void;
    }
  ) => Promise<void>;
  onGeminiHandoff: (prompt: string) => void;
  onApproveStep: (runId: string, stepId: string) => void;
  onRejectStep: (runId: string, stepId: string) => void;
  onClearRuns: () => void;
  onSwitchApp: (app: AndroidAppId) => void;
  onToggleSetting: (setting: 'batterySaver' | 'wifiEnabled' | 'airplaneMode' | 'flashlight') => void;
  onChangeBrightness: (value: number) => void;
  showMobileDeviceSheet: boolean;
  onCloseMobileDeviceSheet: () => void;
  onOpenMobileDeviceSheet: () => void;
  voiceRepliesEnabled: boolean;
  onToggleVoiceReplies: () => void;
  isLiveCallActive: boolean;
  callDurationSeconds: number;
  onStartLiveCall: () => void;
  onEndLiveCall: (announce?: boolean) => void;
  voice: UseVoiceAgentResult;
}

export const AgentStudioView: React.FC<AgentStudioViewProps> = ({
  mode,
  onChangeMode,
  effectiveOnline,
  aliases,
  models,
  policy,
  device,
  files,
  runs,
  isRunning,
  onRunPrompt,
  onGeminiHandoff,
  onApproveStep,
  onRejectStep,
  onClearRuns,
  onSwitchApp,
  onToggleSetting,
  onChangeBrightness,
  showMobileDeviceSheet,
  onCloseMobileDeviceSheet,
  onOpenMobileDeviceSheet,
  voiceRepliesEnabled,
  onToggleVoiceReplies,
  isLiveCallActive,
  callDurationSeconds,
  onStartLiveCall,
  onEndLiveCall,
  voice,
}) => {
  const [prompt, setPrompt] = useState('');
  const [validationError, setValidationError] = useState('');
  const [attachment, setAttachment] = useState<{
    name: string;
    base64: string;
    mimeType: string;
  } | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const liveCallRef = useRef(isLiveCallActive);
  const resumeTimerRef = useRef<number | null>(null);

  useEffect(() => {
    liveCallRef.current = isLiveCallActive;
    if (!isLiveCallActive && resumeTimerRef.current !== null) {
      window.clearTimeout(resumeTimerRef.current);
      resumeTimerRef.current = null;
    }
  }, [isLiveCallActive]);

  useEffect(() => {
    return () => {
      if (resumeTimerRef.current !== null) {
        window.clearTimeout(resumeTimerRef.current);
      }
    };
  }, []);

  const previewRoute = resolveRoute(
    attachment ? 'vision' : 'planning',
    mode,
    effectiveOnline,
    aliases,
    models,
    policy
  );

  const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const allowedMimes = new Set(['image/png', 'image/jpeg', 'image/webp', 'image/gif']);
    if (!allowedMimes.has(file.type)) {
      setValidationError('Attach a PNG, JPEG, WebP, or GIF screenshot.');
      if (fileInputRef.current) fileInputRef.current.value = '';
      return;
    }
    if (file.size > 6 * 1024 * 1024) {
      setValidationError('Screenshot must be 6 MB or smaller.');
      if (fileInputRef.current) fileInputRef.current.value = '';
      return;
    }
    setValidationError('');
    const reader = new FileReader();
    reader.onload = () => {
      const result = typeof reader.result === 'string' ? reader.result : '';
      const base64 = result.includes(',') ? result.split(',')[1] : '';
      setAttachment({
        name: file.name,
        base64,
        mimeType: file.type,
      });
    };
    reader.readAsDataURL(file);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (voice.isListening) {
      voice.stopListening(false);
    }
    const cleaned = prompt.trim();
    if (!cleaned) {
      setValidationError('Enter a task for the Android agent before running.');
      return;
    }
    setValidationError('');
    voice.clearVoiceError();
    const currentAttachment = attachment;
    setPrompt('');
    setAttachment(null);
    if (fileInputRef.current) fileInputRef.current.value = '';

    await onRunPrompt(cleaned, {
      attachmentName: currentAttachment?.name,
      imageBase64: currentAttachment?.base64,
      imageMimeType: currentAttachment?.mimeType,
    });
  };

  const scheduleNextCallListen = (delayMs = 350) => {
    if (resumeTimerRef.current !== null) {
      window.clearTimeout(resumeTimerRef.current);
    }
    resumeTimerRef.current = window.setTimeout(() => {
      resumeTimerRef.current = null;
      if (liveCallRef.current) {
        beginCallListenTurn();
      }
    }, delayMs);
  };

  const beginCallListenTurn = () => {
    setValidationError('');
    voice.clearVoiceError();
    voice.startListening(
      (spoken) => {
        const cleaned = spoken.trim();
        if (!cleaned) {
          if (liveCallRef.current) scheduleNextCallListen(350);
          return;
        }
        if (isHangUpPhrase(cleaned)) {
          liveCallRef.current = false;
          onEndLiveCall(true);
          return;
        }
        const currentAttachment = attachment;
        setPrompt('');
        setAttachment(null);
        if (fileInputRef.current) fileInputRef.current.value = '';
        void onRunPrompt(cleaned, {
          attachmentName: currentAttachment?.name,
          imageBase64: currentAttachment?.base64,
          imageMimeType: currentAttachment?.mimeType,
          fromVoice: true,
          onSpeechComplete: () => {
            if (liveCallRef.current) {
              scheduleNextCallListen(320);
            }
          },
        });
      },
      {
        silenceCommitMs: 1350,
        onNoSpeech: () => {
          if (liveCallRef.current) {
            scheduleNextCallListen(400);
          }
        },
      }
    );
  };

  const handleToggleLiveCall = () => {
    setValidationError('');
    if (isLiveCallActive) {
      liveCallRef.current = false;
      onEndLiveCall(false);
      return;
    }
    liveCallRef.current = true;
    onStartLiveCall();
    beginCallListenTurn();
  };

  const handleInterruptCall = () => {
    setValidationError('');
    if (voice.isSpeaking) {
      voice.stopSpeaking();
    }
    if (liveCallRef.current) {
      beginCallListenTurn();
    }
  };

  const handleQuickTask = async (taskPrompt: string) => {
    setValidationError('');
    await onRunPrompt(taskPrompt);
  };

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      {/* Left/Main Agent Execution Column */}
      <div className="lg:col-span-7 xl:col-span-8 space-y-6">
        {/* Mode Switcher & Composer Card */}
        <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-5 border-b border-[#EDE7D7] dark:border-[#2C2722]">
            <div>
              <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Execution Routing
              </h2>
              <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5 font-mono">
                {previewRoute.alias} → {previewRoute.model.name}
                {previewRoute.model.contextWindow ? (
                  <>
                    {' '}
                    ·{' '}
                    <span className="whitespace-nowrap">
                      {previewRoute.model.contextWindow.replace(/\s*ctx$/i, '')} ctx
                    </span>
                  </>
                ) : null}{' '}
                ·{' '}
                <span className="whitespace-nowrap">
                  {previewRoute.backend === 'online-cloud'
                    ? 'Online Cloud'
                    : previewRoute.backend === 'local-http'
                      ? 'Local HTTP'
                      : 'On-Device Offline'}
                </span>
              </p>
            </div>

            {/* Interactive Execution Mode Segmented Control */}
            <div
              role="group"
              aria-label="Execution mode"
              className="grid grid-cols-3 sm:inline-flex items-center p-1 rounded-xl bg-[#F2ECE0] dark:bg-[#292520] w-full sm:w-auto"
            >
              {(
                [
                  { id: 'offline', label: 'Offline Local', shortLabel: 'Offline', icon: WifiOff },
                  { id: 'hybrid', label: 'Hybrid Auto', shortLabel: 'Hybrid', icon: Cpu },
                  { id: 'online', label: 'Online Cloud', shortLabel: 'Online', icon: Cloud },
                ] as const
              ).map((item) => {
                const Icon = item.icon;
                const active = mode === item.id;
                return (
                  <button
                    key={item.id}
                    type="button"
                    aria-pressed={active}
                    onClick={() => onChangeMode(item.id)}
                    className={`inline-flex items-center justify-center gap-1.5 min-h-[40px] px-2.5 sm:px-3 py-1.5 rounded-lg text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                      active
                        ? 'bg-[#FCF9F2] dark:bg-[#1A1815] text-[#2B2721] dark:text-[#F3EDE2] shadow-xs'
                        : 'text-[#6B6356] dark:text-[#9C9385] hover:text-[#2B2721] dark:hover:text-[#F3EDE2]'
                    }`}
                  >
                    <Icon className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                    <span className="sm:hidden">{item.shortLabel}</span>
                    <span className="hidden sm:inline">{item.label}</span>
                  </button>
                );
              })}
            </div>
          </div>

          {previewRoute.fallbackReason && (
            <p className="mt-3 text-xs text-[#805C22] dark:text-[#E5C98E] flex items-center gap-2">
              <AlertTriangle className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
              <span>{previewRoute.fallbackReason}</span>
            </p>
          )}

          {/* Task Composer Form */}
          <form onSubmit={handleSubmit} className="mt-4 space-y-3" noValidate>
            <div>
              <div className="flex flex-wrap items-center justify-between gap-2 mb-1.5">
                <label
                  htmlFor="noca-agent-prompt"
                  className="block text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0]"
                >
                  Android Computer Agent Task
                </label>
                <div className="flex items-center gap-1.5">
                  {voice.synthesisSupported && (
                    <button
                      type="button"
                      aria-pressed={voiceRepliesEnabled}
                      onClick={onToggleVoiceReplies}
                      className={`inline-flex items-center gap-1.5 min-h-[30px] px-2.5 rounded-lg text-[11px] font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                        voiceRepliesEnabled
                          ? 'bg-[#EAEFE6] dark:bg-[#263026] text-[#364F38] dark:text-[#B8D6AF]'
                          : 'text-[#726A5D] dark:text-[#9C9385] hover:bg-[#EFE9DC] dark:hover:bg-[#292520]'
                      }`}
                    >
                      {voiceRepliesEnabled ? (
                        <Volume2 className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                      ) : (
                        <VolumeX className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                      )}
                      <span>Speak replies</span>
                    </button>
                  )}
                </div>
              </div>
              <textarea
                id="noca-agent-prompt"
                rows={3}
                value={prompt}
                onChange={(e) => {
                  setPrompt(e.target.value);
                  if (validationError) setValidationError('');
                }}
                placeholder="Type a task or tap Live Call to talk continuously — stays connected across tasks until you say hang up"
                className="w-full min-h-[104px] sm:min-h-[88px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3.5 py-2.5 text-sm text-[#2B2721] dark:text-[#F3EDE2] placeholder:text-[#8E8577] focus:outline-none focus:ring-2 focus:ring-[#526B53] resize-y"
              />
              {isLiveCallActive && (
                <div
                  role="status"
                  aria-live="polite"
                  className="mt-2.5 rounded-xl border border-[#B9CEB5] dark:border-[#3C503C] bg-[#EFF4EC] dark:bg-[#1F2920] px-3.5 py-3 space-y-2.5 text-xs text-[#2F4631] dark:text-[#C5DFBD]"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2 min-w-0">
                      <span className="inline-block w-2.5 h-2.5 rounded-full bg-[#4E6D50] dark:bg-[#8FB38E] animate-pulse shrink-0" />
                      <span className="font-semibold">Live Voice Call</span>
                      <span className="font-mono tabular-nums text-[11px] text-[#566C57] dark:text-[#9FC09B]">
                        {formatCallDuration(callDurationSeconds)}
                      </span>
                      <span className="text-[11px] text-[#566C57] dark:text-[#9FC09B]">
                        ·{' '}
                        {isRunning
                          ? 'Working on it…'
                          : voice.isSpeaking
                            ? 'Speaking…'
                            : voice.isListening
                              ? 'Listening'
                              : 'Ready'}
                      </span>
                    </div>

                    <div className="flex items-center gap-1.5 shrink-0">
                      {voice.isListening && voice.interimTranscript && (
                        <button
                          type="button"
                          onClick={() => voice.stopListening(true)}
                          className="min-h-[32px] px-2.5 rounded-lg bg-[#526B53] hover:bg-[#435944] text-[#FCF9F2] text-[11px] font-medium cursor-pointer"
                        >
                          Send now
                        </button>
                      )}
                      {voice.isSpeaking && (
                        <button
                          type="button"
                          onClick={handleInterruptCall}
                          className="min-h-[32px] px-2.5 rounded-lg bg-[#526B53] hover:bg-[#435944] text-[#FCF9F2] text-[11px] font-medium cursor-pointer"
                        >
                          Interrupt
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => {
                          liveCallRef.current = false;
                          onEndLiveCall(false);
                        }}
                        className="inline-flex items-center gap-1 min-h-[32px] px-2.5 rounded-lg bg-[#9E3F37] hover:bg-[#84332C] text-[#FCF9F2] text-[11px] font-medium cursor-pointer"
                      >
                        <PhoneOff className="w-3 h-3 shrink-0" aria-hidden="true" />
                        <span>End Call</span>
                      </button>
                    </div>
                  </div>
                  <p className="text-xs text-[#3F5641] dark:text-[#B8D6AF] leading-relaxed">
                    {voice.interimTranscript
                      ? `"${voice.interimTranscript}"`
                      : 'Keep speaking naturally — stays connected for multiple tasks. Say "hang up" or tap End Call anytime.'}
                  </p>
                </div>
              )}
              {voice.isSpeaking && !isLiveCallActive && (
                <div
                  role="status"
                  aria-live="polite"
                  className="mt-2 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F2ECE0] dark:bg-[#26221D] px-3 py-2 flex flex-wrap items-center justify-between gap-2 text-xs text-[#4A443B] dark:text-[#D4CCB9]"
                >
                  <span className="inline-flex items-center gap-2">
                    <AudioLines className="w-3.5 h-3.5 text-[#526B53] dark:text-[#A7C79E] animate-pulse shrink-0" aria-hidden="true" />
                    <span>Speaking reply…</span>
                  </span>
                  <button
                    type="button"
                    onClick={voice.stopSpeaking}
                    className="min-h-[28px] px-2 rounded-lg text-[11px] font-medium hover:bg-[#E7DFCE] dark:hover:bg-[#332E28] cursor-pointer"
                  >
                    Stop
                  </button>
                </div>
              )}
              {voice.voiceError && !voice.isListening && (
                <p role="alert" className="mt-1.5 text-xs text-[#805C22] dark:text-[#E5C98E]">
                  {voice.voiceError}
                </p>
              )}
              {validationError && (
                <p role="alert" className="mt-1.5 text-xs text-[#9E3F37] dark:text-[#E8948C]">
                  {validationError}
                </p>
              )}
            </div>

            {attachment && (
              <div className="flex items-center justify-between gap-2 rounded-xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#F2ECE0] dark:bg-[#292520] px-3 py-2 text-xs">
                <span className="font-mono truncate text-[#2B2721] dark:text-[#F3EDE2]">
                  Attached screenshot: {attachment.name}
                </span>
                <button
                  type="button"
                  onClick={() => {
                    setAttachment(null);
                    if (fileInputRef.current) fileInputRef.current.value = '';
                  }}
                  aria-label="Remove attached screenshot"
                  className="min-h-[32px] min-w-[32px] flex items-center justify-center rounded-lg text-[#726A5D] hover:bg-[#EAE2D2] dark:hover:bg-[#332E28] cursor-pointer"
                >
                  <X className="w-4 h-4" aria-hidden="true" />
                </button>
              </div>
            )}

            <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
              <div className="flex flex-wrap items-center gap-2">
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="image/png,image/jpeg,image/webp,image/gif"
                  id="noca-screenshot-input"
                  onChange={handleFileChange}
                  hidden
                  tabIndex={-1}
                  aria-hidden="true"
                />
                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  className="inline-flex items-center gap-2 min-h-[44px] px-3.5 py-2 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] transition-colors cursor-pointer whitespace-nowrap"
                >
                  <ImagePlus className="w-4 h-4 shrink-0" aria-hidden="true" />
                  <span>Attach</span>
                </button>

                <button
                  type="button"
                  disabled={isRunning && !isLiveCallActive}
                  aria-pressed={isLiveCallActive}
                  aria-label={isLiveCallActive ? 'End live voice call' : 'Start live voice call'}
                  onClick={handleToggleLiveCall}
                  className={`inline-flex items-center gap-1.5 min-h-[44px] px-3.5 py-2 rounded-xl border text-xs font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer disabled:opacity-60 ${
                    isLiveCallActive
                      ? 'border-[#9E3F37] bg-[#9E3F37] hover:bg-[#84332C] text-[#FCF9F2]'
                      : 'border-[#B8CBB4] dark:border-[#3D503D] bg-[#EAEFE6] dark:bg-[#253025] text-[#324B34] dark:text-[#B8D6AF] hover:bg-[#E0E8DA] dark:hover:bg-[#2C3A2C]'
                  }`}
                >
                  {isLiveCallActive ? (
                    <>
                      <PhoneOff className="w-4 h-4 shrink-0" aria-hidden="true" />
                      <span>End Call ({formatCallDuration(callDurationSeconds)})</span>
                    </>
                  ) : (
                    <>
                      <Phone className="w-4 h-4 shrink-0" aria-hidden="true" />
                      <span>Live Call</span>
                    </>
                  )}
                </button>

                <button
                  type="button"
                  onClick={onOpenMobileDeviceSheet}
                  className="lg:hidden inline-flex items-center gap-2 min-h-[44px] px-3.5 py-2 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] transition-colors cursor-pointer whitespace-nowrap"
                >
                  <Smartphone className="w-4 h-4 shrink-0" aria-hidden="true" />
                  <span>Phone</span>
                </button>
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  disabled={isRunning}
                  onClick={() => {
                    onGeminiHandoff(
                      prompt.trim() || 'Summarize my Android sandbox status and suggest next steps.'
                    );
                  }}
                  className="inline-flex items-center justify-center gap-1.5 min-h-[44px] px-3.5 py-2 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] disabled:opacity-60 text-[#2B2721] dark:text-[#F3EDE2] text-xs font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                >
                  <Sparkles className="w-3.5 h-3.5 text-[#486349] dark:text-[#A7C79E] shrink-0" aria-hidden="true" />
                  <span>Gemini App</span>
                </button>

                <button
                  type="submit"
                  disabled={isRunning}
                  className="inline-flex items-center justify-center gap-2 min-h-[44px] px-5 py-2 rounded-xl bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] disabled:opacity-60 text-[#FCF9F2] text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                >
                  {isRunning ? (
                    <>
                      <Loader2 className="w-4 h-4 animate-spin shrink-0" aria-hidden="true" />
                      <span>Running Agent</span>
                    </>
                  ) : (
                    <>
                      <Play className="w-4 h-4 shrink-0" aria-hidden="true" />
                      <span>Run Agent</span>
                    </>
                  )}
                </button>
              </div>
            </div>
          </form>

          {/* Quick Starters */}
          <div className="mt-5 pt-4 border-t border-[#EDE7D7] dark:border-[#2C2722]">
            <p className="text-xs font-medium text-[#726A5D] dark:text-[#9C9385] mb-2.5">
              Quick Android workflows
            </p>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              {QUICK_AGENT_TASKS.map((task) => (
                <button
                  key={task.id}
                  type="button"
                  disabled={isRunning}
                  onClick={() => handleQuickTask(task.prompt)}
                  className="text-left min-h-[44px] px-3.5 py-2.5 rounded-xl border border-[#E7E0CE] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] hover:border-[#8AA187] dark:hover:border-[#6A8469] hover:bg-[#F2ECE0] dark:hover:bg-[#26221D] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] transition-colors cursor-pointer disabled:opacity-50"
                >
                  {task.label}
                </button>
              ))}
            </div>
          </div>
        </section>

        {/* Execution Runs Timeline */}
        <section aria-label="Agent execution history" className="space-y-4">
          <div className="flex items-center justify-between gap-3">
            <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              Execution Trace ({runs.length})
            </h2>
            {runs.length > 0 && (
              <button
                type="button"
                onClick={onClearRuns}
                className="inline-flex items-center gap-1.5 min-h-[40px] px-3 rounded-lg text-xs font-medium text-[#726A5D] dark:text-[#9C9385] hover:text-[#9E3F37] dark:hover:text-[#E8948C] hover:bg-[#EFE9DC] dark:hover:bg-[#292520] transition-colors cursor-pointer"
              >
                <Trash2 className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Clear History</span>
              </button>
            )}
          </div>

          {runs.length === 0 ? (
            <div className="rounded-2xl border border-dashed border-[#D8CEB9] dark:border-[#3A342D] bg-[#FCF9F2]/75 dark:bg-[#221F1B] p-8 text-center">
              <p className="text-sm font-medium text-[#2B2721] dark:text-[#F3EDE2]">
                No agent runs yet
              </p>
              <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-1.5 max-w-md mx-auto leading-relaxed">
                Select a quick workflow above or type an Android task. NOCA Pocket decomposes it into Accessibility, File, and OpenShell steps governed by your sandbox policies.
              </p>
            </div>
          ) : (
            <div className="space-y-4">
              {runs.map((run) => (
                <article
                  key={run.id}
                  className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 space-y-4"
                >
                  <div className="space-y-1">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <h3 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                        {run.prompt}
                      </h3>
                      <div className="flex items-center gap-2 text-xs text-[#726A5D] dark:text-[#9C9385] shrink-0">
                        {voice.synthesisSupported && (run.finalResponse || run.error) && (
                          <button
                            type="button"
                            onClick={() => {
                              if (voice.isSpeaking && voice.speakingId === run.id) {
                                voice.stopSpeaking();
                              } else {
                                voice.speak(run.finalResponse || run.error || '', run.id);
                              }
                            }}
                            aria-label={
                              voice.isSpeaking && voice.speakingId === run.id
                                ? 'Stop reading reply aloud'
                                : 'Read reply aloud'
                            }
                            className="inline-flex items-center gap-1 min-h-[28px] px-2 rounded-lg text-[11px] font-medium text-[#5B5449] dark:text-[#C6BEB0] hover:bg-[#EFE9DC] dark:hover:bg-[#292520] transition-colors cursor-pointer"
                          >
                            {voice.isSpeaking && voice.speakingId === run.id ? (
                              <>
                                <Square className="w-3 h-3 shrink-0" aria-hidden="true" />
                                <span>Stop</span>
                              </>
                            ) : (
                              <>
                                <Volume2 className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                                <span>Listen</span>
                              </>
                            )}
                          </button>
                        )}
                        <span className="font-mono tabular-nums">
                          {new Date(run.createdAt).toLocaleTimeString([], {
                            hour: '2-digit',
                            minute: '2-digit',
                          })}
                        </span>
                      </div>
                    </div>
                    {run.attachmentName && (
                      <p className="text-xs font-mono text-[#726A5D] dark:text-[#9C9385]">
                        Attachment: {run.attachmentName}
                      </p>
                    )}
                  </div>

                  {run.error && (
                    <div className="rounded-xl border border-[#E6C5BF] dark:border-[#5C312D] bg-[#FBF1EE] dark:bg-[#2F1D1B] p-3.5 space-y-2.5">
                      <p className="text-xs text-[#8D3830] dark:text-[#E8A59E] leading-relaxed">
                        {run.error}
                      </p>
                      <button
                        type="button"
                        onClick={() =>
                          onRunPrompt(run.prompt, {
                            forceOfflineRun: true,
                            attachmentName: run.attachmentName,
                          })
                        }
                        className="inline-flex items-center gap-1.5 min-h-[38px] px-3 rounded-lg bg-[#2B2721] dark:bg-[#F3EDE2] text-[#FCF9F2] dark:text-[#2B2721] text-xs font-medium cursor-pointer"
                      >
                        <WifiOff className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Run Offline Instead</span>
                      </button>
                    </div>
                  )}

                  {run.steps.length > 0 && (
                    <ol className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] border-t border-b border-[#EDE7D7] dark:border-[#2C2722]">
                      {run.steps.map((step) => (
                        <li key={step.id} className="py-3 space-y-1.5">
                          <div className="flex flex-wrap items-start justify-between gap-2">
                            <div className="flex items-start gap-2.5 min-w-0">
                              <span className="font-mono tabular-nums text-xs text-[#857C6E] mt-0.5 shrink-0">
                                {String(step.index).padStart(2, '0')}.
                              </span>
                              <div className="min-w-0">
                                <p className="text-xs font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                                  {step.title}
                                </p>
                                <p className="text-xs text-[#6B6356] dark:text-[#A8A092] mt-0.5">
                                  {step.detail}
                                </p>
                                {step.command && (
                                  <code className="inline-block mt-1 px-2 py-0.5 rounded bg-[#F2ECE0] dark:bg-[#292520] text-[11px] font-mono text-[#2B2721] dark:text-[#E5DDD0]">
                                    $ {step.command}
                                  </code>
                                )}
                              </div>
                            </div>

                            <div className="flex items-center gap-1.5 text-xs shrink-0">
                              {step.status === 'completed' && (
                                <span className="inline-flex items-center gap-1 font-medium text-[#486349] dark:text-[#A7C79E]">
                                  <CheckCircle2 className="w-3.5 h-3.5" aria-hidden="true" />
                                  Completed
                                </span>
                              )}
                              {step.status === 'blocked' && (
                                <span className="inline-flex items-center gap-1 font-medium text-[#9E3F37] dark:text-[#E8948C]">
                                  <ShieldAlert className="w-3.5 h-3.5" aria-hidden="true" />
                                  Blocked
                                </span>
                              )}
                              {step.status === 'rejected' && (
                                <span className="inline-flex items-center gap-1 font-medium text-[#857C6E]">
                                  <ShieldAlert className="w-3.5 h-3.5" aria-hidden="true" />
                                  Rejected
                                </span>
                              )}
                              {step.status === 'awaiting_approval' && (
                                <span className="inline-flex items-center gap-1 font-medium text-[#8B6220] dark:text-[#E5C98E]">
                                  <ShieldCheck className="w-3.5 h-3.5" aria-hidden="true" />
                                  Approval needed
                                </span>
                              )}
                            </div>
                          </div>

                          {step.output && (
                            <pre className="ml-6 rounded-lg bg-[#F7F3EA] dark:bg-[#171512] border border-[#E7E0CE] dark:border-[#332E28] px-3 py-2 text-[11px] font-mono text-[#4A443B] dark:text-[#D4CCB9] overflow-x-auto whitespace-pre-wrap">
                              {step.output}
                            </pre>
                          )}

                          {step.status === 'blocked' && (
                            <p className="ml-6 text-xs text-[#9E3F37] dark:text-[#E8948C]">
                              {step.policyReason}
                            </p>
                          )}

                          {step.status === 'awaiting_approval' && (
                            <div className="ml-6 pt-1 flex flex-wrap items-center gap-2">
                              <p className="text-xs text-[#805C22] dark:text-[#E5C98E] w-full">
                                {step.policyReason}
                              </p>
                              <button
                                type="button"
                                onClick={() => onApproveStep(run.id, step.id)}
                                className="min-h-[38px] px-3.5 rounded-lg bg-[#526B53] hover:bg-[#435944] text-[#FCF9F2] text-xs font-medium cursor-pointer"
                              >
                                Approve Step
                              </button>
                              <button
                                type="button"
                                onClick={() => onRejectStep(run.id, step.id)}
                                className="min-h-[38px] px-3.5 rounded-lg border border-[#DFD7C5] dark:border-[#3A342D] text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0] hover:bg-[#F2ECE0] dark:hover:bg-[#292520] cursor-pointer"
                              >
                                Reject Step
                              </button>
                            </div>
                          )}
                        </li>
                      ))}
                    </ol>
                  )}

                  {run.finalResponse && (
                    <p className="text-sm text-[#3F3A32] dark:text-[#E5DDD0] leading-relaxed">
                      {run.finalResponse}
                    </p>
                  )}
                </article>
              ))}
            </div>
          )}
        </section>
      </div>

      {/* Right Column: Live Android Target Controller (Desktop) */}
      <div className="hidden lg:block lg:col-span-5 xl:col-span-4 lg:sticky lg:top-20">
        <AndroidPhonePreview
          device={device}
          files={files}
          onSwitchApp={onSwitchApp}
          onToggleSetting={onToggleSetting}
          onChangeBrightness={onChangeBrightness}
          onGeminiHandoff={onGeminiHandoff}
          isExecuting={isRunning}
          isLiveCallActive={isLiveCallActive}
          callDurationLabel={formatCallDuration(callDurationSeconds)}
        />
      </div>

      {/* Mobile Bottom Sheet for Android Target Controller */}
      {showMobileDeviceSheet && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Android Target Controller Preview"
          className="lg:hidden fixed inset-0 z-50 flex items-end bg-[#1A1815]/50 backdrop-blur-xs"
        >
          <div className="w-full max-h-[88vh] overflow-y-auto rounded-t-3xl bg-[#F7F3EA] dark:bg-[#1A1815] p-4 pb-8 shadow-2xl">
            <div className="w-10 h-1.5 bg-[#D4CBB7] dark:bg-[#3F3830] rounded-full mx-auto mb-3" />
            <div className="flex items-center justify-between mb-3 px-1">
              <span className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Target Android Handset
              </span>
              <button
                type="button"
                onClick={onCloseMobileDeviceSheet}
                aria-label="Close Android device preview"
                className="min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl text-[#726A5D] hover:bg-[#EFE9DC] dark:hover:bg-[#292520] cursor-pointer"
              >
                <X className="w-5 h-5" aria-hidden="true" />
              </button>
            </div>
            <AndroidPhonePreview
              device={device}
              files={files}
              onSwitchApp={onSwitchApp}
              onToggleSetting={onToggleSetting}
              onChangeBrightness={onChangeBrightness}
              onGeminiHandoff={onGeminiHandoff}
              isExecuting={isRunning}
              isLiveCallActive={isLiveCallActive}
              callDurationLabel={formatCallDuration(callDurationSeconds)}
            />
          </div>
        </div>
      )}
    </div>
  );
};
