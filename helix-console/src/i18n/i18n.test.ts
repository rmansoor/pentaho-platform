/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { IntlMessageFormat } from 'intl-messageformat';
import { applyLanguage, currentLanguage, currentLocale, isPseudo, languageOf, loadTexts, pseudo, t, type Catalog } from '.';
import { en as firstEn } from './en';
import { admin as adminEn } from './en/admin';
import { datasets as datasetsEn } from './en/datasets';
import { de as firstDe } from './de';
import { admin as adminDe } from './de/admin';
import { datasets as datasetsDe } from './de/datasets';
import { applyChildren as applyChildrenEn } from './en/apply-children';
import { applyChildren as applyChildrenDe } from './de/apply-children';
import { runs as runsEn } from './en/runs';
import { runs as runsDe } from './de/runs';
import { fileDialogs as fileDialogsEn } from './en/file-dialogs';
import { fileDialogs as fileDialogsDe } from './de/file-dialogs';
import { schedules as schedulesEn } from './en/schedules';
import { schedules as schedulesDe } from './de/schedules';
import { es as firstEs } from './es';
import { admin as adminEs } from './es/admin';
import { datasets as datasetsEs } from './es/datasets';
import { applyChildren as applyChildrenEs } from './es/apply-children';
import { fileDialogs as fileDialogsEs } from './es/file-dialogs';
import { schedules as schedulesEs } from './es/schedules';
import { fr as firstFr } from './fr';
import { admin as adminFr } from './fr/admin';
import { datasets as datasetsFr } from './fr/datasets';
import { applyChildren as applyChildrenFr } from './fr/apply-children';
import { fileDialogs as fileDialogsFr } from './fr/file-dialogs';
import { schedules as schedulesFr } from './fr/schedules';
import { zhCN as firstZh } from './zh-CN';
import { admin as adminZh } from './zh-CN/admin';
import { datasets as datasetsZh } from './zh-CN/datasets';
import { applyChildren as applyChildrenZh } from './zh-CN/apply-children';
import { fileDialogs as fileDialogsZh } from './zh-CN/file-dialogs';
import { schedules as schedulesZh } from './zh-CN/schedules';
import { runs as runsEs } from './es/runs';
import { runs as runsFr } from './fr/runs';
import { runs as runsZh } from './zh-CN/runs';
import { filesMore as filesMoreEn } from './en/files-more';
import { filesMore as filesMoreDe } from './de/files-more';
import { filesMore as filesMoreEs } from './es/files-more';
import { filesMore as filesMoreFr } from './fr/files-more';
import { filesMore as filesMoreZh } from './zh-CN/files-more';
import { datasources as datasourcesEn } from './en/datasources';
import { datasources as datasourcesDe } from './de/datasources';
import { datasources as datasourcesEs } from './es/datasources';
import { datasources as datasourcesFr } from './fr/datasources';
import { datasources as datasourcesZh } from './zh-CN/datasources';
import { branding as brandingEn } from './en/branding';
import { branding as brandingDe } from './de/branding';
import { branding as brandingEs } from './es/branding';
import { branding as brandingFr } from './fr/branding';
import { branding as brandingZh } from './zh-CN/branding';

