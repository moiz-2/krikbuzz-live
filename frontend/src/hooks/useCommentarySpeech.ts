import { useCallback, useEffect, useRef, useState } from 'react';

export interface UseCommentarySpeechResult {
  supported: boolean;
  enabled: boolean;
  toggle: () => void;
  speak: (text: string, ballSeq: number) => void;
  stop: () => void;
}

function isSpeechSupported(): boolean {
  return (
    typeof window !== 'undefined' &&
    'speechSynthesis' in window &&
    typeof window.SpeechSynthesisUtterance !== 'undefined'
  );
}

export function useCommentarySpeech(): UseCommentarySpeechResult {
  const [supported] = useState<boolean>(() => isSpeechSupported());
  const [enabled, setEnabled] = useState(false);
  const enabledRef = useRef(enabled);
  enabledRef.current = enabled;
  const lastSpokenSeqRef = useRef<number>(-1);

  const stop = useCallback(() => {
    if (!supported) {
      return;
    }
    try {
      window.speechSynthesis.cancel();
    } catch {
      // Ignore synthesis cancel failures on restrictive browsers.
    }
  }, [supported]);

  const toggle = useCallback(() => {
    if (!supported) {
      return;
    }
    setEnabled((prev) => {
      const next = !prev;
      if (!next) {
        stop();
      }
      return next;
    });
  }, [stop, supported]);

  const speak = useCallback(
    (text: string, ballSeq: number) => {
      if (!supported || !enabledRef.current) {
        return;
      }
      const trimmed = text.trim();
      if (!trimmed || ballSeq === lastSpokenSeqRef.current) {
        return;
      }
      lastSpokenSeqRef.current = ballSeq;
      try {
        // Keep queue fresh during fast 3s demo ticks so speech stays close to live action.
        window.speechSynthesis.cancel();
        const utterance = new window.SpeechSynthesisUtterance(trimmed);
        utterance.rate = 1.04;
        utterance.pitch = 1.0;
        window.speechSynthesis.speak(utterance);
      } catch {
        // Ignore browser autoplay/speech errors cleanly.
      }
    },
    [supported],
  );

  useEffect(() => {
    return () => {
      stop();
    };
  }, [stop]);

  return {
    supported,
    enabled,
    toggle,
    speak,
    stop,
  };
}
