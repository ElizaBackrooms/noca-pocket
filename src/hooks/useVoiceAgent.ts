import { useCallback, useEffect, useRef, useState } from 'react';
import {
  formatSpeechText,
  getSpeechRecognitionCtor,
  mapSpeechErrorToMessage,
  mergeLiveTranscript,
  pickPreferredVoice,
  type SpeechRecognitionLike,
} from '../lib/voiceUtils';

export interface StartListeningOptions {
  silenceCommitMs?: number;
  onNoSpeech?: () => void;
}

export interface UseVoiceAgentResult {
  recognitionSupported: boolean;
  synthesisSupported: boolean;
  isListening: boolean;
  isSpeaking: boolean;
  speakingId: string | null;
  interimTranscript: string;
  voiceError: string;
  startListening: (
    onFinalTranscript: (transcript: string) => void,
    options?: StartListeningOptions
  ) => void;
  stopListening: (commitPending?: boolean) => void;
  speak: (text: string, id?: string, onEnded?: () => void) => void;
  stopSpeaking: () => void;
  clearVoiceError: () => void;
}

export function useVoiceAgent(): UseVoiceAgentResult {
  const recognitionSupported =
    typeof window !== 'undefined' && getSpeechRecognitionCtor(window) !== null;
  const synthesisSupported =
    typeof window !== 'undefined' &&
    typeof window.speechSynthesis !== 'undefined' &&
    typeof window.SpeechSynthesisUtterance !== 'undefined';

  const [isListening, setIsListening] = useState(false);
  const [isSpeaking, setIsSpeaking] = useState(false);
  const [speakingId, setSpeakingId] = useState<string | null>(null);
  const [interimTranscript, setInterimTranscript] = useState('');
  const [voiceError, setVoiceError] = useState('');

  const recognitionRef = useRef<SpeechRecognitionLike | null>(null);
  const activeUtteranceRef = useRef<SpeechSynthesisUtterance | null>(null);
  const silenceTimerRef = useRef<number | null>(null);
  const committedRef = useRef('');
  const latestInterimRef = useRef('');
  const onCompleteRef = useRef<((transcript: string) => void) | null>(null);
  const hasEmittedRef = useRef(false);
  const voicesRef = useRef<SpeechSynthesisVoice[]>([]);

  useEffect(() => {
    if (!synthesisSupported) return;
    const loadVoices = () => {
      voicesRef.current = window.speechSynthesis.getVoices();
    };
    loadVoices();
    window.speechSynthesis.addEventListener?.('voiceschanged', loadVoices);
    return () => {
      window.speechSynthesis.removeEventListener?.('voiceschanged', loadVoices);
    };
  }, [synthesisSupported]);

  const clearSilenceTimer = useCallback(() => {
    if (silenceTimerRef.current !== null) {
      window.clearTimeout(silenceTimerRef.current);
      silenceTimerRef.current = null;
    }
  }, []);

  const stopSpeaking = useCallback(() => {
    if (typeof window !== 'undefined' && window.speechSynthesis) {
      window.speechSynthesis.cancel();
    }
    activeUtteranceRef.current = null;
    setIsSpeaking(false);
    setSpeakingId(null);
  }, []);

  const flushAndEmit = useCallback((shouldEmit: boolean) => {
    clearSilenceTimer();
    const combined = mergeLiveTranscript(committedRef.current, latestInterimRef.current);
    const cb = onCompleteRef.current;
    committedRef.current = '';
    latestInterimRef.current = '';
    setInterimTranscript('');

    if (shouldEmit && !hasEmittedRef.current && combined && cb) {
      hasEmittedRef.current = true;
      onCompleteRef.current = null;
      cb(combined);
    } else if (!shouldEmit) {
      hasEmittedRef.current = true;
      onCompleteRef.current = null;
    }
  }, [clearSilenceTimer]);

  const stopListening = useCallback(
    (commitPending = true) => {
      clearSilenceTimer();
      const rec = recognitionRef.current;
      recognitionRef.current = null;
      if (rec) {
        rec.onresult = null;
        rec.onerror = null;
        rec.onend = null;
        try {
          rec.stop();
        } catch {
          // Already stopped
        }
      }
      setIsListening(false);
      flushAndEmit(commitPending);
    },
    [clearSilenceTimer, flushAndEmit]
  );

  const startListening = useCallback(
    (onFinalTranscript: (transcript: string) => void, options?: StartListeningOptions) => {
      if (typeof window === 'undefined') return;
      const Ctor = getSpeechRecognitionCtor(window);
      if (!Ctor) {
        setVoiceError(
          'Voice dictation is not supported in this browser. Try Chrome on Android or the native Android APK.'
        );
        return;
      }

      // Instant barge-in: stop speaking before opening mic
      stopSpeaking();
      clearSilenceTimer();
      setVoiceError('');
      setInterimTranscript('');
      committedRef.current = '';
      latestInterimRef.current = '';
      hasEmittedRef.current = false;
      onCompleteRef.current = onFinalTranscript;

      if (recognitionRef.current) {
        try {
          recognitionRef.current.onend = null;
          recognitionRef.current.onerror = null;
          recognitionRef.current.abort();
        } catch {
          // Ignore cleanup errors
        }
      }

      const silenceCommitMs = options?.silenceCommitMs ?? 1350;
      const recognition = new Ctor();
      recognition.lang = navigator.language || 'en-US';
      recognition.continuous = true;
      recognition.interimResults = true;
      recognition.maxAlternatives = 1;

      const scheduleSilenceCommit = () => {
        clearSilenceTimer();
        silenceTimerRef.current = window.setTimeout(() => {
          const text = mergeLiveTranscript(committedRef.current, latestInterimRef.current);
          if (text) {
            stopListening(true);
          }
        }, silenceCommitMs);
      };

      recognition.onstart = () => {
        setIsListening(true);
      };

      recognition.onresult = (event) => {
        let finalChunk = '';
        let interimChunk = '';
        for (let i = event.resultIndex; i < event.results.length; i += 1) {
          const result = event.results[i];
          const text = result[0]?.transcript ?? '';
          if (result.isFinal) {
            finalChunk += `${text} `;
          } else {
            interimChunk += text;
          }
        }
        if (finalChunk.trim()) {
          committedRef.current = mergeLiveTranscript(committedRef.current, finalChunk);
        }
        latestInterimRef.current = interimChunk.trim();
        const livePreview = mergeLiveTranscript(committedRef.current, latestInterimRef.current);
        setInterimTranscript(livePreview);

        if (livePreview) {
          scheduleSilenceCommit();
        }
      };

      recognition.onerror = (event) => {
        clearSilenceTimer();
        const pending = mergeLiveTranscript(committedRef.current, latestInterimRef.current);
        if (event.error === 'no-speech') {
          if (pending) {
            stopListening(true);
            return;
          }
          if (options?.onNoSpeech) {
            setIsListening(false);
            flushAndEmit(false);
            options.onNoSpeech();
            return;
          }
        }
        const message = mapSpeechErrorToMessage(event.error);
        if (message) {
          setVoiceError(message);
        }
        setIsListening(false);
        flushAndEmit(false);
      };

      recognition.onend = () => {
        clearSilenceTimer();
        setIsListening(false);
        recognitionRef.current = null;
        flushAndEmit(true);
      };

      recognitionRef.current = recognition;
      try {
        recognition.start();
      } catch {
        setVoiceError('Could not start microphone listening. Check browser permissions and try again.');
        setIsListening(false);
        recognitionRef.current = null;
        onCompleteRef.current = null;
      }
    },
    [clearSilenceTimer, flushAndEmit, stopListening, stopSpeaking]
  );

  const speak = useCallback(
    (rawText: string, id?: string, onEnded?: () => void) => {
      if (!synthesisSupported) {
        onEnded?.();
        return;
      }
      const text = formatSpeechText(rawText);
      if (!text) {
        onEnded?.();
        return;
      }

      window.speechSynthesis.cancel();
      const utterance = new window.SpeechSynthesisUtterance(text);
      const lang = navigator.language || 'en-US';
      utterance.lang = lang;
      utterance.rate = 1.03;
      utterance.pitch = 1.0;

      const availableVoices = voicesRef.current.length
        ? voicesRef.current
        : window.speechSynthesis.getVoices();
      const chosen = pickPreferredVoice(availableVoices, lang);
      if (chosen) {
        utterance.voice = chosen;
      }

      utterance.onstart = () => {
        setIsSpeaking(true);
        setSpeakingId(id ?? null);
      };
      utterance.onend = () => {
        if (activeUtteranceRef.current === utterance) {
          activeUtteranceRef.current = null;
          setIsSpeaking(false);
          setSpeakingId(null);
          onEnded?.();
        }
      };
      utterance.onerror = () => {
        if (activeUtteranceRef.current === utterance) {
          activeUtteranceRef.current = null;
          setIsSpeaking(false);
          setSpeakingId(null);
        }
      };

      activeUtteranceRef.current = utterance;
      window.speechSynthesis.speak(utterance);
    },
    [synthesisSupported]
  );

  const clearVoiceError = useCallback(() => {
    setVoiceError('');
  }, []);

  useEffect(() => {
    return () => {
      clearSilenceTimer();
      if (recognitionRef.current) {
        try {
          recognitionRef.current.onend = null;
          recognitionRef.current.abort();
        } catch {
          // Ignore unmount cleanup errors
        }
      }
      if (typeof window !== 'undefined' && window.speechSynthesis) {
        window.speechSynthesis.cancel();
      }
    };
  }, [clearSilenceTimer]);

  return {
    recognitionSupported,
    synthesisSupported,
    isListening,
    isSpeaking,
    speakingId,
    interimTranscript,
    voiceError,
    startListening,
    stopListening,
    speak,
    stopSpeaking,
    clearVoiceError,
  };
}
