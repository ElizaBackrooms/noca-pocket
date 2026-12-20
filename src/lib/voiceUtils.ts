export function formatSpeechText(raw: string, maxLength = 700): string {
  const cleaned = raw
    .replace(/```[\s\S]*?```/g, ' code block omitted. ')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/https?:\/\/\S+/g, ' link ')
    .replace(/\/(sdcard|data|system|storage)\/[^\s,;!?)]+(?<![.])/g, (match) => {
      const leaf = match.split('/').filter(Boolean).pop();
      return leaf ? ` file ${leaf} ` : ' local file ';
    })
    .replace(/[*_#>~]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();

  if (cleaned.length <= maxLength) {
    return cleaned;
  }

  const sliced = cleaned.slice(0, maxLength);
  const lastPeriod = sliced.lastIndexOf('.');
  return lastPeriod > maxLength * 0.5 ? sliced.slice(0, lastPeriod + 1) : `${sliced.trim()}...`;
}

export function combineTranscript(existingPrompt: string, spokenTranscript: string): string {
  const base = existingPrompt.trim();
  const addition = spokenTranscript.trim();
  if (!addition) return base;
  if (!base) return addition;
  return `${base} ${addition}`;
}

export function mergeLiveTranscript(committed: string, interim: string): string {
  return combineTranscript(committed, interim);
}

export interface SpeechVoiceLike {
  name: string;
  lang: string;
  localService?: boolean;
  default?: boolean;
}

export function pickPreferredVoice<T extends SpeechVoiceLike>(
  voices: readonly T[],
  preferredLang = 'en-US'
): T | null {
  if (!voices.length) return null;
  const targetLang = preferredLang.toLowerCase();
  const langPrefix = targetLang.split('-')[0];

  const scoreVoice = (voice: T): number => {
    let score = 0;
    const vLang = voice.lang.toLowerCase();
    const vName = voice.name.toLowerCase();

    if (vLang === targetLang) score += 40;
    else if (vLang.startsWith(`${langPrefix}-`) || vLang === langPrefix) score += 25;

    if (/\b(natural|neural|online|enhanced|premium)\b/.test(vName)) score += 30;
    if (/\b(google|samantha|aria|jenny|ava|allison|serena|daniel)\b/.test(vName)) score += 15;
    if (voice.localService) score += 8;
    if (voice.default) score += 5;
    if (/\b(espeak|compact|robot)\b/.test(vName)) score -= 20;

    return score;
  };

  let best: T | null = null;
  let bestScore = -Infinity;
  for (const voice of voices) {
    const s = scoreVoice(voice);
    if (s > bestScore) {
      best = voice;
      bestScore = s;
    }
  }
  return best;
}

export function mapSpeechErrorToMessage(errorCode: string): string {
  switch (errorCode) {
    case 'not-allowed':
    case 'service-not-allowed':
      return 'Microphone permission was denied. Allow mic access in your browser or Android settings to use voice input.';
    case 'no-speech':
      return 'No speech detected. Tap Talk and speak naturally.';
    case 'audio-capture':
      return 'No microphone was found on this device.';
    case 'network':
      return 'Speech recognition requires network access in this browser. Offline voice works in the native Android app.';
    case 'aborted':
      return '';
    default:
      return 'Voice input paused unexpectedly. Tap Talk to try again.';
  }
}

export interface SpeechRecognitionLike {
  lang: string;
  continuous: boolean;
  interimResults: boolean;
  maxAlternatives: number;
  start: () => void;
  stop: () => void;
  abort: () => void;
  onstart: (() => void) | null;
  onend: (() => void) | null;
  onerror: ((event: { error: string }) => void) | null;
  onresult:
    | ((event: {
        resultIndex: number;
        results: ArrayLike<{
          isFinal: boolean;
          0?: { transcript?: string };
        }>;
      }) => void)
    | null;
}

export type SpeechRecognitionConstructor = new () => SpeechRecognitionLike;

export function getSpeechRecognitionCtor(
  win: Partial<
    Window & {
      webkitSpeechRecognition?: SpeechRecognitionConstructor;
      SpeechRecognition?: SpeechRecognitionConstructor;
    }
  > | undefined
): SpeechRecognitionConstructor | null {
  if (!win) return null;
  return win.SpeechRecognition ?? win.webkitSpeechRecognition ?? null;
}

const HANG_UP_PHRASES = [
  'end call',
  'hang up',
  'stop call',
  'disconnect',
  'stop listening',
  'goodbye',
  'bye noca',
  'bye now',
  'that is all',
  "that's all",
];

export function isHangUpPhrase(spoken: string): boolean {
  const normalized = spoken
    .toLowerCase()
    .replace(/[^a-z'\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  if (!normalized) return false;
  return HANG_UP_PHRASES.some(
    (phrase) =>
      normalized === phrase ||
      normalized.startsWith(`${phrase} `) ||
      normalized.endsWith(` ${phrase}`)
  );
}

export function formatCallDuration(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

