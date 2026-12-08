import React, { useEffect, useMemo, useState } from 'react';
import { Copy, Check, Download, FolderGit2, FileCode2, Smartphone } from 'lucide-react';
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

interface AndroidProjectFile {
  path: string;
  size: number;
  content: string;
}

type ExportFormat = 'github-apk' | 'xray' | 'singbox' | 'watchdog' | 'packages';

export const ExportView: React.FC<ExportViewProps> = ({
  domainRules,
  apps,
  servers,
  watchdogConfig,
  autoBypassRuTlds,
}) => {
  const [format, setFormat] = useState<ExportFormat>('github-apk');
  const [copied, setCopied] = useState(false);
  const [projectFiles, setProjectFiles] = useState<AndroidProjectFile[]>([]);
  const [selectedFilePath, setSelectedFilePath] = useState<string>('.github/workflows/build-android-apk.yml');
  const [loadingFiles, setLoadingFiles] = useState(false);

  useEffect(() => {
    let active = true;
    setLoadingFiles(true);
    fetch('/api/android-project/files')
      .then((res) => (res.ok ? res.json() : null))
      .then((data) => {
        if (!active || !data?.files) return;
        setProjectFiles(data.files as AndroidProjectFile[]);
        if (data.files.length > 0) {
          const workflowFile = data.files.find((f: AndroidProjectFile) =>
            f.path.includes('build-android-apk.yml')
          );
          setSelectedFilePath(workflowFile ? workflowFile.path : data.files[0].path);
        }
      })
      .catch(() => {
        // Fallback handled cleanly
      })
      .finally(() => {
        if (active) setLoadingFiles(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const selectedProjectFile = useMemo(
    () => projectFiles.find((f) => f.path === selectedFilePath) ?? projectFiles[0] ?? null,
    [projectFiles, selectedFilePath]
  );

  const output = useMemo(() => {
    if (format === 'github-apk') {
      const content =
        selectedProjectFile?.content ?? generateAndroid16BuildSpec(apps, watchdogConfig);
      const filename = selectedProjectFile
        ? selectedProjectFile.path.split('/').pop() || 'build-android-apk.yml'
        : 'android16-api36-ruflow.kt';
      return {
        filename,
        mime: 'text/plain',
        title: selectedProjectFile
          ? selectedProjectFile.path
          : 'Нативный Android 16 проект (Kotlin + Jetpack Compose)',
        description:
          'Реальные файлы нативного Android 16 (API 36) проекта из папки android-app/ и workflow автоматической сборки APK .github/workflows/build-android-apk.yml.',
        content,
      };
    }
    if (format === 'xray') {
      return {
        filename: 'v2raytun-ruflow-routing.json',
        mime: 'application/json',
        title: 'Правила маршрутизации для v2RayTun / Xray-core (JSON · Android 16)',
        description:
          'Включает все зоны РФ (.ru, .рф, .su, .moscow), geosite:category-ru, geoip:ru и список исключений приложений для API 36.',
        content: generateXrayRoutingConfig(domainRules, apps, autoBypassRuTlds),
      };
    }
    if (format === 'singbox') {
      return {
        filename: 'sing-box-ruflow-config.json',
        mime: 'application/json',
        title: 'Готовый конфиг Sing-box с обходом РФ и urltest-автопереключением',
        description:
          'Нативно обходит РФ-приложения по package_name и автоматически переключает серверы.',
        content: generateSingBoxConfig(domainRules, apps, servers, watchdogConfig),
      };
    }
    if (format === 'watchdog') {
      return {
        filename: 'ruflow-watchdog.mjs',
        mime: 'text/javascript',
        title: 'Автономный Watchdog-скрипт (Node.js)',
        description:
          'Фоновый скрипт контроля доступности Telegram и Google с автопереключением и аварийным отключением.',
        content: generateWatchdogScript(watchdogConfig),
      };
    }

    const bypassed = apps.filter((a) => a.bypassVpn);
    return {
      filename: 'v2raytun-android16-bypass-packages.txt',
      mime: 'text/plain',
      title: 'Список Android Package ID для Split Tunneling (Android 16)',
      description:
        'Готовый список идентификаторов российских приложений для раздельного туннелирования.',
      content: bypassed.map((a) => a.packageId).join('\n'),
    };
  }, [format, selectedProjectFile, domainRules, apps, servers, watchdogConfig, autoBypassRuTlds]);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(output.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // Ignore clipboard error in restricted iframes
    }
  };

  const handleDownloadFile = () => {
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
      {/* Native Android 16 (2dust/v2rayNG) + GitHub Actions APK Build Banner */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="flex items-start gap-3.5 max-w-3xl">
            <Smartphone className="w-5 h-5 text-emerald-600 dark:text-emerald-400 shrink-0 mt-0.5" aria-hidden="true" />
            <div className="space-y-1.5">
              <h2 className="text-base font-bold text-slate-900 dark:text-slate-100 amoled:text-white">
                экстремистов.net — Android 16 (API 36) · Material 3 · True Dark AMOLED + Логирование ошибок
              </h2>
              <p className="text-sm text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
                Нативное Android-приложение на базе <strong>2dust/v2rayNG</strong> и ядра{' '}
                <span className="font-mono text-xs text-slate-800 dark:text-slate-200 amoled:text-zinc-200">libv2ray.aar</span>{' '}
                (<strong>AndroidLibXrayLite</strong>) с автозагрузкой{' '}
                <span className="font-mono text-xs text-slate-800 dark:text-slate-200 amoled:text-zinc-200">geoip.dat / geosite.dat</span>,
                кнопками <strong>«Выключить»</strong> и <strong>«Откл. на 15 мин»</strong> в уведомлении, обходом РФ + Android Auto и логгером{' '}
                <span className="font-mono text-xs text-slate-800 dark:text-slate-200 amoled:text-zinc-200">DiagnosticLogger.kt</span>.
                GitHub Actions автоматически собирает подписанный{' '}
                <span className="font-mono text-xs text-emerald-700 dark:text-emerald-400">
                  ekstremistov-net-android16.apk
                </span>
                .
              </p>
            </div>
          </div>

          <a
            href="/api/android-project.zip"
            download="ekstremistov-net-android16-github.zip"
            data-testid="download-android-zip-btn"
            className="inline-flex items-center gap-2 px-4 py-2.5 text-sm font-semibold text-white bg-emerald-600 hover:bg-emerald-700 rounded-lg transition-colors whitespace-nowrap shrink-0"
          >
            <Download className="w-4 h-4" aria-hidden="true" />
            <span>Скачать Android-проект (.zip)</span>
          </a>
        </div>

        {/* Concise 3-step GitHub APK workflow */}
        <div className="grid grid-cols-1 md:grid-cols-3 gap-3 pt-3 border-t border-slate-200 dark:border-slate-800 amoled:border-zinc-900">
          <div className="space-y-1">
            <p className="text-xs font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
              1. Выгрузите проект на GitHub
            </p>
            <p className="text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
              Сохраните этот репозиторий в GitHub или загрузите ZIP — исходники в{' '}
              <span className="font-mono">android-app/</span>, сборка в <span className="font-mono">.github/workflows/</span>.
            </p>
          </div>
          <div className="space-y-1">
            <p className="text-xs font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
              2. Actions подтянет libv2ray.aar и соберёт APK
            </p>
            <p className="text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
              Скачиваются <span className="font-mono">libv2ray.aar</span>, <span className="font-mono">geoip.dat</span>,{' '}
              <span className="font-mono">geosite.dat</span> и Android 16 SDK (API 36), после чего собирается подписанный APK.
            </p>
          </div>
          <div className="space-y-1">
            <p className="text-xs font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
              3. Скачайте Release APK из Artifacts
            </p>
            <p className="text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
              Заберите <span className="font-mono">ekstremistov-net-android16.apk</span> из <strong>Actions → Artifacts</strong> (автопубликация релизов отключена). Если выложите APK в <strong>Releases</strong> вручную, кнопка <strong>«Проверить обновления»</strong> в Настройках скачает и установит его сама.
            </p>
          </div>
        </div>
      </section>

      {/* Format Tabs + Code / Android Project File Explorer */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-black">
          <div
            role="tablist"
            aria-label="Формат экспорта и исходники Android"
            className="flex flex-wrap items-center gap-1"
          >
            {[
              { id: 'github-apk', label: `Android 16 + GitHub (${projectFiles.length || 25})` },
              { id: 'xray', label: 'v2RayTun / Xray JSON' },
              { id: 'singbox', label: 'Sing-box Config' },
              { id: 'watchdog', label: 'Watchdog скрипт' },
              { id: 'packages', label: 'Пакеты РФ (Split)' },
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

          <div className="flex flex-wrap items-center gap-2">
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
              onClick={handleDownloadFile}
              className="inline-flex items-center gap-1.5 px-3.5 py-1.5 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors whitespace-nowrap"
            >
              <Download className="w-3.5 h-3.5" aria-hidden="true" />
              <span className="sm:hidden">Скачать файл</span>
              <span className="hidden sm:inline">Скачать {output.filename}</span>
            </button>
          </div>
        </div>

        {format === 'github-apk' ? (
          <div className="grid grid-cols-1 lg:grid-cols-12 min-h-[460px]">
            {/* File Tree Sidebar */}
            <aside
              aria-label="Файлы Android 16 проекта"
              className="lg:col-span-4 border-b lg:border-b-0 lg:border-r border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/50 dark:bg-slate-950/40 amoled:bg-black max-h-[300px] lg:max-h-[520px] overflow-y-auto custom-scroll"
            >
              <div className="px-3 py-2.5 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 flex items-center gap-2 text-xs font-semibold text-slate-700 dark:text-slate-300 amoled:text-zinc-300">
                <FolderGit2 className="w-4 h-4 text-blue-600 dark:text-blue-400 shrink-0" aria-hidden="true" />
                <span>Файлы репозитория ({projectFiles.length})</span>
              </div>
              {loadingFiles ? (
                <p className="p-4 text-xs text-slate-500">Загрузка исходников Android...</p>
              ) : (
                <ul className="divide-y divide-slate-200/60 dark:divide-slate-800/60 amoled:divide-zinc-900">
                  {projectFiles.map((file) => {
                    const active = file.path === selectedFilePath;
                    const shortLabel = file.path
                      .replace(/^android-app\/app\/src\/main\/java\/ru\/ruflow\/v2raytun\//, 'kotlin/')
                      .replace(/^android-app\/app\/src\/main\//, 'android-app/.../main/');
                    return (
                      <li key={file.path}>
                        <button
                          type="button"
                          onClick={() => setSelectedFilePath(file.path)}
                          className={`w-full text-left px-3 py-2 flex items-center justify-between gap-2 text-xs font-mono transition-colors ${
                            active
                              ? 'bg-blue-50 dark:bg-blue-950/60 amoled:bg-zinc-900 text-blue-700 dark:text-blue-300 amoled:text-blue-400 font-semibold'
                              : 'text-slate-700 dark:text-slate-300 amoled:text-zinc-400 hover:bg-slate-100 dark:hover:bg-slate-800/50 amoled:hover:bg-zinc-950'
                          }`}
                        >
                          <span className="flex items-center gap-2 min-w-0">
                            <FileCode2 className="w-3.5 h-3.5 shrink-0 opacity-70" aria-hidden="true" />
                            <span className="truncate">{shortLabel}</span>
                          </span>
                          <span className="text-[11px] opacity-60 shrink-0 tabular-nums">
                            {Math.max(1, Math.round(file.size / 1024))} КБ
                          </span>
                        </button>
                      </li>
                    );
                  })}
                </ul>
              )}
            </aside>

            {/* File Content Viewer */}
            <div className="lg:col-span-8 flex flex-col min-w-0">
              <div className="px-4 py-2.5 border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 flex items-center justify-between gap-2">
                <span className="text-xs font-mono font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100 truncate">
                  {output.title}
                </span>
                <span className="text-[11px] font-mono text-slate-500 dark:text-slate-400 amoled:text-zinc-500 whitespace-nowrap shrink-0">
                  API 36 · Gradle 8.11.1 · Kotlin 2.1
                </span>
              </div>
              <pre
                data-testid="export-code-preview"
                className="flex-1 p-4 text-xs font-mono text-slate-800 dark:text-slate-200 amoled:text-zinc-200 bg-slate-50 dark:bg-slate-950 amoled:bg-black overflow-x-auto max-h-[470px] custom-scroll leading-relaxed"
              >
                {output.content}
              </pre>
            </div>
          </div>
        ) : (
          <>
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
          </>
        )}
      </section>
    </div>
  );
};
