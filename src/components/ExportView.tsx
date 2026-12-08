import React, { useEffect, useMemo, useState } from 'react';
import { Copy, Check, Download, FolderGit2, FileCode2, Smartphone, KeyRound, Eye, EyeOff, RefreshCw } from 'lucide-react';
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

interface GeneratedKeystoreBundle {
  keystoreBase64: string;
  keystorePassword: string;
  keyAlias: string;
  keyPassword: string;
  sha256Fingerprint: string;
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
  const [keystoreBundle, setKeystoreBundle] = useState<GeneratedKeystoreBundle | null>(null);
  const [generatingKeystore, setGeneratingKeystore] = useState(false);
  const [keystoreError, setKeystoreError] = useState<string | null>(null);
  const [showKeystorePass, setShowKeystorePass] = useState(false);
  const [copiedSecretKey, setCopiedSecretKey] = useState<string | null>(null);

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

  const handleGenerateKeystore = async () => {
    setGeneratingKeystore(true);
    setKeystoreError(null);
    try {
      const res = await fetch('/api/generate-keystore', { method: 'POST' });
      const data = await res.json();
      if (!res.ok || !data?.keystoreBase64) {
        setKeystoreError(data?.error || 'Ошибка генерации ключа подписи');
        return;
      }
      setKeystoreBundle(data as GeneratedKeystoreBundle);
    } catch {
      setKeystoreError('Не удалось связаться с генератором ключа');
    } finally {
      setGeneratingKeystore(false);
    }
  };

