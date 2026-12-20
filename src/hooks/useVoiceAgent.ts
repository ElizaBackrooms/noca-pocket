import { useCallback, useEffect, useRef, useState } from 'react';
import {
  formatSpeechText,
  getSpeechRecognitionCtor,
  mapSpeechErrorToMessage,
  type SpeechRecognitionLike,
} from '../lib/voiceUtils';

interface UseVoiceAgentResult {
  recognitionSupported: boolean;
  synthesisSupported: boolean;
  isListening: boolean;
  isSpeaking: boolean;
  speakingId: string | null;
  interimTranscript: string;
  voiceError: string;
  startListening: (onFinalTranscript: (transcript: string) => void) => void;
  stopListening: () => void;
  speak: (text: string, id?: string) => void;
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

  const stopSpeaking = useCallback(() => {
    if (typeof window !== 'undefined' && window.speechSynthesis) {
      window.speechSynthesis.cancel();
    }
    activeUtteranceRef.current = null;
    setIsSpeaking(false);
    setSpeakingId(null);
  }, []);

  const stopListening = useCallback(() => {
    if (recognitionRef.current) {
      try {
        recognitionRef.current.stop();
      } catch {
        // Already stopped
      }
    }
    setIsListening(false);
    setInterimTranscript('');
  }, []);

  const startListening = useCallback((onFinalTranscript: (transcript: string) => void) => {
    if (typeof window === 'undefined') return;
    const Ctor = getSpeechRecognitionCtor(window);
    if (!Ctor) {
      setVoiceError(
        'Voice dictation is not supported in this browser. Try Chrome on Android or the native Android APK.'
      );
      return;
    }

    stopSpeaking();
    setVoiceError('');
    setInterimTranscript('');

    if (recognitionRef.current) {
      try {
        recognitionRef.current.abort();
      } catch {
        // Ignore cleanup errors
      }
    }

    const recognition = new Ctor();
    recognition.lang = navigator.language || 'en-US';
    recognition.continuous = false;
    recognition.interimResults = true;
    recognition.maxAlternatives = 1;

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
      setInterimTranscript(interimChunk.trim());
      if (finalChunk.trim()) {
        onFinalTranscript(finalChunk.trim());
      }
    };

    recognition.onerror = (event) => {
      const message = mapSpeechErrorToMessage(event.error);
      if (message) {
        setVoiceError(message);
      }
      setIsListening(false);
      setInterimTranscript('');
    };

    recognition.onend = () => {
      setIsListening(false);
      setInterimTranscript('');
      recognitionRef.current = null;
    };

    recognitionRef.current = recognition;
    try {
      recognition.start();
    } catch {
      setVoiceError('Could not start microphone listening. Check browser permissions and try again.');
      setIsListening(false);
      recognitionRef.current = null;
    }
  }, [stopSpeaking]);

  const speak = useCallback(
    (rawText: string, id?: string) => {
      if (!synthesisSupported) return;
      const text = formatSpeechText(rawText);
      if (!text) return;

      window.speechSynthesis.cancel();
      const utterance = new window.SpeechSynthesisUtterance(text);
      utterance.lang = navigator.language || 'en-US';
      utterance.rate = 0.98;
      utterance.pitch = 1.0;

      utterance.onstart = () => {
        setIsSpeaking(true);
        setSpeakingId(id ?? null);
      };
      utterance.onend = () => {
        if (activeUtteranceRef.current === utterance) {
          activeUtteranceRef.current = null;
          setIsSpeaking(false);
          setSpeakingId(null);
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
      if (recognitionRef.current) {
        try {
          recognitionRef.current.abort();
        } catch {
          // Ignore unmount cleanup errors
        }
      }
      if (typeof window !== 'undefined' && window.speechSynthesis) {
        window.speechSynthesis.cancel();
      }
    };
  }, []);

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
