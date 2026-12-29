/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
import type { Catalog } from '..';

export const common: Catalog['common'] = {
  cancel: 'Annuler',
  ok: 'OK',
  save: 'Enregistrer',
  saveChanges: 'Enregistrer les modifications',
  saving: 'Enregistrement…',
  delete: 'Supprimer',
  remove: 'Retirer',
  edit: 'Modifier',
  close: 'Fermer',
  refresh: 'Actualiser',
  retry: 'Réessayer',
  signIn: 'Se connecter',
  loading: 'Chargement…',
  dismiss: 'Fermer',
  skipToContent: 'Aller au contenu',
  database: 'Base de données',
  favoriteAdded: '« {name} » ajouté aux favoris',
  favoriteRemoved: '« {name} » retiré des favoris',
  optional: '{label} (facultatif)',
  none: '—',
  /** CWBA-1032: content whose engine plugin isn't installed. */
  engines: {
    names: { reporting: 'Reporting', pipelines: 'Pipelines', analysis: 'Analysis' },
    needs: 'Ceci nécessite le plugin {engine}.',
    needsDesigner: 'La modification nécessite le plugin de conception {engine}.',
    askAdmin: 'Demandez à votre administrateur de l’installer.',
    install: 'L’installer',
    tag: 'Nécessite le plugin {engine}',
  },
  errors: {
    signedOut: 'Vous êtes déconnecté',
    signedOutHint: 'Connectez-vous au serveur Helix, puis réessayez.',
    unreachable: 'Impossible de joindre le serveur Helix',
    unreachableHint: 'Vérifiez que le serveur est démarré, puis réessayez.',
    unavailable: 'Ce dossier n’est pas disponible',
    unavailableHint: 'Il a peut-être été déplacé ou supprimé, ou vous n’y avez pas accès.',
    generic: 'Chargement impossible',
    serverUnreachable: 'Impossible de joindre le serveur Helix.',
    notSignedIn: 'Non connecté.',
    permissionRequired: 'Il vous faut la permission « {permission} ».',
    scheduleRefused: 'Le serveur a refusé la planification ({status}).',
    blockoutCheck: 'Le serveur n’a pas pu vérifier les périodes de blocage ({status}).',
    backgroundFailed: 'Le rapport n’a pas pu passer en arrière-plan ({status}).',
    uploadType: 'Ce type de fichier ne peut pas être stocké dans le référentiel.',
    uploadDenied: 'Vous n’êtes pas autorisé à téléverser ici.',
    uploadDamaged: 'Le serveur n’a pas pu importer le fichier. Il est peut-être endommagé ou n’est pas un fichier valide de ce type.',
    uploadFailed: 'Le téléversement a échoué ({status}).',
    restoreFailed: 'Échec de la restauration ({status})',
    badName: 'Ce nom contient des caractères que le référentiel n’accepte pas.',
    renameFailed: 'Impossible de renommer (erreur serveur {status}).',
    nameTaken: 'Un fichier ou dossier portant ce nom existe déjà ici.',
    folderFailed: 'Impossible de créer le dossier ({status}).',
    mailNotSaved: 'Les paramètres n’ont pas été enregistrés ({status}).',
    mailTestFailed: 'Le test n’a pas pu s’exécuter ({status}).',
    connectionNotSaved: 'La connexion n’a pas été enregistrée ({status}).',
    nothingChanged: 'Aucune modification.',
    nothingRemoved: 'Rien n’a été retiré',
    deleteFailed: 'Échec de la suppression ({status})',
  },
};

export const reviewed = false;
