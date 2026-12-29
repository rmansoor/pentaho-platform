/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
import type { Catalog } from '..';

/** Words used all over the console. */
export const common: Catalog['common'] = {
  cancel: 'Cancelar',
  ok: 'Aceptar',
  save: 'Guardar',
  saveChanges: 'Guardar cambios',
  saving: 'Guardando…',
  delete: 'Eliminar',
  remove: 'Quitar',
  edit: 'Editar',
  close: 'Cerrar',
  refresh: 'Actualizar',
  retry: 'Reintentar',
  signIn: 'Iniciar sesión',
  loading: 'Cargando…',
  dismiss: 'Descartar',
  skipToContent: 'Ir al contenido',
  database: 'Base de datos',
  favoriteAdded: 'Se añadió “{name}” a favoritos',
  favoriteRemoved: 'Se quitó “{name}” de favoritos',
  optional: '{label} (opcional)',
  none: '—',
  /** CWBA-1032: content whose engine plugin isn't installed. */
  engines: {
    names: { reporting: 'Reporting', pipelines: 'Pipelines', analysis: 'Analysis' },
    needs: 'Esto necesita el plugin {engine}.',
    needsDesigner: 'Para editar esto se necesita el plugin de diseño {engine}.',
    askAdmin: 'Pida a su administrador que lo instale.',
    install: 'Instalarlo',
    tag: 'Necesita el plugin {engine}',
  },
  errors: {
    signedOut: 'Ha cerrado sesión',
    signedOutHint: 'Inicie sesión en el servidor Helix y vuelva a intentarlo.',
    unreachable: 'No se pudo conectar con el servidor Helix',
    unreachableHint: 'Compruebe que el servidor esté en ejecución y vuelva a intentarlo.',
    unavailable: 'Esta carpeta no está disponible',
    unavailableHint: 'Puede que se haya movido o eliminado, o que usted no tenga acceso a ella.',
    generic: 'No se pudo cargar',
    serverUnreachable: 'No se pudo conectar con el servidor Helix.',
    notSignedIn: 'No ha iniciado sesión.',
    permissionRequired: 'Necesita el permiso «{permission}».',
    scheduleRefused: 'El servidor rechazó la programación ({status}).',
    blockoutCheck: 'El servidor no pudo comprobar los bloqueos ({status}).',
    backgroundFailed: 'No se pudo pasar el informe a segundo plano ({status}).',
    uploadType: 'Ese tipo de archivo no se puede guardar en el repositorio.',
    uploadDenied: 'No tiene permiso para subir archivos aquí.',
    uploadDamaged: 'El servidor no pudo importar el archivo. Puede estar dañado o no ser un archivo válido de su tipo.',
    uploadFailed: 'La subida falló ({status}).',
    restoreFailed: 'La restauración falló ({status})',
    badName: 'Ese nombre tiene caracteres que el repositorio no admite.',
    renameFailed: 'No se pudo cambiar el nombre (error del servidor {status}).',
    nameTaken: 'Ya existe aquí un archivo o carpeta con ese nombre.',
    folderFailed: 'No se pudo crear la carpeta ({status}).',
    mailNotSaved: 'No se guardó la configuración ({status}).',
    mailTestFailed: 'No se pudo ejecutar la prueba ({status}).',
    connectionNotSaved: 'No se guardó la conexión ({status}).',
    nothingChanged: 'No cambió nada.',
    nothingRemoved: 'No se quitó nada',
    deleteFailed: 'La eliminación falló ({status})',
  },
};
export const reviewed = false;
