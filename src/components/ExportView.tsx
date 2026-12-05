import React, { useMemo, useState } from 'react';
import { Copy, Check, Download, Info } from 'lucide-react';
import {
  generateAndroid16BuildSpec,
  generateSingBoxConfig,
  generateWatchdogScript,
  generateXrayRoutingConfig,
} from '../core/ruBypassEngine';
import type { DomainRule, RussianAppEntry, VpnServerConfig, WatchdogConfig } from '../core/types';

interface ExportViewProps {
  domainRules: DomainRule[];
  apps: RussianAppEntry[];
  servers: VpnServerConfig[];
  watchdogConfig: WatchdogConfig;
  autoBypassRuTlds: boolean;
}

type ExportFormat = 'android16' | 'xray' | 'singbox' | 'watchdog' | 'packages';

export const ExportView: React.FC<ExportViewProps> = ({
  domainRules,
  apps,
  servers,
  watchdogConfig,
  autoBypassRuTlds,
}) => {
  const [format, setFormat] = useState<ExportFormat>('android16');
  const [copied, setCopied] = useState(false);

  const output = useMemo(() => {
    if (format === 'android16') {
      return {
        filename: 'android16-api36-ruflow.kt',
        mime: 'text/plain',
        title: 'Сборка под Android 16 (API 36, Baklava): Gradle + Manifest + VpnService',
        description:
          'Целевая версия targetSdk = 36 / compileSdk = 36, обязательное 16 KB выравнивание нативных библиотек (libxray.so / libbox.so), разрешения FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS и Kotlin-код VpnService.Builder.addDisallowedApplication() для автообхода РФ-приложений.',
        content: generateAndroid16BuildSpec(apps, watchdogConfig),
      };
    }
    if (format === 'xray') {
      return {
        filename: 'v2raytun-ruflow-routing.json',
        mime: 'application/json',
        title: 'Правила маршрутизации для v2RayTun / Xray-core (JSON · Android 16)',
        description:
          'Импортируется в раздел маршрутизации Xray-core / v2RayTun. Включает все зоны РФ (.ru, .рф, .su, .moscow), geosite:category-ru, geoip:ru и список исключений приложений для API 36.',
        content: generateXrayRoutingConfig(domainRules, apps, autoBypassRuTlds),
      };
    }
    if (format === 'singbox') {
      return {
        filename: 'sing-box-ruflow-config.json',
        mime: 'application/json',
        title: 'Готовый конфиг Sing-box с обходом РФ и urltest-автопереключением',
        description:
          'Подходит для открытых клиентов на базе Sing-box (Android 16, Windows, macOS, Linux): нативно обходит РФ-приложения по package_name/process_name и автоматически переключает серверы.',
        content: generateSingBoxConfig(domainRules, apps, servers, watchdogConfig),
      };
    }
    if (format === 'watchdog') {
      return {
        filename: 'ruflow-watchdog.mjs',
        mime: 'text/javascript',
        title: 'Автономный Watchdog-скрипт (Node.js)',
        description:
          'Фоновый скрипт контроля доступности Telegram и Google с автопереключением конфигов и аварийным отключением туннеля при отсутствии рабочих узлов.',
        content: generateWatchdogScript(watchdogConfig),
      };
    }

    const bypassed = apps.filter((a) => a.bypassVpn);
    return {
      filename: 'v2raytun-android16-bypass-packages.txt',
      mime: 'text/plain',
      title: 'Список Android Package ID для Split Tunneling в v2RayTun (Android 16)',
      description:
        'Готовый список идентификаторов российских приложений для вставки в настройки раздельного туннелирования (исключения приложений).',
      content: bypassed.map((a) => a.packageId).join('\n'),
    };
  }, [format, domainRules, apps, servers, watchdogConfig, autoBypassRuTlds]);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(output.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // Ignore clipboard failure in restricted contexts
    }
  };

  const handleDownload = () => {
    const blob = new Blob([output.content], { type: output.mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = output.filename;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-6">
      {/* Honest Architecture Note about LXST-CODE/v2RayTun & Android 16 */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl p-5 flex items-start gap-3.5">
        <Info className="w-5 h-5 text-blue-600 dark:text-blue-400 shrink-0 mt-0.5" aria-hidden="true" />
        <div className="space-y-1.5 text-sm">
          <h2 className="font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
            Целевая сборка Android 16 (API 36) и репозиторий LXST-CODE/v2RayTun
          </h2>
          <p className="text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
            Официальный репозиторий <span className="font-mono text-xs">github.com/LXST-CODE/v2RayTun</span>{' '}
            содержит релизы и трекер задач закрытого клиента на ядрах <strong>Xray-core</strong> и{' '}
            <strong>AmneziaWG</strong>. Ниже подготовлена полная спецификация для сборки собственного клиента под{' '}
            <strong>Android 16 (API 36, 16 KB page size)</strong>, правила маршрутизации v2RayTun/Xray, конфиг
            Sing-box и автономный Watchdog-скрипт с вашими текущими настройками.
          </p>
        </div>
      </section>

      {/* Format Tabs + Code Viewer */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-black">
          <div
            role="tablist"
            aria-label="Формат экспорта конфигурации"
            className="flex flex-wrap items-center gap-1"
          >
            {[
              { id: 'android16', label: 'Android 16 (API 36)' },
              { id: 'xray', label: 'v2RayTun / Xray JSON' },
              { id: 'singbox', label: 'Sing-box Config' },
              { id: 'watchdog', label: 'Watchdog скрипт' },
              { id: 'packages', label: 'Пакеты Android (Split)' },
            ].map((tab) => (
              <button
                key={tab.id}
                type="button"
                role="tab"
                aria-selected={format === tab.id}
                onClick={() => setFormat(tab.id as ExportFormat)}
                className={`px-3 py-1.5 text-xs font-medium rounded-lg transition-colors whitespace-nowrap ${
                  format === tab.id
                    ? 'bg-white dark:bg-slate-800 amoled:bg-zinc-900 text-slate-900 dark:text-slate-100 amoled:text-white shadow-sm border border-slate-200/80 dark:border-slate-700 amoled:border-zinc-800'
                    : 'text-slate-600 dark:text-slate-400 amoled:text-zinc-400 hover:text-slate-900 dark:hover:text-slate-200 amoled:hover:text-zinc-100'
                }`}
              >
                {tab.label}
              </button>
            ))}
          </div>

          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={handleCopy}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium bg-white dark:bg-slate-900 amoled:bg-black border border-slate-200 dark:border-slate-700 amoled:border-zinc-800 text-slate-700 dark:text-slate-200 amoled:text-zinc-200 hover:bg-slate-50 dark:hover:bg-slate-800 amoled:hover:bg-zinc-900 rounded-lg transition-colors whitespace-nowrap"
            >
              {copied ? (
                <>
                  <Check className="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                  <span>Скопировано</span>
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                  <span>Копировать</span>
                </>
              )}
            </button>

            <button
              type="button"
              onClick={handleDownload}
              className="inline-flex items-center gap-1.5 px-3.5 py-1.5 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors whitespace-nowrap"
            >
              <Download className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Скачать {output.filename}</span>
            </button>
          </div>
        </div>

        <div className="p-4 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900">
          <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">{output.title}</h3>
          <p className="mt-0.5 text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400">{output.description}</p>
        </div>

        <pre
          data-testid="export-code-preview"
          className="p-4 text-xs font-mono text-slate-800 dark:text-slate-200 amoled:text-zinc-200 bg-slate-50 dark:bg-slate-950 amoled:bg-black overflow-x-auto max-h-[440px] custom-scroll leading-relaxed"
        >
          {output.content}
        </pre>
      </section>
    </div>
  );
};
