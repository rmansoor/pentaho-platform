/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

/*
 * A preview language: listed, but with texts still missing (CWBA-1456). Japanese and Traditional Chinese
 * will start this way; here they have no text files at all, so every text must come out in English.
 */
vi.mock('./language-list', async (importOriginal) => {
  const real = await importOriginal<typeof import('./language-list')>();
  return {
    ...real,
    LANGUAGES: [
      ...real.LANGUAGES,
      { code: 'ja', name: '日本語', locale: 'ja-JP', preview: true },
      { code: 'zh-TW', name: '繁體中文', locale: 'zh-TW', preview: true },
    ],
  };
});

// The test setup has loaded the texts already (through the shell stores); load them again with the longer list.
vi.resetModules();
const { applyLanguage, currentLanguage, currentLocale, languageOf, loadTexts, t } = await import('.');
const { LanguageDialog } = await import('../shell/UserMenu');

describe('a preview language (CWBA-1456)', () => {
  afterEach(() => applyLanguage('en'));

  it('is chosen by its locale, with its own number and date locale', async () => {
    expect(languageOf('ja_JP')).toBe('ja');
    expect(await applyLanguage('ja_JP')).toBe('ja');
    expect(currentLanguage()).toBe('ja');
    expect(currentLocale()).toBe('ja-JP');
    expect(document.documentElement.lang).toBe('ja-JP');
  });

  it('shows English for a missing text, in the first download and in an area, never the key', async () => {
    await applyLanguage('ja');
    expect(t('files.itemCount', { count: 3 })).toBe('3 items');
    await loadTexts('schedules');
    expect(t('schedules.describe.minutes', { count: 1 })).toBe('Every minute');
  });

  it('takes Traditional Chinese locales to zh-TW once it is listed, and the rest of Chinese to zh-CN', async () => {
    for (const l of ['zh_TW', 'zh-HK', 'zh-MO', 'zh-Hant', 'zh-Hant-HK']) expect(languageOf(l), l).toBe('zh-TW');
    for (const l of ['zh', 'zh_CN', 'zh-SG', 'zh-Hans']) expect(languageOf(l), l).toBe('zh-CN');
    expect(await applyLanguage('zh_HK')).toBe('zh-TW');
    expect(currentLocale()).toBe('zh-HK');
  });

  it('is marked in the language dialog', async () => {
    await applyLanguage('en');
    render(
      <QueryClientProvider client={new QueryClient()}>
        <LanguageDialog open onClose={() => {}} />
      </QueryClientProvider>,
    );
    expect(screen.getByRole('radio', { name: /日本語/ })).toBeInTheDocument();
    expect(screen.getByText('日本語').closest('label')).toHaveTextContent('日本語 (preview: some texts in English)');
    expect(screen.getByText('Deutsch').closest('label')).toHaveTextContent(/^Deutsch$/);
  });
});
