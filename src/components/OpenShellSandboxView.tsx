import React, { useState } from 'react';
import {
  FileText,
  FolderLock,
  Plus,
  Shield,
  Terminal,
  Trash2,
} from 'lucide-react';
import type {
  AuditEntry,
  NetworkPolicyMode,
  OpenShellPolicy,
  SandboxFile,
  ShellHistoryItem,
} from '../lib/types';

interface OpenShellSandboxViewProps {
  policy: OpenShellPolicy;
  files: SandboxFile[];
  auditLog: AuditEntry[];
  shellHistory: ShellHistoryItem[];
  onUpdatePolicy: (next: OpenShellPolicy) => void;
  onRunShellCommand: (command: string) => void;
  onDeleteSandboxFile: (path: string) => void;
}

const NETWORK_OPTIONS: { id: NetworkPolicyMode; label: string; desc: string }[] = [
  { id: 'air-gapped', label: 'Air-Gapped Offline', desc: 'Blocks all cloud and LAN traffic' },
  { id: 'local-lan', label: 'Local LAN Only', desc: 'Allows 127.0.0.1 and local Wi-Fi models' },
  { id: 'cloud-allowlist', label: 'Cloud Allowlist', desc: 'Allows hybrid online Gemini routing' },
];

const QUICK_CLI_COMMANDS = [
  'noca router status',
  'noca policy check',
  'ls /sdcard',
  'cat /sdcard/Documents/field-notes.txt',
  'uname -a',
  'help',
];

