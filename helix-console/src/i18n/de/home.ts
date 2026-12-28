/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Catalog } from '..';

export const home: Catalog['home'] = {
  title: 'Start',
  quickActions: 'Schnellzugriff',
  browse: 'Dateien durchsuchen',
  browseDetail: 'Berichte, Dashboards und Ordner',
  schedulesDetail: 'Geplante Berichte und ihre Ausgabe',
  datasourcesDetail: 'Datenbanken, Cloud-Speicher, APIs und Modelle',
  trashDetail: 'Gelöschte Elemente wiederherstellen',
  favorites: 'Favoriten',
  favoritesEmpty: 'Markieren Sie eine Datei oder einen Ordner in „Dateien“ mit einem Stern, um sie hier zu behalten.',
  recent: 'Zuletzt geöffnet',
  recentEmpty: 'Dateien, die Sie öffnen, erscheinen hier.',
  addFavorite: '{name} zu Favoriten hinzufügen',
  removeFavorite: '{name} aus Favoriten entfernen',
  open: '{name} öffnen',
  justNow: 'gerade eben',
  create: 'Erstellen',
  createGroups: { present: 'Analysieren und präsentieren', data: 'Daten vorbereiten', files: 'Dateien' },
  moreFor: 'Mehr zu {name}',
  showInFolder: 'Im Ordner anzeigen',
  showInFolderNamed: '{name} im Ordner anzeigen',
  removeRecent: 'Aus „Zuletzt verwendet“ entfernen',
  moveUp: 'Nach oben',
  moveDown: 'Nach unten',
  output: 'Neueste geplante Ausgaben',
  outputEmpty: 'Dateien, die Ihre Zeitpläne erzeugen, erscheinen hier.',
  goToSchedules: 'Zu den Zeitplänen',
};
