/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** The apply-to-children dialog's texts (CWBA-26, PRP-05): loaded with the dialog, not in the first download. */
export const applyChildren = {
  title: 'Appliquer les autorisations de « {name} » à tout son contenu',
  progress: 'Progression',
  scanning: 'Lecture des autorisations : {done} sur {total} éléments visibles…',
  applying: 'Modification des autorisations : {done} sur {total}…',
  undoing: 'Rétablissement des autorisations : {done} sur {total}…',
  tooMany: 'Ce dossier contient {count} éléments, plus de 2 000. Appliquez ceci à des dossiers plus petits.',
  nothing: 'Aucun des {count} éléments visibles n’a ses propres autorisations : ils utilisent déjà celles de ce dossier. Rien à faire.',
  summary: '{count, plural, one {# élément} other {# éléments}} sur les {scanned} visibles {count, plural, one {a ses propres autorisations et utilisera désormais celles de ce dossier.} other {ont leurs propres autorisations et utiliseront désormais celles de ce dossier.}} Les éléments que vous ne voyez pas ne sont pas inclus.',
  opens: '{count, plural, one {# élément devient visible par plus de personnes.} other {# éléments deviennent visibles par plus de personnes.}} Ils sont listés en premier.',
  unreadable: '{count, plural, one {# élément n’a pas pu être lu et reste inchangé.} other {# éléments n’ont pas pu être lus et restent inchangés.}}',
  list: 'Éléments qui vont changer',
  gains: 'Obtient l’accès : {who}',
  loses: 'Perd l’accès : {who}',
  same: 'Les mêmes personnes gardent le même accès.',
  confirm: '{count, plural, one {Remplacer les autorisations de # élément} other {Remplacer les autorisations de # éléments}}',
  confirmOpens: '{count, plural, one {Remplacer les autorisations de # élément} other {Remplacer les autorisations de # éléments}} ({opens} deviennent visibles par plus de personnes)',
  done: '{count, plural, one {# élément utilise désormais les autorisations de ce dossier.} other {# éléments utilisent désormais les autorisations de ce dossier.}}',
  undone: '{count, plural, one {# élément a retrouvé ses propres autorisations.} other {# éléments ont retrouvé leurs propres autorisations.}}',
  changedSince: '{count, plural, one {# élément a changé depuis l’aperçu et reste inchangé :} other {# éléments ont changé depuis l’aperçu et restent inchangés :}}',
  failed: '{count, plural, one {# élément n’a pas pu être modifié :} other {# éléments n’ont pas pu être modifiés :}}',
  undo: 'Annuler',
  leaveTitle: 'Arrêter en cours de route ?',
  leaveDescription: 'Les autorisations sont encore en cours de modification. Quitter maintenant arrête l’opération à mi-chemin.',
  stay: 'Rester',
  leave: 'Quitter quand même',
  withFollowers: 'Avec les éléments qu’ils contiennent et qui les suivent, {count} éléments changent.',
  followers: '{count, plural, one {et # élément qu’il contient qui le suit} other {et # éléments qu’il contient qui le suivent}}',
  folderChanged: 'Les autorisations de ce dossier ont changé depuis l’aperçu, rien n’a donc été modifié. Relancez l’aperçu pour voir ce que leur application ferait maintenant.',
  previewAgain: 'Relancer l’aperçu',
};

export const reviewed = false;