/** The whole catalogs: the first download and the areas' texts. */
const en: Catalog = { ...firstEn, files: { ...firstEn.files, ...filesMoreEn }, admin: { ...firstEn.admin, ...adminEn }, datasets: datasetsEn, applyChildren: applyChildrenEn, runs: runsEn, fileDialogs: fileDialogsEn, schedules: schedulesEn, datasources: datasourcesEn, branding: brandingEn };
const de: Catalog = { ...firstDe, files: { ...firstDe.files, ...filesMoreDe }, admin: { ...firstDe.admin, ...adminDe }, datasets: datasetsDe, applyChildren: applyChildrenDe, runs: runsDe, fileDialogs: fileDialogsDe, schedules: schedulesDe, datasources: datasourcesDe, branding: brandingDe };
const es: Catalog = { ...firstEs, files: { ...firstEs.files, ...filesMoreEs }, admin: { ...firstEs.admin, ...adminEs }, datasets: datasetsEs, applyChildren: applyChildrenEs, runs: runsEs, fileDialogs: fileDialogsEs, schedules: schedulesEs, datasources: datasourcesEs, branding: brandingEs };
const fr: Catalog = { ...firstFr, files: { ...firstFr.files, ...filesMoreFr }, admin: { ...firstFr.admin, ...adminFr }, datasets: datasetsFr, applyChildren: applyChildrenFr, runs: runsFr, fileDialogs: fileDialogsFr, schedules: schedulesFr, datasources: datasourcesFr, branding: brandingFr };
const zh: Catalog = { ...firstZh, files: { ...firstZh.files, ...filesMoreZh }, admin: { ...firstZh.admin, ...adminZh }, datasets: datasetsZh, applyChildren: applyChildrenZh, runs: runsZh, fileDialogs: fileDialogsZh, schedules: schedulesZh, datasources: datasourcesZh, branding: brandingZh };
/** Every translation, by language (CWBA-54). */
const TRANSLATIONS: [string, Catalog][] = [['de', de], ['es', es], ['fr', fr], ['zh-CN', zh]];

type Ast = ReturnType<IntlMessageFormat['getAst']>;

/** Every message as [key, text]. */
function flatten(node: Catalog | Record<string, unknown>, prefix = ''): [string, string][] {
  return Object.entries(node).flatMap(([k, v]) =>
    typeof v === 'string' ? [[`${prefix}${k}`, v] as [string, string]] : flatten(v as Record<string, unknown>, `${prefix}${k}.`),
  );
}

/** The argument names a message uses, including inside plural and select branches. */
function argumentsOf(ast: Ast, into = new Set<string>()): Set<string> {
  for (const el of ast) {
    if ('value' in el && typeof el.value === 'string' && el.type !== 0 /* literal */) into.add(el.value);
    if ('options' in el) for (const option of Object.values(el.options)) argumentsOf(option.value, into);
  }
  return into;
}

describe('catalogs', () => {
  const english = new Map(flatten(en));

  it.each(TRANSLATIONS)('%s has the same keys as English', (_, catalog) => {
    expect([...new Map(flatten(catalog)).keys()].sort()).toEqual([...english.keys()].sort());
  });

  it.each(TRANSLATIONS)('%s parses as ICU messages with the same placeholders as English', (language, catalog) => {
    // The check itself sees placeholders nested in plural branches.
    expect([...argumentsOf(new IntlMessageFormat(en.files.actions.restored, 'en').getAst())].sort()).toEqual(['count', 'name']);
    const translated = new Map(flatten(catalog));
    const problems: string[] = [];
    for (const [key, text] of english) {
      const enArgs = argumentsOf(new IntlMessageFormat(text, 'en').getAst());
      const other = translated.get(key)!;
      let args: Set<string>;
      try {
        args = argumentsOf(new IntlMessageFormat(other, language).getAst());
      } catch (e) {
        problems.push(`${key}: ${(e as Error).message}`);
        continue;
      }
      if ([...enArgs].sort().join() !== [...args].sort().join()) problems.push(`${key}: en {${[...enArgs]}} vs ${language} {${[...args]}}`);
    }
    expect(problems).toEqual([]);
  });

  it('marks every machine translation as not reviewed (CWBA-54)', async () => {
    const files = import.meta.glob<{ reviewed?: boolean }>(['./es/*.ts', './fr/*.ts', './zh-CN/*.ts', '!**/index.ts'], { eager: true });
    expect(Object.keys(files).length).toBe(42); // files-more, CWBA-1058; branding, CWBA-1489
    for (const [file, m] of Object.entries(files)) expect(m.reviewed, file).toBe(false);
  });

  /** Product names that stay: the Data Services connection type and the licence line (CWBA-54). */
  const PENTAHO_ALLOWED = /Pentaho[ -]Data[ -]Services|Pentaho Developer Edition/g;

  it.each([['en', en], ...TRANSLATIONS])("%s calls the server Helix, not Pentaho (CWBA-54)", (_, catalog) => {
    const named = flatten(catalog).filter(([, text]) => text.replace(PENTAHO_ALLOWED, '').includes('Pentaho'));
    expect(named).toEqual([]);
  });
});

