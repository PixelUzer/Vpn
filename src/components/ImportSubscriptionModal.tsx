import React, { useState } from 'react';
import { X, Link2, FileCode2, Loader2 } from 'lucide-react';
import { parseSubscriptionPayload } from '../core/configParser';
import type { VpnServerConfig } from '../core/types';

interface ImportSubscriptionModalProps {
  isOpen: boolean;
  onClose: () => void;
  onImport: (servers: VpnServerConfig[], subscriptionName: string, sourceUrl: string) => void;
}

const SAMPLE_URIS = `vless://8b34e901-7c21-41f8-9a22-44118822aa01@nl-ams-edge1.example.org:443?security=reality&encryption=none&type=tcp#NL%20Амстердам%20Reality%20#1
trojan://pass9942@de-fra-edge2.example.org:443?security=tls&type=tcp#DE%20Франкфурт%20Trojan%20#2
hy2://token8831@fi-hel-edge3.example.org:2083#FI%20Хельсинки%20Hysteria2%20#3`;

export const ImportSubscriptionModal: React.FC<ImportSubscriptionModalProps> = ({
  isOpen,
  onClose,
  onImport,
}) => {
  const [mode, setMode] = useState<'paste' | 'url'>('paste');
  const [subName, setSubName] = useState('Пользовательская подписка');
  const [urlInput, setUrlInput] = useState('');
  const [rawInput, setRawInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    const name = subName.trim() || 'Новая подписка';
    const subId = `sub-${Date.now()}`;

    if (mode === 'paste') {
      if (!rawInput.trim()) {
        setError('Вставьте хотя бы одну ссылку vless://, vmess://, trojan://, ss://, hy2:// или Base64 подписку.');
        return;
      }
      const parsed = parseSubscriptionPayload(rawInput, subId, name);
      if (parsed.length === 0) {
        setError('Не удалось распознать ни одного валидного VPN-конфига. Проверьте формат URI или Base64.');
        return;
      }
      onImport(parsed, name, 'Ручной импорт');
      setRawInput('');
      onClose();
      return;
    }

    // URL mode via SSRF-protected server route
    const cleanedUrl = urlInput.trim();
    if (!cleanedUrl) {
      setError('Введите URL-адрес подписки (https://...).');
      return;
    }
    try {
      const check = new URL(cleanedUrl);
      if (check.protocol !== 'http:' && check.protocol !== 'https:') {
        setError('Ссылка должна начинаться с https:// или http://');
        return;
      }
    } catch {
      setError('Некорректный формат URL. Пример: https://sub.example.com/api/v1/client/subscribe');
      return;
    }

    setLoading(true);
    try {
      const res = await fetch('/api/subscription', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ url: cleanedUrl }),
      });
      const data = await res.json();
      if (!res.ok) {
        setError(data.error || 'Не удалось загрузить подписку с сервера.');
        return;
      }
      const parsed = parseSubscriptionPayload(data.content || '', subId, name);
      if (parsed.length === 0) {
        setError('Подписка загружена, но в ней не найдено поддерживаемых конфигов VLESS/VMess/Trojan/SS/Hysteria2.');
        return;
      }
      onImport(parsed, name, cleanedUrl);
      setUrlInput('');
      onClose();
    } catch {
      setError('Ошибка сети при обращении к серверу загрузки подписок.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/60 amoled:bg-black/80 p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="import-modal-title"
    >
      <div className="w-full max-w-xl bg-white dark:bg-slate-900 amoled:bg-[#09090b] border border-slate-200 dark:border-slate-800 amoled:border-zinc-800 rounded-xl shadow-xl overflow-hidden">
        <div className="flex items-center justify-between px-5 py-4 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900">
          <h2 id="import-modal-title" className="text-base font-semibold text-slate-900 dark:text-slate-100">
            Импорт подписки или конфигов
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label="Закрыть окно импорта"
            className="p-1.5 text-slate-500 hover:text-slate-800 dark:hover:text-slate-200 rounded-lg"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="p-5 space-y-4">
          {/* Segmented mode switcher */}
          <div className="grid grid-cols-2 gap-1 p-1 bg-slate-100 dark:bg-slate-800 rounded-lg">
            <button
              type="button"
              onClick={() => {
                setMode('paste');
                setError(null);
              }}
              className={`flex items-center justify-center gap-2 py-2 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                mode === 'paste'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-slate-100 shadow-sm'
                  : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200'
              }`}
            >
              <FileCode2 className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Вставить URI / Base64</span>
            </button>
            <button
              type="button"
              onClick={() => {
                setMode('url');
                setError(null);
              }}
              className={`flex items-center justify-center gap-2 py-2 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                mode === 'url'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-slate-100 shadow-sm'
                  : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200'
              }`}
            >
              <Link2 className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Загрузить по ссылке URL</span>
            </button>
          </div>

          <div>
            <label
              htmlFor="sub-name-input"
              className="block text-xs font-medium text-slate-700 dark:text-slate-300 mb-1.5"
            >
              Название подписки
            </label>
            <input
              id="sub-name-input"
              type="text"
              value={subName}
              onChange={(e) => setSubName(e.target.value)}
              placeholder="Например: Основная подписка 300+ узлов"
              className="w-full px-3 py-2 text-sm bg-white dark:bg-slate-950 border border-slate-300 dark:border-slate-700 rounded-lg text-slate-900 dark:text-slate-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>

          {mode === 'paste' ? (
            <div>
              <div className="flex items-center justify-between mb-1.5">
                <label
                  htmlFor="raw-config-input"
                  className="text-xs font-medium text-slate-700 dark:text-slate-300"
                >
                  Список URI (vless://, vmess://, trojan://, ss://, hy2://) или Base64
                </label>
                <button
                  type="button"
                  onClick={() => {
                    setRawInput(SAMPLE_URIS);
                    setError(null);
                  }}
                  className="text-xs font-medium text-blue-600 dark:text-blue-400 hover:underline whitespace-nowrap"
                >
                  Подставить пример
                </button>
              </div>
              <textarea
                id="raw-config-input"
                rows={6}
                value={rawInput}
                onChange={(e) => setRawInput(e.target.value)}
                placeholder="vless://uuid@host:443?security=reality#NL-Amsterdam..."
                className="w-full px-3 py-2 font-mono text-xs bg-white dark:bg-slate-950 border border-slate-300 dark:border-slate-700 rounded-lg text-slate-900 dark:text-slate-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
              />
            </div>
          ) : (
            <div>
              <label
                htmlFor="sub-url-input"
                className="block text-xs font-medium text-slate-700 dark:text-slate-300 mb-1.5"
              >
                Ссылка подписки (HTTPS)
              </label>
              <input
                id="sub-url-input"
                type="url"
                value={urlInput}
                onChange={(e) => setUrlInput(e.target.value)}
                placeholder="https://example.com/sub/your-token"
                className="w-full px-3 py-2 font-mono text-xs bg-white dark:bg-slate-950 border border-slate-300 dark:border-slate-700 rounded-lg text-slate-900 dark:text-slate-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
              />
              <p className="mt-1.5 text-xs text-slate-500 dark:text-slate-400">
                Загрузка выполняется через серверный маршрут без ограничений CORS. Локальные адреса заблокированы.
              </p>
            </div>
          )}

          {error && (
            <div
              role="alert"
              className="p-3 text-xs text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-950/50 border border-red-200 dark:border-red-900 rounded-lg"
            >
              {error}
            </div>
          )}

          <div className="flex items-center justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 rounded-lg transition-colors whitespace-nowrap"
            >
              Отмена
            </button>
            <button
              type="submit"
              disabled={loading}
              className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 disabled:opacity-60 rounded-lg transition-colors whitespace-nowrap"
            >
              {loading && <Loader2 className="w-3.5 h-3.5 animate-spin" aria-hidden="true" />}
              <span>Импортировать конфиги</span>
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
