/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/** Texts of Files dialogs that load on demand (CWBA-23): not in the first download. */
export const fileDialogs = {
  moveOpens: {
    title: '{count, plural, one {Durch das Verschieben wird # Element für mehr Personen sichtbar} other {Durch das Verschieben werden # Elemente für mehr Personen sichtbar}}',
    why: 'Sie übernehmen die Berechtigungen ihres Ordners und sind in {folder} auch sichtbar für: {who}.',
    move: 'Trotzdem verschieben',
    copyTitle: '{count, plural, one {Die Kopie wird für mehr Personen sichtbar} other {Die # Kopien werden für mehr Personen sichtbar}}',
    copyWhy: 'Kopien übernehmen die Berechtigungen ihres neuen Ordners und sind in {folder} auch sichtbar für: {who}.',
    copy: 'Trotzdem kopieren',
    uncheckedTitle: 'Wer dies dort sehen kann, ließ sich nicht prüfen',
    unchecked: 'Es ließ sich nicht prüfen, wer diese in {folder} sehen kann: {names}.',
  },
  details: {
    label: 'Details',
    title: 'Details',
    close: 'Detailbereich schließen',
    items: 'Elemente',
    totalSize: 'Gesamtgröße der Dateien: {size}',
    open: 'Öffnen',
    properties: 'Eigenschaften…',
  },
};
