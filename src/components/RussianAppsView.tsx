import React, { useMemo, useState } from 'react';
import { ScanSearch, Search, Trash2, CheckCircle2 } from 'lucide-react';
import { detectRussianAppsFromList } from '../core/ruBypassEngine';
import type { AppCategory, RussianAppEntry } from '../core/types';

interface RussianAppsViewProps {
  apps: RussianAppEntry[];
  autoDetectEnabled: boolean;
  onToggleAutoDetect: (enabled: boolean) => void;
  onToggleAppBypass: (appId: string) => void;
  onEnableAllBypass: () => void;
  onAddDetectedApps: (newApps: RussianAppEntry[]) => void;
  onRemoveApp: (appId: string) => void;
}

const SAMPLE_ADB_PACKAGES = `package:ru.tinkoff.investing
package:ru.mos.transport
package:ru.rutube.app
package:com.kaspersky.kes
package:org.telegram.messenger
package:com.google.android.youtube
package:com.instagram.android
1cv8.exe
kontur_diadoc.exe`;

const CATEGORIES: Array<'Все' | AppCategory> = [
  'Все',
  'Госуслуги и госструктуры',
  'Банки и финансы',
  'Маркетплейсы и сервисы',
  'Экосистемы и соцсети',
  'Связь и транспорт',
  'Пользовательские',
];