  const handleCopySecret = async (secretName: string, secretValue: string) => {
    try {
      await navigator.clipboard.writeText(secretValue);
      setCopiedSecretKey(secretName);
      setTimeout(() => setCopiedSecretKey(null), 1800);
    } catch {
      // Ignore clipboard restriction
    }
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
              2. Добавьте постоянный ключ в GitHub Secrets
            </p>
            <p className="text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
              Сгенерируйте личный ключ ниже и один раз вставьте 4 секрета в GitHub — тогда все следующие APK будут ставиться <strong>поверх без удаления</strong>.
            </p>
          </div>
          <div className="space-y-1">
            <p className="text-xs font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
              3. Разовый релиз v2.2.0 и Artifacts
            </p>
            <p className="text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400 leading-relaxed">
              При первой сборке <span className="font-mono">v2.2.0</span> автоматически опубликуется в <strong>GitHub Releases</strong> (только один раз), а все следующие сборки будут сохраняться в <strong>Actions → Artifacts</strong>.
            </p>
          </div>
        </div>

        {/* Persistent APK Signing Key Generator for GitHub Secrets (Over-the-top updates without uninstalling) */}
        <div className="pt-3 border-t border-slate-200 dark:border-slate-800 amoled:border-zinc-900 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-start gap-2.5 max-w-2xl">
              <KeyRound className="w-4 h-4 text-emerald-600 dark:text-emerald-400 shrink-0 mt-0.5" aria-hidden="true" />
              <div className="space-y-0.5">
                <h3 className="text-xs font-bold text-slate-900 dark:text-slate-100 amoled:text-white">
                  Постоянная подпись APK (чтобы обновления всегда ставились поверх)
                </h3>
                <p className="text-xs text-slate-600 dark:text-slate-400 amoled:text-zinc-400">
                  Сгенерируйте персональный ключ PKCS12 (не хранится в коде и удаляется с сервера сразу после выдачи) и добавьте его в{' '}
                  <span className="font-mono">GitHub → Settings → Secrets and variables → Actions → New repository secret</span>.
                </p>
              </div>
            </div>

            <button
              type="button"
              onClick={handleGenerateKeystore}
              disabled={generatingKeystore}
              data-testid="generate-keystore-btn"
              className="inline-flex items-center gap-1.5 px-3.5 py-2 text-xs font-semibold text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-950/50 hover:bg-emerald-100 dark:hover:bg-emerald-900/60 border border-emerald-200 dark:border-emerald-800/70 rounded-lg transition-colors whitespace-nowrap"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${generatingKeystore ? 'animate-spin' : ''}`} aria-hidden="true" />
              <span>{keystoreBundle ? 'Сгенерировать новый ключ' : 'Сгенерировать ключ подписи'}</span>
            </button>
          </div>

          {keystoreError && (
            <p className="text-xs text-rose-600 dark:text-rose-400 font-medium">{keystoreError}</p>
          )}

          {keystoreBundle && (
            <div className="p-3.5 rounded-lg bg-slate-50 dark:bg-slate-950/70 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-xs text-slate-600 dark:text-slate-400">
                  SHA-256 отпечаток сертификата:{' '}
                  <span className="font-mono text-[11px] text-slate-900 dark:text-slate-200 break-all">
                    {keystoreBundle.sha256Fingerprint}
                  </span>
                </p>
                <button
                  type="button"
                  onClick={() => setShowKeystorePass((v) => !v)}
                  className="inline-flex items-center gap-1 text-xs text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200"
                >
                  {showKeystorePass ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                  <span>{showKeystorePass ? 'Скрыть пароль' : 'Показать пароль'}</span>
                </button>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
                {[
                  {
                    name: 'RUFLOW_KEYSTORE_BASE64',
                    value: keystoreBundle.keystoreBase64,
                    preview: `${keystoreBundle.keystoreBase64.slice(0, 28)}... (${keystoreBundle.keystoreBase64.length} симв.)`,
                  },
                  {
                    name: 'RUFLOW_KEYSTORE_PASSWORD',
                    value: keystoreBundle.keystorePassword,
                    preview: showKeystorePass ? keystoreBundle.keystorePassword : '••••••••••••••••••••••••••••••••',
                  },
                  {
                    name: 'RUFLOW_KEY_ALIAS',
                    value: keystoreBundle.keyAlias,
                    preview: keystoreBundle.keyAlias,
                  },
                  {
                    name: 'RUFLOW_KEY_PASSWORD',
                    value: keystoreBundle.keyPassword,
                    preview: showKeystorePass ? keystoreBundle.keyPassword : '••••••••••••••••••••••••••••••••',
                  },
                ].map((sec) => (
                  <div
                    key={sec.name}
                    className="flex items-center justify-between gap-2 px-3 py-2 rounded-lg bg-white dark:bg-slate-900 amoled:bg-[#09090b] border border-slate-200 dark:border-slate-800"
                  >
                    <div className="min-w-0">
                      <p className="font-mono text-xs font-semibold text-emerald-700 dark:text-emerald-400">
                        {sec.name}
                      </p>
                      <p className="font-mono text-[11px] text-slate-600 dark:text-slate-400 truncate">
                        {sec.preview}
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleCopySecret(sec.name, sec.value)}
                      className="inline-flex items-center gap-1 px-2.5 py-1 text-xs font-medium bg-slate-100 dark:bg-slate-800 hover:bg-slate-200 dark:hover:bg-slate-700 text-slate-800 dark:text-slate-200 rounded-md shrink-0 transition-colors"
                    >
                      {copiedSecretKey === sec.name ? (
                        <>
                          <Check className="w-3.5 h-3.5 text-emerald-600" />
                          <span>Скопировано</span>
                        </>
                      ) : (
                        <>
                          <Copy className="w-3.5 h-3.5" />
                          <span>Копировать</span>
                        </>
                      )}
                    </button>
                  </div>
                ))}
              </div>

              <p className="text-[11px] text-amber-700 dark:text-amber-400 leading-relaxed">
                Важно: самый первый APK, собранный после добавления этих 4 секретов, установите один раз начисто (удалив старую сборку с временной подписью). Все следующие версии будут ставиться поверх автоматически!
              </p>
            </div>
          )}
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
