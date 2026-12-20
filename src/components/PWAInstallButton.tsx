import React, { useState } from 'react';
import { Download, Smartphone, X } from 'lucide-react';
import { usePWAInstall } from '../hooks/usePWAInstall';

interface PWAInstallButtonProps {
  variant?: 'primary' | 'subtle';
  showFallbackGuide?: boolean;
}

export const PWAInstallButton: React.FC<PWAInstallButtonProps> = ({
  variant = 'primary',
  showFallbackGuide = false,
}) => {
  const { isInstallable, isInstalled, isIOS, install } = usePWAInstall();
  const [showGuide, setShowGuide] = useState(false);

  if (isInstalled) {
    return null;
  }

  const baseClass =
    variant === 'primary'
      ? 'inline-flex items-center justify-center gap-2 min-h-[44px] px-4 py-2 rounded-xl bg-[#526B53] hover:bg-[#435944] text-[#FCF9F2] text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer'
      : 'inline-flex items-center justify-center gap-2 min-h-[44px] px-3.5 py-2 rounded-xl border border-[#DFD7C5] dark:border-[#363029] bg-[#FCF9F2] dark:bg-[#26221D] text-[#2B2721] dark:text-[#F3EDE2] hover:bg-[#EFE9DC] dark:hover:bg-[#302B25] text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer';

  if (isInstallable) {
    return (
      <button type="button" onClick={install} className={baseClass}>
        <Download className="w-4 h-4 shrink-0" aria-hidden="true" />
        <span>Install App</span>
      </button>
    );
  }

  if (isIOS || showFallbackGuide) {
    return (
      <>
        <button type="button" onClick={() => setShowGuide(true)} className={baseClass}>
          <Smartphone className="w-4 h-4 shrink-0" aria-hidden="true" />
          <span>{isIOS ? 'Install on iOS' : 'Install on Android'}</span>
        </button>

        {showGuide && (
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="pwa-install-guide-title"
            className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-[#2B2721]/45 backdrop-blur-xs p-4"
          >
            <div className="w-full max-w-md rounded-2xl border border-[#E5DEC9] dark:border-[#363029] bg-[#FCF9F2] dark:bg-[#221F1B] p-6 shadow-xl">
              <div className="flex items-center justify-between gap-4">
                <h3
                  id="pwa-install-guide-title"
                  className="text-lg font-semibold text-[#2B2721] dark:text-[#F3EDE2]"
                >
                  {isIOS ? 'Install on iPhone or iPad' : 'Install NOCA Pocket on Android'}
                </h3>
                <button
                  type="button"
                  onClick={() => setShowGuide(false)}
                  aria-label="Close install instructions"
                  className="min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl text-[#726A5D] hover:bg-[#EFE9DC] dark:text-[#A89F90] dark:hover:bg-[#2F2A24] cursor-pointer"
                >
                  <X className="w-5 h-5" aria-hidden="true" />
                </button>
              </div>

              {isIOS ? (
                <ol className="mt-4 space-y-2.5 text-sm text-[#5B5449] dark:text-[#C6BEB0] list-decimal list-inside">
                  <li>Tap the Share icon in the Safari toolbar.</li>
                  <li>Scroll down and tap Add to Home Screen.</li>
                  <li>Launch NOCA Pocket offline directly from your home screen.</li>
                </ol>
              ) : (
                <ol className="mt-4 space-y-2.5 text-sm text-[#5B5449] dark:text-[#C6BEB0] list-decimal list-inside">
                  <li>Open this URL in Chrome or Brave on your Android phone.</li>
                  <li>Tap the browser menu and select Install app or Add to Home screen.</li>
                  <li>The offline service worker caches the interface, OpenShell CLI, and local router config automatically.</li>
                </ol>
              )}

              <button
                type="button"
                onClick={() => setShowGuide(false)}
                className="mt-6 w-full min-h-[44px] rounded-xl bg-[#2B2721] dark:bg-[#F3EDE2] text-[#FCF9F2] dark:text-[#2B2721] text-sm font-medium hover:opacity-90 transition-opacity cursor-pointer"
              >
                Done
              </button>
            </div>
          </div>
        )}
      </>
    );
  }

  return null;
};
