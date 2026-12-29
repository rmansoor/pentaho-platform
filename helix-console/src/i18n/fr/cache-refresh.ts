/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** The French of ../en/cache-refresh.ts. */
export const refresh = {
  title: 'Actualiser les caches',
  intro: 'Le serveur relit ce qu’il garde en mémoire, après une modification faite hors de la console : un fichier de paramètres, un modèle de données ou un schéma d’analyse modifié sur le disque.',
  all: 'Tout actualiser',
  refreshingAll: 'Actualisation…',
  button: 'Actualiser',
  refreshing: 'Actualisation…',
  one: 'Actualiser {name}',
  done: '{name} actualisé',
  allDone: '{count, plural, one {# cache actualisé} other {Les # caches actualisés}}',
  failed: 'Impossible d’actualiser {name} : {message}',
  lastRefreshed: 'Dernière actualisation {when}',
  caches: {
    systemSettings: { label: 'Paramètres système', hint: 'Relit les fichiers de pentaho-solutions/system.' },
    metadata: { label: 'Métadonnées de reporting', hint: 'Recharge les modèles de métadonnées utilisés par les rapports et les sources de données.' },
    globalActions: { label: 'Variables globales', hint: 'Relance les actions globales pour mettre à jour les variables de session et globales.' },
    mondrianSchemaCache: { label: 'Cache des schémas d’analyse', hint: 'Mondrian : recharge chaque schéma d’analyse et vide ses résultats en cache.' },
    reportingDataCache: { label: 'Cache des données de reporting', hint: 'Vide les résultats de requêtes gardés par les rapports, pour que la prochaine exécution lise la base de données.' },
    authorizationDecisionCache: { label: 'Cache des autorisations', hint: 'Oublie les décisions d’autorisation mémorisées par le serveur, pour que les rôles et autorisations modifiés s’appliquent aussitôt.' },
  },
};

export const reviewed = false;
