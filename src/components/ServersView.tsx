import React, { useMemo, useState } from 'react';
import { Power, Search, Activity, Loader2 } from 'lucide-react';
import type { ConnectionState, VpnServerConfig } from '../core/types';
import { VirtualizedServerList } from './VirtualizedServerList';

interface ServersViewProps {
  servers: VpnServerConfig[];
  activeServer: VpnServerConfig | null;
  connectionState: ConnectionState;
  isPinging: boolean;
  pingSummary: string | null;
  onToggleConnection: () => void;
  onSelectServer: (server: VpnServerConfig) => void;
  onPingAll: () => void;
}

export const ServersView: React.FC<ServersViewProps> = ({
  servers,
  activeServer,
  connectionState,
  isPinging,
  pingSummary,
  onToggleConnection,
  onSelectServer,
  onPingAll,
}) => {
  const [search, setSearch] = useState('');

  const stats = useMemo(() => {
    let healthy = 0;
    for (const s of servers) {
      if (s.status === 'healthy') healthy++;
    }
    return { total: servers.length, healthy };
  }, [servers]);

  const sortedAndFilteredServers = useMemo(() => {
    const q = search.trim().toLowerCase();
    const filtered = q
      ? servers.filter(
          (server) =>
            server.name.toLowerCase().includes(q) ||
            server.countryName.toLowerCase().includes(q) ||
            server.host.toLowerCase().includes(q) ||
            server.protocol.toLowerCase().includes(q)
        )
      : servers;

    return [...filtered].sort((a, b) => {
      const scoreA = a.status === 'failed' ? 99999 : a.latencyMs ?? 50000;
      const scoreB = b.status === 'failed' ? 99999 : b.latencyMs ?? 50000;
      return scoreA - scoreB;
    });
  }, [servers, search]);

  const isConnected = connectionState === 'connected';
  const isCutoff = connectionState === 'failed_cutoff';

  return (
    <div className="space-y-6">
      {/* Main Hero: Huge Primary VPN Power Button + Connected Server Readout */}
      <section
        aria-label="Управление подключением VPN"
        className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-2xl px-6 py-8 sm:py-10 flex flex-col items-center text-center"
      >
        <button
          type="button"
          onClick={onToggleConnection}
          data-testid="primary-vpn-toggle"
          data-connection-state={connectionState}
          aria-pressed={isConnected}
          aria-label={isConnected ? 'Отключить VPN' : 'Включить VPN'}
          className={`w-44 h-44 sm:w-48 sm:h-48 rounded-full flex flex-col items-center justify-center gap-2.5 transition-all duration-150 active:scale-[0.97] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-blue-500/60 ${
            isConnected
              ? 'bg-emerald-600 hover:bg-emerald-500 text-white ring-8 ring-emerald-500/15 amoled:ring-emerald-500/20 shadow-lg shadow-emerald-950/20'
              : isCutoff
              ? 'bg-red-600 hover:bg-red-500 text-white ring-8 ring-red-500/15 amoled:ring-red-500/20'
              : 'bg-blue-600 hover:bg-blue-500 text-white ring-8 ring-blue-500/15 amoled:ring-blue-500/20 shadow-lg shadow-blue-950/20'
          }`}
        >
          <Power className="w-14 h-14 stroke-[2.2]" aria-hidden="true" />
          <span className="text-base sm:text-lg font-bold tracking-tight whitespace-nowrap">
            {isConnected ? 'Отключить VPN' : 'Включить VPN'}
          </span>
        </button>

        {/* Connected Server Info Directly Below Button */}
        <div
          data-testid="connected-server-readout"
          className="mt-6 space-y-1 max-w-xl w-full"
        >
          <p
            className={`text-xs font-semibold ${
              isConnected
                ? 'text-emerald-700 dark:text-emerald-400'
                : isCutoff
                ? 'text-red-700 dark:text-red-400'
                : 'text-slate-500 dark:text-slate-400 amoled:text-zinc-500'
            }`}
          >
            {isConnected
              ? 'Подключён к серверу'
              : isCutoff
              ? 'Нет рабочих серверов — VPN отключён'
              : 'VPN отключён · выбранный сервер'}
          </p>

          <p className="text-xl sm:text-2xl font-bold text-slate-900 dark:text-slate-100 amoled:text-zinc-50 truncate">
            {activeServer ? activeServer.name : 'Сервер не выбран'}
          </p>

          <p className="text-xs sm:text-sm text-slate-500 dark:text-slate-400 amoled:text-zinc-400 tabular-nums">
            {activeServer ? (
              <>
                <span>{activeServer.countryName}</span>
                <span className="mx-1.5" aria-hidden="true">·</span>
                <span>{activeServer.protocol}</span>
                <span className="mx-1.5" aria-hidden="true">·</span>
                <span className="font-mono">
                  {activeServer.latencyMs !== null ? `${activeServer.latencyMs} мс` : 'таймаут'}
                </span>
              </>
            ) : (
              'Выберите сервер из списка ниже или добавьте подписку в правом верхнем углу'
            )}
          </p>
        </div>
      </section>

      {/* Focused Server Controls: Search + Ping Servers */}
      <section aria-label="Пинг и список серверов" className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="relative flex-1 min-w-[220px] max-w-md">
            <Search
              className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
              aria-hidden="true"
            />
            <input
              type="search"
              aria-label="Поиск сервера по стране, названию или протоколу"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder={`Поиск среди ${stats.total} серверов...`}
              className="w-full pl-9 pr-3 py-2 text-sm bg-white dark:bg-slate-900 amoled:bg-[#09090b] border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100 placeholder:text-slate-400 amoled:placeholder:text-zinc-600 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>

          <div className="flex flex-wrap items-center gap-3">
            <span className="text-xs text-slate-500 dark:text-slate-400 amoled:text-zinc-400 tabular-nums whitespace-nowrap">
              {pingSummary
                ? pingSummary
                : `Серверов: ${stats.total} · рабочих: ${stats.healthy}`}
            </span>

            <button
              type="button"
              onClick={onPingAll}
              disabled={isPinging}
              data-testid="ping-all-servers-btn"
              className="inline-flex items-center gap-2 px-4 py-2 text-xs sm:text-sm font-semibold bg-white dark:bg-slate-900 amoled:bg-[#09090b] border border-slate-200 dark:border-slate-700 amoled:border-zinc-800 text-slate-900 dark:text-slate-100 amoled:text-zinc-100 hover:bg-slate-50 dark:hover:bg-slate-800 amoled:hover:bg-zinc-900 disabled:opacity-60 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              {isPinging ? (
                <Loader2 className="w-4 h-4 animate-spin text-blue-500" aria-hidden="true" />
              ) : (
                <Activity className="w-4 h-4 text-blue-600 dark:text-blue-400" aria-hidden="true" />
              )}
              <span>{isPinging ? 'Пингую серверы...' : 'Пинг серверов'}</span>
            </button>
          </div>
        </div>

        {/* Virtualized 300+ Server List */}
        <VirtualizedServerList
          servers={sortedAndFilteredServers}
          activeServerId={activeServer?.id ?? null}
          isConnected={isConnected}
          onSelectServer={onSelectServer}
          onResetFilters={search ? () => setSearch('') : undefined}
        />
      </section>
    </div>
  );
};
