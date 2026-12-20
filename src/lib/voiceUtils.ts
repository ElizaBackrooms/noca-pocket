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

export function mapSpeechErrorToMessage(errorCode: string): string {
  switch (errorCode) {
    case 'not-allowed':
    case 'service-not-allowed':
      return 'Microphone permission was denied. Allow mic access in your browser or Android settings to use voice input.';
    case 'no-speech':
      return 'No speech detected. Tap Voice and try speaking closer to the microphone.';
    case 'audio-capture':
      return 'No microphone was found on this device.';
    case 'network':
      return 'Speech recognition requires network access in this browser. Offline voice works in the native Android app.';
    case 'aborted':
      return '';
    default:
      return 'Voice input stopped unexpectedly. Please try again.';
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
  win: Partial<Window & { webkitSpeechRecognition?: SpeechRecognitionConstructor; SpeechRecognition?: SpeechRecognitionConstructor }> | undefined
): SpeechRecognitionConstructor | null {
  if (!win) return null;
  return win.SpeechRecognition ?? win.webkitSpeechRecognition ?? null;
}
