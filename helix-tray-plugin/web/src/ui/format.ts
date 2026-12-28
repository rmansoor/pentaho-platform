/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { currentLocale } from '../i18n';

// The console's formats (helix-console/src/features/files/format.ts), built on first use in the page's language.
let formats: { locale: string; dateTime: Intl.DateTimeFormat; number: Intl.NumberFormat } | null = null;
function fmt() {
  const locale = currentLocale();
  if (formats?.locale !== locale) {
    formats = {
      locale,
      dateTime: new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }),
      number: new Intl.NumberFormat(locale, { maximumFractionDigits: 1 }),
    };
  }
  return formats;
}

export function formatDateTime(date: Date | null): string | undefined {
  return date ? fmt().dateTime.format(date) : undefined;
}

/** "10:42" on the same day as {@code now}, otherwise the date too. */
export function formatClock(date: Date, now: Date = new Date()): string {
  if (date.toDateString() !== now.toDateString()) return fmt().dateTime.format(date);
  return new Intl.DateTimeFormat(currentLocale(), { timeStyle: 'short' }).format(date);
}

export const formatCount = (n: number): string => fmt().number.format(n);

export function formatSize(bytes: number | undefined): string {
  if (bytes === undefined || !Number.isFinite(bytes)) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${fmt().number.format(Number((bytes / (1024 * 1024)).toFixed(1)))} MB`;
}

export function formatUptime(ms: number): string {
  const minutes = Math.floor(ms / 60_000);
  const days = Math.floor(minutes / 1440);
  const hours = Math.floor((minutes % 1440) / 60);
  if (days) return `${days} d ${hours} h`;
  if (hours) return `${hours} h ${minutes % 60} min`;
  return `${minutes} min`;
}
