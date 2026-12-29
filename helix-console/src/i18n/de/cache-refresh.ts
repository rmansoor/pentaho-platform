/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/** The German of ../en/cache-refresh.ts. */
export const refresh = {
  title: 'Caches aktualisieren',
  intro: 'Der Server liest neu ein, was er im Speicher hält, nach einer Änderung außerhalb der Konsole: einer Einstellungsdatei, einem Datenmodell oder einem auf der Festplatte bearbeiteten Analyseschema.',
  all: 'Alle aktualisieren',
  refreshingAll: 'Wird aktualisiert…',
  button: 'Aktualisieren',
  refreshing: 'Wird aktualisiert…',
  one: '{name} aktualisieren',
  done: '{name} aktualisiert',
  allDone: '{count, plural, one {# Cache} other {Alle # Caches}} aktualisiert',
  failed: '{name} konnte nicht aktualisiert werden: {message}',
  lastRefreshed: 'Zuletzt aktualisiert {when}',
  caches: {
    systemSettings: { label: 'Systemeinstellungen', hint: 'Liest die Dateien in pentaho-solutions/system neu ein.' },
    metadata: { label: 'Berichts-Metadaten', hint: 'Lädt die Metadatenmodelle neu, die Berichte und Datenquellen verwenden.' },
    globalActions: { label: 'Globale Variablen', hint: 'Führt die globalen Aktionen erneut aus, damit Sitzungs- und globale Variablen aktuell sind.' },
    mondrianSchemaCache: { label: 'Analyseschema-Cache', hint: 'Mondrian: lädt alle Analyseschemas neu und verwirft die zwischengespeicherten Ergebnisse.' },
    reportingDataCache: { label: 'Berichtsdaten-Cache', hint: 'Verwirft die Abfrageergebnisse, die Berichte zwischenspeichern, damit der nächste Lauf die Datenbank liest.' },
    authorizationDecisionCache: { label: 'Berechtigungs-Cache', hint: 'Verwirft die gespeicherten Berechtigungsentscheidungen, damit geänderte Rollen und Berechtigungen sofort gelten.' },
  },
};
