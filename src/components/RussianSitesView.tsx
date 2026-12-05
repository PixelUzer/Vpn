import React, { useMemo, useState } from 'react';
import { Globe, Plus, Trash2, ArrowRight } from 'lucide-react';
import { evaluateRoute } from '../core/ruBypassEngine';
import type { DomainRule, RussianAppEntry } from '../core/types';

interface RussianSitesViewProps {
  rules: DomainRule[];
  apps: RussianAppEntry[];
  autoBypassRuTlds: boolean;
  onToggleAutoBypassRuTlds: (enabled: boolean) => void;
  onToggleRule: (ruleId: string) => void;
  onAddRule: (rule: DomainRule) => void;
  onDeleteRule: (ruleId: string) => void;
}

const QUICK_TEST_SAMPLES = [
  'mos.ru',
  'gosuslugi.ru',
  'avito.ru',
  'vk.com',
  'президент.рф',
  'youtube.com',
  'api.telegram.org',
];

export const RussianSitesView: React.FC<RussianSitesViewProps> = ({
  rules,
  apps,
  autoBypassRuTlds,
  onToggleAutoBypassRuTlds,
  onToggleRule,
  onAddRule,
  onDeleteRule,
}) => {
  const [testInput, setTestInput] = useState('gosuslugi.ru');
  const [newPattern, setNewPattern] = useState('');
  const [newAction, setNewAction] = useState<'direct' | 'proxy'>('direct');
  const [formError, setFormError] = useState<string | null>(null);

  const routeResult = useMemo(
    () => evaluateRoute(testInput, rules, apps, autoBypassRuTlds),
    [testInput, rules, apps, autoBypassRuTlds]
  );

  const handleAddRule = (e: React.FormEvent) => {
    e.preventDefault();
    setFormError(null);
    const cleaned = newPattern.trim().toLowerCase().replace(/^https?:\/\//, '').split('/')[0];
    if (!cleaned || cleaned.length < 3 || !cleaned.includes('.')) {
      setFormError('Введите корректный домен, например sberbank.ru или custom-site.com.');
      return;
    }

    if (rules.some((r) => r.pattern.toLowerCase() === cleaned)) {
      setFormError(`Правило для «${cleaned}» уже существует в списке.`);
      return;
    }

    onAddRule({
      id: `rule-custom-${Date.now()}`,
      pattern: cleaned,
      type: 'domain',
      category: 'Пользовательские правила',
      action: newAction,
      enabled: true,
      description:
        newAction === 'direct'
          ? 'Добавлено пользователем: всегда напрямую в обход VPN'
          : 'Добавлено пользователем: принудительно через VPN',
    });
    setNewPattern('');
  };

  return (
    <div className="space-y-6">
      {/* Live Route Tester */}
      <section className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl p-5 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="max-w-2xl">
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100 amoled:text-zinc-100">
              Автообход всех российских сайтов и тестер маршрутизации
            </h2>
            <p className="mt-1 text-sm text-slate-600 dark:text-slate-400 amoled:text-zinc-400">
              Все сайты в зонах <span className="font-mono text-xs">.ru</span>,{' '}
              <span className="font-mono text-xs">.рф</span>, <span className="font-mono text-xs">.su</span>,{' '}
              <span className="font-mono text-xs">.moscow</span>, а также российские сервисы на{' '}
              <span className="font-mono text-xs">.com/.net</span> (VK, Авито CDN, Яндекс, 2ГИС) и подсети{' '}
              <span className="font-mono text-xs">geoip:ru</span> автоматически идут напрямую без VPN.
            </p>
          </div>

          <label className="inline-flex items-center gap-2.5 text-sm font-medium text-slate-800 dark:text-slate-200 amoled:text-zinc-200 cursor-pointer shrink-0">
            <input
              type="checkbox"
              checked={autoBypassRuTlds}
              onChange={(e) => onToggleAutoBypassRuTlds(e.target.checked)}
              className="w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-500"
            />
            <span>Автообход всех зон .ru / .рф / .su / .moscow</span>
          </label>
        </div>

        <div className="pt-4 border-t border-slate-200 dark:border-slate-800 amoled:border-zinc-900 space-y-3">
          <label
            htmlFor="route-tester-input"
            className="block text-xs font-semibold text-slate-700 dark:text-slate-300 amoled:text-zinc-300"
          >
            Проверить маршрут для любого сайта, URL или Android-пакета
          </label>
          <div className="flex flex-wrap gap-2">
            <div className="relative flex-1 min-w-[240px]">
              <Globe
                className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
                aria-hidden="true"
              />
              <input
                id="route-tester-input"
                type="text"
                value={testInput}
                onChange={(e) => setTestInput(e.target.value)}
                placeholder="Например: mos.ru, gosuslugi.ru, avito.ru, youtube.com..."
                className="w-full pl-9 pr-3 py-2 font-mono text-sm bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
              />
            </div>
          </div>

          {/* Quick sample buttons */}
          <div className="flex flex-wrap items-center gap-1.5">
            <span className="text-xs text-slate-500 dark:text-slate-400 mr-1">Быстрый тест:</span>
            {QUICK_TEST_SAMPLES.map((sample) => (
              <button
                key={sample}
                type="button"
                onClick={() => setTestInput(sample)}
                className={`px-2.5 py-1 text-xs font-mono rounded-md border transition-colors whitespace-nowrap ${
                  testInput === sample
                    ? 'border-blue-500 bg-blue-50 dark:bg-blue-950/50 amoled:bg-zinc-900 text-blue-700 dark:text-blue-300 amoled:text-blue-400'
                    : 'border-slate-200 dark:border-slate-800 amoled:border-zinc-900 text-slate-700 dark:text-slate-300 amoled:text-zinc-300 hover:bg-slate-50 dark:hover:bg-slate-800 amoled:hover:bg-zinc-900'
                }`}
              >
                {sample}
              </button>
            ))}
          </div>

          {/* Decision Result */}
          <div
            data-testid="route-decision-box"
            data-decision={routeResult.decision}
            className="flex flex-wrap items-center justify-between gap-3 p-4 rounded-lg border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/70 dark:bg-slate-950/60 amoled:bg-black"
          >
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2 text-sm">
                <span className="font-mono font-semibold text-slate-900 dark:text-slate-100">
                  {routeResult.normalized || '—'}
                </span>
                <ArrowRight className="w-4 h-4 text-slate-400" aria-hidden="true" />
                <span
                  className={`font-semibold ${
                    routeResult.decision === 'direct'
                      ? 'text-emerald-700 dark:text-emerald-400'
                      : 'text-blue-700 dark:text-blue-400'
                  }`}
                >
                  {routeResult.decision === 'direct'
                    ? 'Напрямую (обход VPN)'
                    : 'Через VPN-туннель'}
                </span>
              </div>
              <p className="text-xs text-slate-600 dark:text-slate-400">{routeResult.reason}</p>
            </div>

            <div className="text-xs font-mono text-slate-500 dark:text-slate-400">
              Правило: <span className="text-slate-800 dark:text-slate-200">{routeResult.matchedRule}</span>
            </div>
          </div>
        </div>
      </section>

      {/* Add Custom Rule + Rules Table */}
      <section className="space-y-4">
        <form
          onSubmit={handleAddRule}
          className="flex flex-wrap items-end gap-3 p-4 border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-[#09090b] rounded-xl"
        >
          <div className="flex-1 min-w-[220px]">
            <label
              htmlFor="custom-domain-input"
              className="block text-xs font-medium text-slate-700 dark:text-slate-300 amoled:text-zinc-300 mb-1"
            >
              Добавить свой домен
            </label>
            <input
              id="custom-domain-input"
              type="text"
              value={newPattern}
              onChange={(e) => {
                setNewPattern(e.target.value);
                setFormError(null);
              }}
              placeholder="например: lk.rosreestr.ru или openai.com"
              className="w-full px-3 py-2 font-mono text-xs bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>

          <div>
            <label
              htmlFor="custom-action-select"
              className="block text-xs font-medium text-slate-700 dark:text-slate-300 amoled:text-zinc-300 mb-1"
            >
              Действие
            </label>
            <select
              id="custom-action-select"
              value={newAction}
              onChange={(e) => setNewAction(e.target.value as 'direct' | 'proxy')}
              className="px-3 py-2 text-xs bg-slate-50 dark:bg-slate-950 amoled:bg-black border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 rounded-lg text-slate-900 dark:text-slate-100 amoled:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-blue-500"
            >
              <option value="direct">Напрямую (обход VPN)</option>
              <option value="proxy">Через VPN</option>
            </select>
          </div>

          <button
            type="submit"
            className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors whitespace-nowrap"
          >
            <Plus className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Добавить правило</span>
          </button>

          {formError && (
            <p role="alert" className="w-full text-xs text-red-600 dark:text-red-400">
              {formError}
            </p>
          )}
        </form>

        <div className="border border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-white dark:bg-slate-900 amoled:bg-black rounded-xl overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-800 amoled:border-zinc-900 bg-slate-50/80 dark:bg-slate-950/60 amoled:bg-[#09090b] text-xs font-semibold text-slate-500 dark:text-slate-400 amoled:text-zinc-500">
                  <th className="py-2.5 px-4">Шаблон / База</th>
                  <th className="py-2.5 px-4">Категория</th>
                  <th className="py-2.5 px-4">Назначение</th>
                  <th className="py-2.5 px-4 text-right">Состояние</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800/80 amoled:divide-zinc-900 text-sm">
                {rules.map((rule) => (
                  <tr
                    key={rule.id}
                    className="hover:bg-slate-50/80 dark:hover:bg-slate-800/35 transition-colors"
                  >
                    <td className="py-3 px-4 font-mono text-xs font-semibold text-slate-900 dark:text-slate-100">
                      {rule.pattern}
                    </td>
                    <td className="py-3 px-4 text-xs text-slate-600 dark:text-slate-400">
                      {rule.category}
                    </td>
                    <td className="py-3 px-4 text-xs text-slate-600 dark:text-slate-400">
                      {rule.description}
                    </td>
                    <td className="py-3 px-4">
                      <div className="flex items-center justify-end gap-2">
                        <button
                          type="button"
                          onClick={() => onToggleRule(rule.id)}
                          aria-pressed={rule.enabled}
                          className={`px-3 py-1.5 text-xs font-medium rounded-lg transition-colors whitespace-nowrap ${
                            rule.enabled
                              ? rule.action === 'direct'
                                ? 'bg-emerald-50 text-emerald-800 hover:bg-emerald-100 dark:bg-emerald-950/60 dark:text-emerald-300'
                                : 'bg-blue-50 text-blue-800 hover:bg-blue-100 dark:bg-blue-950/60 dark:text-blue-300'
                              : 'bg-slate-100 text-slate-500 hover:bg-slate-200 dark:bg-slate-800 dark:text-slate-400'
                          }`}
                        >
                          {!rule.enabled
                            ? 'Отключено'
                            : rule.action === 'direct'
                            ? 'Обход VPN'
                            : 'Через VPN'}
                        </button>
                        {rule.id.startsWith('rule-custom-') && (
                          <button
                            type="button"
                            onClick={() => onDeleteRule(rule.id)}
                            aria-label={`Удалить правило ${rule.pattern}`}
                            className="p-1.5 text-slate-400 hover:text-red-600 dark:hover:text-red-400 rounded-lg"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </div>
  );
};
