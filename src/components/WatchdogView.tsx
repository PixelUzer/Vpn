import React, { useState } from 'react';
import { Activity, AlertTriangle, RefreshCw, ShieldOff, Trash2, Loader2 } from 'lucide-react';
import type { ConnectionState, VpnServerConfig, WatchdogConfig, WatchdogEvent } from '../core/types';

interface WatchdogViewProps {
  config: WatchdogConfig;
  activeServer: VpnServerConfig | null;
  connectionState: ConnectionState;
  events: WatchdogEvent[];
  healthyServersCount: number;
  onUpdateConfig: (next: WatchdogConfig) => void;
  onSimulateNodeFailure: () => void;
  onSimulateTotalOutage: () => void;
  onRestorePool: () => void;
  onClearEvents: () => void;
  onRecordEvent: (event: Omit<WatchdogEvent, 'id' | 'timestamp'>) => void;
}

interface RealProbeStatus {
  [targetId: string]: {
    loading: boolean;
    reachable?: boolean;
    latencyMs?: number | null;
    error?: string;
  };
}

export const WatchdogView: React.FC<WatchdogViewProps> = ({
  config,
  activeServer,
  connectionState,
  events,
  healthyServersCount,
  onUpdateConfig,
  onSimulateNodeFailure,
  onSimulateTotalOutage,
  onRestorePool,
  onClearEvents,
  onRecordEvent,
}) => {
  const [probeState, setProbeState] = useState<RealProbeStatus>({});

  const runLiveProbes = async () => {
    const enabledTargets = config.targets.filter((t) => t.enabled);
    if (enabledTargets.length === 0) return;

    const loadingMap: RealProbeStatus = {};
    for (const t of enabledTargets) {
      loadingMap[t.id] = { loading: true };
    }
    setProbeState((prev) => ({ ...prev, ...loadingMap }));

    const results = await Promise.all(
      enabledTargets.map(async (target) => {
        try {
          const res = await fetch('/api/probe', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ host: target.host, port: target.port }),
          });
          const data = await res.json();
          return {
            target,
            reachable: Boolean(data.reachable),
            latencyMs: typeof data.latencyMs === 'number' ? data.latencyMs : null,
            error: data.error,
          };
        } catch {
          return {
            target,
            reachable: false,
            latencyMs: null,
            error: 'Ошибка запроса проверки',
          };
        }
      })
    );

    const nextMap: RealProbeStatus = {};
    const summaryParts: string[] = [];
    for (const r of results) {
      nextMap[r.target.id] = {
        loading: false,
        reachable: r.reachable,
        latencyMs: r.latencyMs,
        error: r.error,
      };
      summaryParts.push(
        `${r.target.name}: ${r.reachable ? `${r.latencyMs} мс` : r.error || 'недоступен'}`
      );
    }
    setProbeState((prev) => ({ ...prev, ...nextMap }));

    const allOk = results.every((r) => r.reachable);
    onRecordEvent({
      level: allOk ? 'success' : 'warning',
      message: `Ручной TCP-пинг целей — ${summaryParts.join(' · ')}`,
      serverName: activeServer?.name,
    });
  };

  const toggleTarget = (targetId: string) => {
    onUpdateConfig({
      ...config,
      targets: config.targets.map((t) =>
        t.id === targetId ? { ...t, enabled: !t.enabled } : t
      ),
    });
  };

  return (
    <div className="space-y-6">
      {/* Control Actions & Real-Time Health Check */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl p-5 space-y-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="max-w-2xl">
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
              Автопроверка работоспособности и переключение конфигов (Watchdog)
            </h2>
            <p className="mt-1 text-sm text-slate-600 dark:text-slate-400">
              Постоянно пингует контрольные серверы Telegram и Google через активный туннель. При потере ответа
              автоматически перебирает следующие конфиги подписки; если живых серверов не осталось — полностью
              отключает VPN и показывает уведомление.
            </p>
          </div>

          <label className="inline-flex items-center gap-2.5 text-sm font-medium text-slate-800 dark:text-slate-200 cursor-pointer shrink-0">
            <input
              type="checkbox"
              checked={config.enabled}
              onChange={(e) => onUpdateConfig({ ...config, enabled: e.target.checked })}
              className="w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-500"
            />
            <span>Watchdog активен</span>
          </label>
        </div>

        {/* Interactive Failover Test Buttons */}
        <div className="flex flex-wrap items-center gap-2.5 pt-4 border-t border-slate-200 dark:border-slate-800">
          <button
            type="button"
            onClick={runLiveProbes}
            className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors whitespace-nowrap"
          >
            <Activity className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Пинг Telegram и Google сейчас</span>
          </button>

          <button
            type="button"
            onClick={onSimulateNodeFailure}
            disabled={connectionState !== 'connected'}
            className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-amber-800 dark:text-amber-200 bg-amber-50 dark:bg-amber-950/50 border border-amber-200 dark:border-amber-900 hover:bg-amber-100 dark:hover:bg-amber-950/80 disabled:opacity-45 rounded-lg transition-colors whitespace-nowrap"
          >
            <RefreshCw className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Смоделировать сбой узла</span>
          </button>

          <button
            type="button"
            onClick={onSimulateTotalOutage}
            disabled={connectionState !== 'connected'}
            className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-950/50 border border-red-200 dark:border-red-900 hover:bg-red-100 dark:hover:bg-red-950/80 disabled:opacity-45 rounded-lg transition-colors whitespace-nowrap"
          >
            <ShieldOff className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Сбой всех узлов (тест отключения)</span>
          </button>

          {healthyServersCount === 0 && (
            <button
              type="button"
              onClick={onRestorePool}
              className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-emerald-800 dark:text-emerald-200 bg-emerald-50 dark:bg-emerald-950/50 border border-emerald-200 dark:border-emerald-900 hover:bg-emerald-100 rounded-lg transition-colors whitespace-nowrap"
            >
              <span>Восстановить пул серверов</span>
            </button>
          )}
        </div>

        {/* Settings Grid */}
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4 pt-4 border-t border-slate-200 dark:border-slate-800 amoled:border-zinc-900">
          <div>
            <label
              htmlFor="wd-interval"
              className="block text-xs font-medium text-slate-600 dark:text-slate-400 amoled:text-zinc-400 mb-1"
            >
              Интервал проверки (сек)
            </label>
            <input
              id="wd-interval"
              type="number"
              min={5}
              max={120}
              value={config.intervalSec}
              onChange={(e) =>
                onUpdateConfig({ ...config, intervalSec: Math.max(5, Number(e.target.value) || 15) })
              }
              className="w-full px-3 py-2 font-mono text-sm tabular-nums bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100"
            />
          </div>

          <div>
            <label
              htmlFor="wd-threshold"
              className="block text-xs font-medium text-slate-600 dark:text-slate-400 amoled:text-zinc-400 mb-1"
            >
              Порог сбоев до переключения
            </label>
            <input
              id="wd-threshold"
              type="number"
              min={1}
              max={5}
              value={config.failureThreshold}
              onChange={(e) =>
                onUpdateConfig({
                  ...config,
                  failureThreshold: Math.min(5, Math.max(1, Number(e.target.value) || 2)),
                })
              }
              className="w-full px-3 py-2 font-mono text-sm tabular-nums bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100"
            />
          </div>

          <div>
            <label
              htmlFor="wd-latency"
              className="block text-xs font-medium text-slate-600 dark:text-slate-400 amoled:text-zinc-400 mb-1"
            >
              Макс. допустимый пинг (мс)
            </label>
            <input
              id="wd-latency"
              type="number"
              min={150}
              max={3000}
              step={50}
              value={config.maxLatencyMs}
              onChange={(e) =>
                onUpdateConfig({
                  ...config,
                  maxLatencyMs: Math.max(150, Number(e.target.value) || 650),
                })
              }
              className="w-full px-3 py-2 font-mono text-sm tabular-nums bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100"
            />
          </div>

          <div>
            <label
              htmlFor="wd-strategy"
              className="block text-xs font-medium text-slate-600 dark:text-slate-400 amoled:text-zinc-400 mb-1"
            >
              Алгоритм подбора следующего узла
            </label>
            <select
              id="wd-strategy"
              value={config.strategy}
              onChange={(e) =>
                onUpdateConfig({
                  ...config,
                  strategy: e.target.value as 'lowest-ping' | 'sequential',
                })
              }
              className="w-full px-3 py-2 text-sm bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100"
            >
              <option value="lowest-ping">С минимальным пингом</option>
              <option value="sequential">По порядку в подписке</option>
            </select>
          </div>
        </div>

        {/* Fail-Safe Cutoff Options */}
        <div className="flex flex-wrap items-center gap-6 pt-2">
          <label className="inline-flex items-center gap-2 text-xs font-medium text-slate-700 dark:text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={config.autoDisconnectOnEmpty}
              onChange={(e) =>
                onUpdateConfig({ ...config, autoDisconnectOnEmpty: e.target.checked })
              }
              className="w-4 h-4 rounded border-slate-300 text-blue-600"
            />
            <span>Полностью отключать VPN, если рабочих конфигов не осталось</span>
          </label>

          <label className="inline-flex items-center gap-2 text-xs font-medium text-slate-700 dark:text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={config.notifyOnDisconnect}
              onChange={(e) =>
                onUpdateConfig({ ...config, notifyOnDisconnect: e.target.checked })
              }
              className="w-4 h-4 rounded border-slate-300 text-blue-600"
            />
            <span>Показывать уведомление об отсутствии рабочего конфига</span>
          </label>
        </div>
      </section>

      {/* Probe Targets + Live Event Log */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        {/* Targets */}
        <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl overflow-hidden">
          <div className="px-4 py-3 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-black">
            <h3 className="text-xs font-semibold text-slate-700 dark:text-slate-300 amoled:text-zinc-300">
              Контрольные серверы проверки (Health Probes)
            </h3>
          </div>
          <div className="divide-y divide-slate-100 dark:divide-slate-800/80 amoled:divide-zinc-900">
            {config.targets.map((target) => {
              const live = probeState[target.id];
              return (
                <div key={target.id} className="flex items-center justify-between gap-3 px-4 py-3.5">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                      {target.name}
                    </div>
                    <div className="font-mono text-xs text-slate-500 dark:text-slate-400 truncate">
                      {target.host}:{target.port}
                    </div>
                  </div>

                  <div className="flex items-center gap-3 shrink-0">
                    <div className="text-right font-mono text-xs tabular-nums">
                      {live?.loading ? (
                        <span className="inline-flex items-center gap-1 text-slate-500">
                          <Loader2 className="w-3 h-3 animate-spin" />
                          <span>пинг...</span>
                        </span>
                      ) : live?.reachable === true ? (
                        <span className="text-emerald-700 dark:text-emerald-400 font-semibold">
                          {live.latencyMs} мс · ОК
                        </span>
                      ) : live?.reachable === false ? (
                        <span className="text-red-700 dark:text-red-400 font-semibold">
                          Недоступен
                        </span>
                      ) : (
                        <span className="text-slate-400">Ожидает проверки</span>
                      )}
                    </div>

                    <button
                      type="button"
                      onClick={() => toggleTarget(target.id)}
                      aria-pressed={target.enabled}
                      className={`px-3 py-1.5 text-xs font-medium rounded-lg transition-colors whitespace-nowrap ${
                        target.enabled
                          ? 'bg-emerald-50 text-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-300'
                          : 'bg-slate-100 text-slate-500 dark:bg-slate-800 amoled:bg-zinc-900 dark:text-slate-400 amoled:text-zinc-500'
                      }`}
                    >
                      {target.enabled ? 'Включён' : 'Выкл.'}
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </section>

        {/* Event Log */}
        <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl overflow-hidden flex flex-col">
          <div className="flex items-center justify-between px-4 py-3 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-black">
            <h3 className="text-xs font-semibold text-slate-700 dark:text-slate-300 amoled:text-zinc-300">
              Журнал автопереключений ({events.length})
            </h3>
            {events.length > 0 && (
              <button
                type="button"
                onClick={onClearEvents}
                className="inline-flex items-center gap-1 text-xs text-slate-500 hover:text-slate-800 dark:hover:text-slate-200 whitespace-nowrap"
              >
                <Trash2 className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Очистить</span>
              </button>
            )}
          </div>

          <div
            data-testid="watchdog-event-log"
            className="divide-y divide-slate-100 dark:divide-slate-800/80 amoled:divide-zinc-900 max-h-72 overflow-y-auto custom-scroll"
          >
            {events.length === 0 ? (
              <div className="p-6 text-center text-xs text-slate-500 dark:text-slate-400">
                Событий пока нет. Подключитесь к VPN и запустите проверку или смоделируйте сбой узла.
              </div>
            ) : (
              events.map((ev) => (
                <div key={ev.id} className="px-4 py-3 text-xs space-y-0.5">
                  <div className="flex items-center justify-between gap-2">
                    <span
                      className={`font-semibold ${
                        ev.level === 'error'
                          ? 'text-red-700 dark:text-red-400'
                          : ev.level === 'warning'
                          ? 'text-amber-700 dark:text-amber-400'
                          : ev.level === 'success'
                          ? 'text-emerald-700 dark:text-emerald-400'
                          : 'text-slate-700 dark:text-slate-300'
                      }`}
                    >
                      {ev.level === 'error' && (
                        <AlertTriangle className="w-3.5 h-3.5 inline mr-1 -mt-0.5" aria-hidden="true" />
                      )}
                      {ev.serverName ? `${ev.serverName}` : 'Watchdog'}
                    </span>
                    <span className="font-mono text-slate-400 tabular-nums">{ev.timestamp}</span>
                  </div>
                  <p className="text-slate-700 dark:text-slate-300 leading-relaxed">{ev.message}</p>
                </div>
              ))
            )}
          </div>
        </section>
      </div>
    </div>
  );
};