describe('t', () => {
  afterEach(() => applyLanguage('en'));

  it('fills in values and follows plural rules', async () => {
    await loadTexts('datasources'); // an area since CWBA-1058
    expect(t('files.itemCount', { count: 1 })).toBe('1 item');
    expect(t('files.itemCount', { count: 3 })).toBe('3 items');
    expect(t('files.moveToTrash', { count: 0 })).toBe('Move to trash');
    expect(t('datasources.deleted', { kind: 'jdbc', name: 'AgileBI' })).toBe('Deleted database connection "AgileBI"');
  });

  it('switches language and locale', async () => {
    await applyLanguage('de_DE');
    expect(currentLanguage()).toBe('de');
    expect(currentLocale()).toBe('de-DE');
    expect(document.documentElement.lang).toBe('de-DE');
    expect(t('files.itemCount', { count: 3 })).toBe('3 Elemente');
    // Schedules texts load with their area (CWBA-23 moved them out of the first download).
    await loadTexts('schedules');
    expect(t('schedules.describe.minutes', { count: 1 })).toBe('Jede Minute');
  });

  it("loads an area's texts when asked, and in the new language after a switch", async () => {
    expect(t('datasets.title')).toBe('datasets.title');
    await loadTexts('datasets', 'admin');
    expect(t('datasets.title')).toBe('Datasets');
    expect(t('admin.title')).toBe('Administration');
    expect(t('admin.refresh.all')).toBe('Refresh all');
    await applyLanguage('de_DE');
    expect(t('datasets.title')).toBe('Datensätze');
    expect(t('admin.title')).toBe('Verwaltung');
    expect(t('admin.refresh.all')).toBe('Alle aktualisieren');
  });

  it('maps Pentaho and browser locales to a supported language', async () => {
    expect(languageOf('de_AT')).toBe('de');
    expect(languageOf('en-GB')).toBe('en');
    expect(languageOf('ja')).toBeNull();
    expect(await applyLanguage('ja_JP')).toBe('en');
    expect(await applyLanguage('en_GB')).toBe('en');
    expect(currentLocale()).toBe('en-GB');
  });

  it('maps Chinese locales to Simplified Chinese; Traditional Chinese is English with its own numbers (CWBA-54)', async () => {
    for (const l of ['zh', 'zh_CN', 'zh-SG', 'zh-Hans-CN']) expect(languageOf(l), l).toBe('zh-CN');
    for (const l of ['zh_TW', 'zh-HK', 'zh-Hant']) expect(languageOf(l), l).toBeNull();
    expect(await applyLanguage('zh_CN')).toBe('zh-CN');
    expect(currentLocale()).toBe('zh-CN');
    expect(await applyLanguage('zh_TW')).toBe('en');
    expect(currentLocale()).toBe('zh-TW');
    expect(await applyLanguage('es_MX')).toBe('es');
    expect(currentLocale()).toBe('es-MX');
    expect(await applyLanguage('fr')).toBe('fr');
    expect(currentLocale()).toBe('fr-FR');
  });

  it('shows the pseudo-locale for qps, made from English (CWBA-54)', async () => {
    expect(pseudo('Close')).toBe('⟦Çľóšé~~⟧');
    expect(await applyLanguage('qps_PLOC')).toBe('en');
    expect(isPseudo()).toBe(true);
    expect(t('files.itemCount', { count: 3 })).toBe(pseudo('3 items'));
    await applyLanguage('en');
    expect(isPseudo()).toBe(false);
    expect(t('files.itemCount', { count: 3 })).toBe('3 items');
  });
});
