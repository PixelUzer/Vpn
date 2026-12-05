import React, { useMemo, useRef, useState } from 'react';
import { Check, PlugZap } from 'lucide-react';
import type { VpnServerConfig } from '../core/types';

interface VirtualizedServerListProps {
  servers: VpnServerConfig[];
  activeServerId: string | null;
  isConnected: boolean;
  onSelectServer: (server: VpnServerConfig) => void;
  onResetFilters?: () => void;
}

const ROW_HEIGHT = 52;
const VIEWPORT_HEIGHT = 468; // 9 visible rows
const OVERSCAN = 5;

function statusLabel(status: VpnServerConfig['status']): { text: string; className: string } {
  switch (status) {
    case 'healthy':
      return { text: 'Рабочий', className: 'text-emerald-700 dark:text-emerald-400' };
    case 'degraded':
      return { text: 'Высокий пинг', className: 'text-amber-700 dark:text-amber-400' };
    case 'failed':
      return { text: 'Сбой', className: 'text-red-700 dark:text-red-400' };
    default:
      return { text: 'Не проверен', className: 'text-slate-500 dark:text-slate-400' };
  }
}

export const VirtualizedServerList: React.FC<VirtualizedServerListProps> = ({
  servers,
  activeServerId,
  isConnected,
  onSelectServer,
  onResetFilters,
}) => {
  const containerRef = useRef<HTMLDivElement>(null);
  const [scrollTop, setScrollTop] = useState(0);

  const totalHeight = servers.length * ROW_HEIGHT;

  const { startIndex, endIndex, visibleServers } = useMemo(() => {
    const start = Math.max(0, Math.floor(scrollTop / ROW_HEIGHT) - OVERSCAN);
    const visibleCount = Math.ceil(VIEWPORT_HEIGHT / ROW_HEIGHT) + OVERSCAN * 2;
    const end = Math.min(servers.length, start + visibleCount);
    return {
      startIndex: start,
      endIndex: end,
      visibleServers: servers.slice(start, end),
    };
  }, [scrollTop, servers]);

  const handleScroll = (e: React.UIEvent<HTMLDivElement>) => {
    setScrollTop(e.currentTarget.scrollTop);
  };

  if (servers.length === 0) {
    return (
      <div className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl p-10 text-center">
        <p className="text-base font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
          По выбранным фильтрам конфиги не найдены
        </p>
        <p className="mt-1.5 text-sm text-slate-600 dark:text-slate-400 amoled:text-zinc-400">
          Попробуйте очистить поисковый запрос или сбросить фильтр протокола и статуса.
        </p>
        {onResetFilters && (
          <button
            type="button"
            onClick={onResetFilters}
            className="mt-4 px-4 py-2 text-sm font-medium text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors whitespace-nowrap"
          >
            Сбросить фильтры
          </button>
        )}
      </div>
    );
  }

  return (
    <div className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-black rounded-xl overflow-hidden">
      {/* Table Header */}
      <div className="hidden md:grid md:grid-cols-[minmax(190px,2fr)_minmax(150px,1.2fr)_minmax(170px,1.4fr)_130px_92px_105px_124px] items-center gap-3 px-4 py-2.5 text-xs font-semibold text-slate-500 dark:text-slate-400 amoled:text-zinc-500 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-[#09090b]">
        <span>Узел и страна</span>
        <span>Протокол</span>
        <span>Адрес сервера</span>
        <span>TG / Google</span>
        <span className="text-right">Задержка</span>
        <span>Состояние</span>
        <span className="text-right">Действие</span>
      </div>

      {/* Virtualized Scroll Viewport */}
      <div
        ref={containerRef}
        onScroll={handleScroll}
        data-testid="virtual-server-list"
        data-total-rows={servers.length}
        data-rendered-rows={visibleServers.length}
        style={{ height: Math.min(VIEWPORT_HEIGHT, Math.max(ROW_HEIGHT * 2, totalHeight)) }}
        className="overflow-y-auto custom-scroll relative"
      >
        <div style={{ height: totalHeight, position: 'relative' }}>
          {visibleServers.map((server, idx) => {
            const actualIndex = startIndex + idx;
            const top = actualIndex * ROW_HEIGHT;
            const isSelected = server.id === activeServerId;
            const isActiveConnected = isSelected && isConnected;
            const status = statusLabel(server.status);

            const tgText =
              server.telegramOk === null ? '—' : server.telegramOk ? 'TG ОК' : 'TG сбой';
            const ggText =
              server.googleOk === null ? '—' : server.googleOk ? 'Google ОК' : 'Google сбой';

            return (
              <div
                key={server.id}
                style={{
                  position: 'absolute',
                  top,
                  left: 0,
                  right: 0,
                  height: ROW_HEIGHT,
                }}
                className={`grid grid-cols-[1fr_auto] md:grid-cols-[minmax(190px,2fr)_minmax(150px,1.2fr)_minmax(170px,1.4fr)_130px_92px_105px_124px] items-center gap-3 px-4 border-b border-slate-100 dark:border-slate-800/80 amoled:border-zinc-900 transition-colors ${
                  isSelected
                    ? 'bg-blue-50/70 dark:bg-blue-950/35 amoled:bg-zinc-950'
                    : 'hover:bg-slate-50 dark:hover:bg-slate-800/40 amoled:hover:bg-zinc-950/80'
                }`}
              >
                {/* Node Name & Country */}
                <div className="min-w-0">
                  <div className="flex items-center gap-2 min-w-0">
                    <span className="text-sm font-semibold text-slate-900 dark:text-slate-100 truncate">
                      {server.name}
                    </span>
                  </div>
                  <div className="text-xs text-slate-500 dark:text-slate-400 truncate">
                    {server.countryName}
                    <span className="md:hidden">
                      {' '}· {server.protocol} · {server.latencyMs !== null ? `${server.latencyMs} мс` : 'таймаут'}
                    </span>
                  </div>
                </div>

                {/* Protocol */}
                <div className="hidden md:block min-w-0 text-xs text-slate-700 dark:text-slate-300 truncate">
                  <span className="font-semibold text-slate-900 dark:text-slate-100">{server.protocol}</span>
                  <span className="text-slate-400 mx-1" aria-hidden="true">·</span>
                  <span className="text-slate-500 dark:text-slate-400">{server.transport}</span>
                </div>

                {/* Host:Port */}
                <div className="hidden md:block min-w-0 font-mono text-xs text-slate-600 dark:text-slate-400 truncate tabular-nums">
                  {server.host}:{server.port}
                </div>

                {/* Telegram / Google probe */}
                <div className="hidden md:flex items-center gap-1.5 text-xs tabular-nums whitespace-nowrap">
                  <span
                    className={
                      server.telegramOk === false
                        ? 'text-red-600 dark:text-red-400 font-medium'
                        : server.telegramOk === true
                        ? 'text-slate-700 dark:text-slate-300'
                        : 'text-slate-400'
                    }
                  >
                    {tgText}
                  </span>
                  <span className="text-slate-300 dark:text-slate-700" aria-hidden="true">/</span>
                  <span
                    className={
                      server.googleOk === false
                        ? 'text-red-600 dark:text-red-400 font-medium'
                        : server.googleOk === true
                        ? 'text-slate-700 dark:text-slate-300'
                        : 'text-slate-400'
                    }
                  >
                    {ggText}
                  </span>
                </div>

                {/* Latency */}
                <div className="hidden md:block text-right font-mono text-xs font-medium tabular-nums text-slate-800 dark:text-slate-200">
                  {server.latencyMs !== null ? `${server.latencyMs} мс` : '—'}
                </div>

                {/* Status */}
                <div className={`hidden md:block text-xs font-medium whitespace-nowrap ${status.className}`}>
                  {status.text}
                </div>

                {/* Action */}
                <div className="flex justify-end">
                  <button
                    type="button"
                    onClick={() => onSelectServer(server)}
                    aria-label={isActiveConnected ? `Активный сервер ${server.name}` : `Подключиться к ${server.name}`}
                    className={`inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-lg transition-colors whitespace-nowrap shrink-0 ${
                      isActiveConnected
                        ? 'bg-emerald-600 text-white hover:bg-emerald-700'
                        : isSelected
                        ? 'bg-blue-600 text-white hover:bg-blue-700'
                        : 'bg-slate-100 text-slate-800 hover:bg-slate-200 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700 amoled:bg-zinc-900 amoled:text-zinc-200 amoled:hover:bg-zinc-800'
                    }`}
                  >
                    {isActiveConnected ? (
                      <>
                        <Check className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Активен</span>
                      </>
                    ) : (
                      <>
                        <PlugZap className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Выбрать</span>
                      </>
                    )}
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {/* Footer note showing real virtualization efficiency */}
      <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5 text-xs text-slate-500 dark:text-slate-400 amoled:text-zinc-500 border-t border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/70 dark:bg-slate-950/50 amoled:bg-[#09090b] tabular-nums">
        <span>
          Показаны строки {startIndex + 1}–{Math.min(endIndex, servers.length)} из {servers.length}
        </span>
        <span>
          Виртуализация DOM: отрисовано {visibleServers.length} узлов вместо {servers.length}
        </span>
      </div>
    </div>
  );
};