export const OpenShellSandboxView: React.FC<OpenShellSandboxViewProps> = ({
  policy,
  files,
  auditLog,
  shellHistory,
  onUpdatePolicy,
  onRunShellCommand,
  onDeleteSandboxFile,
}) => {
  const [commandInput, setCommandInput] = useState('');
  const [mountInput, setMountInput] = useState('');
  const [mountError, setMountError] = useState('');
  const [selectedFilePath, setSelectedFilePath] = useState<string>(files[0]?.path ?? '');

  const selectedFile = files.find((f) => f.path === selectedFilePath) ?? files[0] ?? null;

  const handleShellSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!commandInput.trim()) return;
    onRunShellCommand(commandInput);
    setCommandInput('');
  };

  const handleAddMount = (e: React.FormEvent) => {
    e.preventDefault();
    const cleaned = mountInput.trim().replace(/\/+$/, '');
    if (!cleaned.startsWith('/') || cleaned === '/system' || cleaned.startsWith('/system/') || cleaned.includes('..')) {
      setMountError('Enter a valid non-system Android path starting with / (e.g., /sdcard/Download).');
      return;
    }
    if (policy.writablePaths.includes(cleaned)) {
      setMountError('Mount path is already allowlisted.');
      return;
    }
    setMountError('');
    setMountInput('');
    onUpdatePolicy({
      ...policy,
      writablePaths: [...policy.writablePaths, cleaned],
    });
  };

  const handleRemoveMount = (mount: string) => {
    onUpdatePolicy({
      ...policy,
      writablePaths: policy.writablePaths.filter((m) => m !== mount),
    });
  };

  return (
    <div className="space-y-6">
      {/* Row 1: OpenShell Policy Guardrails */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6 space-y-5">
        <div className="flex items-start justify-between gap-3 pb-4 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          <div>
            <h2 className="text-base font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
              OpenShell Sandbox Policies
            </h2>
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] mt-0.5">
              Active policies enforce what NOCA controllers can execute on your Android device in real time.
            </p>
          </div>
          <Shield className="w-5 h-5 text-[#486349] dark:text-[#A7C79E] shrink-0" aria-hidden="true" />
        </div>

        {/* Network Mode Selector */}
        <div className="space-y-2">
          <p className="text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0]">Network Isolation</p>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5" role="radiogroup" aria-label="OpenShell network isolation">
            {NETWORK_OPTIONS.map((opt) => {
              const selected = policy.networkMode === opt.id;
              return (
                <button
                  key={opt.id}
                  type="button"
                  role="radio"
                  aria-checked={selected}
                  onClick={() => onUpdatePolicy({ ...policy, networkMode: opt.id })}
                  className={`text-left min-h-[60px] p-3.5 rounded-xl border transition-colors cursor-pointer ${
                    selected
                      ? 'border-[#526B53] dark:border-[#7B9A79] bg-[#EAEFE6] dark:bg-[#263026]'
                      : 'border-[#E5DEC9] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] hover:border-[#C7BFA9]'
                  }`}
                >
                  <p className="text-xs font-semibold text-[#2B2721] dark:text-[#F3EDE2]">{opt.label}</p>
                  <p className="text-[11px] text-[#726A5D] dark:text-[#9C9385] mt-0.5">{opt.desc}</p>
                </button>
              );
            })}
          </div>
        </div>

        {/* Permission Switches */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-1">
          {[
            {
              key: 'allowUiAutomation' as const,
              label: 'Android Accessibility UI Automation',
              desc: 'Permits ui_tap and ui_toggle actions on Android settings and views',
            },
            {
              key: 'allowShellExec' as const,
              label: 'Termux / OpenShell Execution',
              desc: 'Permits sandboxed shell commands inside jailed paths',
            },
            {
              key: 'allowAppIntents' as const,
              label: 'Android App Intent Launcher',
              desc: 'Permits launching Android apps and creating local Notes',
            },
            {
              key: 'requireApprovalForDestructive' as const,
              label: 'Human Approval for Destructive Actions',
              desc: 'Pauses rm, wipe, or reboot commands until you tap Approve Step',
            },
          ].map((item) => {
            const enabled = policy[item.key];
            return (
              <div
                key={item.key}
                className="flex items-center justify-between gap-3 rounded-xl border border-[#E7E0CE] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] p-3.5"
              >
                <div className="min-w-0">
                  <p className="text-xs font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                    {item.label}
                  </p>
                  <p className="text-[11px] text-[#726A5D] dark:text-[#9C9385] mt-0.5">
                    {item.desc}
                  </p>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={enabled}
                  aria-label={`Toggle ${item.label}`}
                  onClick={() => onUpdatePolicy({ ...policy, [item.key]: !enabled })}
                  className={`min-h-[38px] min-w-[60px] px-3 rounded-lg text-xs font-mono font-medium transition-colors shrink-0 cursor-pointer ${
                    enabled
                      ? 'bg-[#526B53] text-[#FCF9F2]'
                      : 'bg-[#E7E0CE] dark:bg-[#2E2A24] text-[#5B5449] dark:text-[#9C9385]'
                  }`}
                >
                  {enabled ? 'ON' : 'OFF'}
                </button>
              </div>
            );
          })}
        </div>

        {/* Jailed Writable Mounts */}
        <div className="pt-3 border-t border-[#EDE7D7] dark:border-[#2C2722] space-y-3">
          <div className="flex items-center justify-between gap-2">
            <span className="inline-flex items-center gap-1.5 text-xs font-medium text-[#5B5449] dark:text-[#C6BEB0]">
              <FolderLock className="w-4 h-4" aria-hidden="true" />
              Writable Sandbox Mounts (/system locked read-only)
            </span>
          </div>

          <div className="flex flex-wrap gap-2">
            {policy.writablePaths.map((mount) => (
              <div
                key={mount}
                className="inline-flex items-center gap-2 rounded-lg border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] pl-3 pr-1.5 py-1 text-xs font-mono text-[#2B2721] dark:text-[#F3EDE2]"
              >
                <span>{mount}</span>
                <button
                  type="button"
                  onClick={() => handleRemoveMount(mount)}
                  aria-label={`Remove writable mount ${mount}`}
                  className="min-h-[28px] min-w-[28px] flex items-center justify-center rounded text-[#857C6E] hover:text-[#9E3F37] dark:hover:text-[#E8948C] cursor-pointer"
                >
                  <Trash2 className="w-3.5 h-3.5" aria-hidden="true" />
                </button>
              </div>
            ))}
          </div>

          <form onSubmit={handleAddMount} className="flex flex-col sm:flex-row gap-2">
            <label htmlFor="add-writable-mount" className="sr-only">
              Add writable Android path
            </label>
            <input
              id="add-writable-mount"
              type="text"
              value={mountInput}
              onChange={(e) => {
                setMountInput(e.target.value);
                if (mountError) setMountError('');
              }}
              placeholder="/sdcard/Download"
              className="flex-1 min-h-[44px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3 py-2 text-xs font-mono text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53]"
            />
            <button
              type="submit"
              className="inline-flex items-center justify-center gap-1.5 min-h-[44px] px-4 rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#292520] hover:bg-[#EFE9DC] dark:hover:bg-[#312C26] text-xs font-medium text-[#2B2721] dark:text-[#F3EDE2] cursor-pointer whitespace-nowrap"
            >
              <Plus className="w-4 h-4" aria-hidden="true" />
              <span>Allow Mount</span>
            </button>
          </form>
          {mountError && (
            <p role="alert" className="text-xs text-[#9E3F37] dark:text-[#E8948C]">
              {mountError}
            </p>
          )}
        </div>
      </section>

      {/* Row 2: Interactive OpenShell Terminal + Sandbox Files */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        <section className="lg:col-span-7 rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 space-y-3">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Terminal className="w-4 h-4 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
              <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                OpenShell Interactive CLI
              </h2>
            </div>
            <span className="text-xs font-mono text-[#726A5D] dark:text-[#9C9385]">
              offline-local shell
            </span>
          </div>

          <div
            data-testid="openshell-output"
            className="rounded-xl bg-[#27241F] text-[#ECE6DA] font-mono text-xs p-4 h-64 overflow-y-auto space-y-3"
          >
            {shellHistory.map((item) => (
              <div key={item.id} className="space-y-1">
                <p className="text-[#A9C69F]">
                  <span className="text-[#9C9385]">android@openshell:~$ </span>
                  {item.command}
                </p>
                {item.output && (
                  <pre
                    className={`whitespace-pre-wrap break-words leading-relaxed ${
                      item.isError ? 'text-[#E8948C]' : 'text-[#ECE6DA]'
                    }`}
                  >
                    {item.output}
                  </pre>
                )}
              </div>
            ))}
          </div>

          <form onSubmit={handleShellSubmit} className="flex gap-2">
            <label htmlFor="openshell-cli-input" className="sr-only">
              OpenShell command
            </label>
            <input
              id="openshell-cli-input"
              type="text"
              value={commandInput}
              onChange={(e) => setCommandInput(e.target.value)}
              placeholder='Type a command (e.g., noca router status, ls /sdcard/Documents)'
              className="flex-1 min-h-[44px] rounded-xl border border-[#DFD7C5] dark:border-[#3A342D] bg-[#F7F3EA] dark:bg-[#171512] px-3.5 py-2 text-xs font-mono text-[#2B2721] dark:text-[#F3EDE2] focus:outline-none focus:ring-2 focus:ring-[#526B53]"
            />
            <button
              type="submit"
              className="min-h-[44px] px-4 rounded-xl bg-[#526B53] hover:bg-[#435944] dark:bg-[#5D7A5E] dark:hover:bg-[#4D684E] text-[#FCF9F2] text-xs font-medium cursor-pointer whitespace-nowrap"
            >
              Execute
            </button>
          </form>

          <div className="flex flex-wrap gap-1.5 pt-1">
            {QUICK_CLI_COMMANDS.map((cmd) => (
              <button
                key={cmd}
                type="button"
                onClick={() => onRunShellCommand(cmd)}
                className="min-h-[34px] px-2.5 rounded-lg border border-[#E5DEC9] dark:border-[#332E28] bg-[#F7F3EA] dark:bg-[#1B1815] hover:border-[#8AA187] text-[11px] font-mono text-[#5B5449] dark:text-[#C6BEB0] cursor-pointer"
              >
                {cmd}
              </button>
            ))}
          </div>
        </section>

        {/* Sandbox Files Explorer */}
        <section className="lg:col-span-5 rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 space-y-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <FileText className="w-4 h-4 text-[#486349] dark:text-[#A7C79E]" aria-hidden="true" />
              <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2]">
                Sandbox Files ({files.length})
              </h2>
            </div>
          </div>

          {files.length === 0 ? (
            <p className="text-xs text-[#726A5D] dark:text-[#9C9385] py-6 text-center">
              No files stored in sandbox yet.
            </p>
          ) : (
            <div className="space-y-3">
              <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] max-h-48 overflow-y-auto rounded-xl border border-[#E7E0CE] dark:border-[#332E28]">
                {files.map((file) => {
                  const isSelected = selectedFile?.path === file.path;
                  return (
                    <div
                      key={file.path}
                      className={`flex items-center justify-between gap-2 px-3 py-2 ${
                        isSelected ? 'bg-[#EAEFE6] dark:bg-[#263026]' : ''
                      }`}
                    >
                      <button
                        type="button"
                        onClick={() => setSelectedFilePath(file.path)}
                        className="flex-1 text-left min-h-[36px] min-w-0 cursor-pointer"
                      >
                        <p className="text-xs font-mono text-[#2B2721] dark:text-[#F3EDE2] truncate">
                          {file.path}
                        </p>
                        <p className="text-[11px] font-mono tabular-nums text-[#726A5D] dark:text-[#9C9385]">
                          {file.sizeBytes} bytes
                        </p>
                      </button>
                      <button
                        type="button"
                        onClick={() => onDeleteSandboxFile(file.path)}
                        aria-label={`Delete sandbox file ${file.path}`}
                        className="min-h-[36px] min-w-[36px] flex items-center justify-center rounded-lg text-[#857C6E] hover:text-[#9E3F37] dark:hover:text-[#E8948C] cursor-pointer"
                      >
                        <Trash2 className="w-3.5 h-3.5" aria-hidden="true" />
                      </button>
                    </div>
                  );
                })}
              </div>

              {selectedFile && (
                <div className="space-y-1">
                  <p className="text-[11px] font-mono text-[#726A5D] dark:text-[#9C9385] truncate">
                    Preview: {selectedFile.path}
                  </p>
                  <pre className="rounded-xl bg-[#F7F3EA] dark:bg-[#171512] border border-[#E7E0CE] dark:border-[#332E28] p-3 text-[11px] font-mono text-[#2B2721] dark:text-[#E5DDD0] max-h-40 overflow-auto whitespace-pre-wrap">
                    {selectedFile.content || '(empty file)'}
                  </pre>
                </div>
              )}
            </div>
          )}
        </section>
      </div>

      {/* Row 3: OpenShell Policy Audit Log */}
      <section className="rounded-2xl border border-[#E5DEC9] dark:border-[#332E28] bg-[#FCF9F2] dark:bg-[#221F1B] p-5 sm:p-6">
        <h2 className="text-sm font-semibold text-[#2B2721] dark:text-[#F3EDE2] pb-3 border-b border-[#EDE7D7] dark:border-[#2C2722]">
          Policy Audit Log ({auditLog.length})
        </h2>
        <div className="divide-y divide-[#EDE7D7] dark:divide-[#2C2722] max-h-60 overflow-y-auto mt-1">
          {auditLog.slice(0, 15).map((entry) => (
            <div
              key={entry.id}
              className="py-2.5 flex flex-col sm:flex-row sm:items-center justify-between gap-1 text-xs"
            >
              <div className="min-w-0">
                <p className="font-medium text-[#2B2721] dark:text-[#F3EDE2]">{entry.summary}</p>
                <p className="text-[11px] text-[#726A5D] dark:text-[#9C9385]">{entry.reason}</p>
              </div>
              <div className="flex items-center gap-2 shrink-0 font-mono tabular-nums text-[11px]">
                <span
                  className={
                    entry.decision === 'blocked'
                      ? 'text-[#9E3F37] dark:text-[#E8948C] font-semibold'
                      : entry.decision === 'requires_approval'
                        ? 'text-[#8B6220] dark:text-[#E5C98E] font-semibold'
                        : 'text-[#486349] dark:text-[#A7C79E] font-semibold'
                  }
                >
                  {entry.decision}
                </span>
                <span className="text-[#A09686]">·</span>
                <span className="text-[#857C6E]">
                  {new Date(entry.timestamp).toLocaleTimeString([], {
                    hour: '2-digit',
                    minute: '2-digit',
                    second: '2-digit',
                  })}
                </span>
              </div>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
};