export const RussianAppsView: React.FC<RussianAppsViewProps> = ({
  apps,
  autoDetectEnabled,
  onToggleAutoDetect,
  onToggleAppBypass,
  onEnableAllBypass,
  onAddDetectedApps,
  onRemoveApp,
}) => {
  const [search, setSearch] = useState('');
  const [category, setCategory] = useState<'Все' | AppCategory>('Все');
  const [scanInput, setScanInput] = useState('');
  const [scanSummary, setScanSummary] = useState<{
    added: number;
    alreadyKnown: number;
    keptInVpn: string[];
  } | null>(null);
  const [scanError, setScanError] = useState<string | null>(null);

  const bypassedCount = useMemo(() => apps.filter((a) => a.bypassVpn).length, [apps]);

  const filteredApps = useMemo(() => {
    const q = search.trim().toLowerCase();
    return apps.filter((app) => {
      if (category !== 'Все' && app.category !== category) return false;
      if (!q) return true;
      return (
        app.name.toLowerCase().includes(q) ||
        app.packageId.toLowerCase().includes(q) ||
        app.desktopProcess.toLowerCase().includes(q)
      );
    });
  }, [apps, search, category]);

  const handleScanPackages = (e: React.FormEvent) => {
    e.preventDefault();
    setScanError(null);
    if (!scanInput.trim()) {
      setScanError('Вставьте список пакетов Android (adb shell pm list packages) или имён процессов (.exe).');
      return;
    }

    const result = detectRussianAppsFromList(scanInput, apps);
    if (result.detectedRuApps.length > 0) {
      onAddDetectedApps(result.detectedRuApps);
    }

    setScanSummary({
      added: result.detectedRuApps.length,
      alreadyKnown: result.alreadyKnownCount,
      keptInVpn: result.ignoredForeignApps,
    });
  };

  return (
    <div className="space-y-6">
      {/* Header Control Bar */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl p-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="max-w-2xl">
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
              Автоопределение и обход российских приложений (Android 16 · API 36)
            </h2>
            <p className="mt-1 text-sm text-slate-600 dark:text-slate-400 amoled:text-zinc-400">
              Движок распознаёт российские банки, госсервисы, маркетплейсы и локальные программы по префиксам{' '}
              <span className="font-mono text-xs text-slate-800 dark:text-slate-200">ru.*</span>, базе пакетов и
              сигнатурам брендов, автоматически добавляя их в исключения{' '}
              <span className="font-mono text-xs text-slate-800 dark:text-slate-200">VpnService.Builder.addDisallowedApplication()</span>.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3 shrink-0">
            <label className="inline-flex items-center gap-2.5 text-sm font-medium text-slate-800 dark:text-slate-200 cursor-pointer">
              <input
                type="checkbox"
                checked={autoDetectEnabled}
                onChange={(e) => onToggleAutoDetect(e.target.checked)}
                className="w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-500"
              />
              <span>Автообход новых РФ-приложений</span>
            </label>

            <button
              type="button"
              onClick={onEnableAllBypass}
              className="px-3.5 py-2 text-xs font-semibold text-slate-700 dark:text-slate-200 bg-slate-100 dark:bg-slate-800 hover:bg-slate-200 dark:hover:bg-slate-700 rounded-lg transition-colors whitespace-nowrap"
            >
              Включить обход для всех ({apps.length})
            </button>
          </div>
        </div>

        {/* Scanner Form */}
        <form onSubmit={handleScanPackages} className="mt-5 pt-5 border-t border-slate-200 dark:border-slate-800 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <label
              htmlFor="app-scanner-textarea"
              className="text-xs font-semibold text-slate-800 dark:text-slate-200"
            >
              Сканер установленных пакетов (Android <span className="font-mono">adb shell pm list packages</span> или процессы Windows/macOS)
            </label>
            <button
              type="button"
              onClick={() => {
                setScanInput(SAMPLE_ADB_PACKAGES);
                setScanError(null);
              }}
              className="text-xs font-medium text-blue-600 dark:text-blue-400 hover:underline whitespace-nowrap"
            >
              Загрузить пример списка с устройства
            </button>
          </div>

          <textarea
            id="app-scanner-textarea"
            rows={4}
            value={scanInput}
            onChange={(e) => setScanInput(e.target.value)}
            placeholder="package:ru.tinkoff.investing&#10;package:org.telegram.messenger&#10;1cv8.exe"
            className="w-full px-3 py-2 font-mono text-xs bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
          />

          <div className="flex flex-wrap items-center justify-between gap-3">
            <p className="text-xs text-slate-500 dark:text-slate-400 tabular-nums">
              Сейчас в обходе VPN: <span className="font-semibold text-emerald-700 dark:text-emerald-400">{bypassedCount}</span> из {apps.length} приложений
            </p>
            <button
              type="submit"
              className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors whitespace-nowrap"
            >
              <ScanSearch className="w-4 h-4" aria-hidden="true" />
              <span>Определить РФ-приложения и добавить в обход</span>
            </button>
          </div>

          {scanError && (
            <div
              role="alert"
              className="p-3 text-xs text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-950/50 border border-red-200 dark:border-red-900 rounded-lg"
            >
              {scanError}
            </div>
          )}

          {scanSummary && (
            <div
              role="status"
              className="p-3.5 text-xs bg-emerald-50/70 dark:bg-emerald-950/35 border border-emerald-200 dark:border-emerald-900/70 rounded-lg text-slate-800 dark:text-slate-200 space-y-1"
            >
              <div className="flex items-center gap-2 font-semibold text-emerald-800 dark:text-emerald-300">
                <CheckCircle2 className="w-4 h-4 shrink-0" aria-hidden="true" />
                <span>
                  Сканирование завершено: добавлено в обход VPN — {scanSummary.added} новых РФ-приложений
                  {scanSummary.alreadyKnown > 0 ? ` (уже в базе: ${scanSummary.alreadyKnown})` : ''}.
                </span>
              </div>
              {scanSummary.keptInVpn.length > 0 && (
                <p className="text-slate-600 dark:text-slate-400">
                  Оставлены через VPN (зарубежные):{' '}
                  <span className="font-mono">{scanSummary.keptInVpn.join(', ')}</span>
                </p>
              )}
            </div>
          )}
        </form>
      </section>

      {/* Filter & Apps Table */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="relative flex-1 min-w-[220px] max-w-sm">
            <Search
              className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
              aria-hidden="true"
            />
            <input
              type="search"
              aria-label="Поиск приложения по названию или package ID"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Поиск: Сбер, Госуслуги, ru.mos..."
              className="w-full pl-9 pr-3 py-2 text-sm bg-white dark:bg-slate-900 amoled:bg-[#09090b] border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>

          <div
            role="group"
            aria-label="Категории приложений"
            className="flex flex-wrap items-center gap-1 p-1 bg-slate-100 dark:bg-slate-900 amoled:bg-[#09090b] border border-slate-200/80 dark:border-slate-800 amoled:border-zinc-900 rounded-lg"
          >
            {CATEGORIES.map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setCategory(cat)}
                className={`px-2.5 py-1 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                  category === cat
                    ? 'bg-white dark:bg-slate-800 amoled:bg-zinc-800 text-slate-900 dark:text-slate-100 amoled:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 amoled:text-zinc-400 hover:text-slate-900 dark:hover:text-slate-200 amoled:hover:text-zinc-100'
                }`}
              >
                {cat}
              </button>
            ))}
          </div>
        </div>

        <div className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-black rounded-xl overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-[#09090b] text-xs font-semibold text-slate-500 dark:text-slate-400 amoled:text-zinc-500">
                  <th className="py-2.5 px-4">Приложение</th>
                  <th className="py-2.5 px-4">Android Package ID</th>
                  <th className="py-2.5 px-4">Процесс ПК</th>
                  <th className="py-2.5 px-4">Основание определения</th>
                  <th className="py-2.5 px-4 text-right">Маршрут</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80 amoled:divide-zinc-900 text-sm">
                {filteredApps.map((app) => (
                  <tr
                    key={app.id}
                    className="hover:bg-slate-50/80 dark:hover:bg-slate-800/35 transition-colors"
                  >
                    <td className="py-3 px-4">
                      <div className="font-semibold text-slate-900 dark:text-slate-100">{app.name}</div>
                      <div className="text-xs text-slate-500 dark:text-slate-400">{app.category}</div>
                    </td>
                    <td className="py-3 px-4 font-mono text-xs text-slate-700 dark:text-slate-300">
                      {app.packageId}
                    </td>
                    <td className="py-3 px-4 font-mono text-xs text-slate-600 dark:text-slate-400">
                      {app.desktopProcess}
                    </td>
                    <td className="py-3 px-4 text-xs text-slate-600 dark:text-slate-400">
                      {app.detectionReason}
                    </td>
                    <td className="py-3 px-4">
                      <div className="flex items-center justify-end gap-2">
                        <button
                          type="button"
                          onClick={() => onToggleAppBypass(app.id)}
                          aria-pressed={app.bypassVpn}
                          aria-label={`Переключить обход VPN для ${app.name}`}
                          className={`px-3 py-1.5 text-xs font-medium rounded-lg transition-colors whitespace-nowrap ${
                            app.bypassVpn
                              ? 'bg-emerald-50 text-emerald-800 hover:bg-emerald-100 dark:bg-emerald-950/60 dark:text-emerald-300'
                              : 'bg-blue-50 text-blue-800 hover:bg-blue-100 dark:bg-blue-950/60 dark:text-blue-300'
                          }`}
                        >
                          {app.bypassVpn ? 'В обход VPN' : 'Через VPN'}
                        </button>
                        {app.id.startsWith('app-auto-') && (
                          <button
                            type="button"
                            onClick={() => onRemoveApp(app.id)}
                            aria-label={`Удалить ${app.name}`}
                            className="p-1.5 text-slate-400 hover:text-red-600 dark:hover:text-red-400 rounded-lg"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
                {filteredApps.length === 0 && (
                  <tr>
                    <td colSpan={5} className="py-8 text-center text-sm text-slate-500 dark:text-slate-400">
                      Приложения по заданному фильтру не найдены.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </div>
  );
};
