/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** The apply-to-children dialog's texts (CWBA-26, PRP-05): loaded with the dialog, not in the first download. */
export const applyChildren = {
  title: 'Aplicar los permisos de “{name}” a todo su contenido',
  progress: 'Progreso',
  scanning: 'Leyendo permisos: {done} de {total} elementos visibles…',
  applying: 'Cambiando permisos: {done} de {total}…',
  undoing: 'Restableciendo permisos: {done} de {total}…',
  tooMany: 'Hay {count} elementos dentro, más de 2.000. Aplique esto a carpetas más pequeñas.',
  nothing: 'Ninguno de los {count} elementos visibles dentro tiene permisos propios: ya usan los de esta carpeta. No hay nada que hacer.',
  summary: '{count, plural, one {# elemento} other {# elementos}} de los {scanned} visibles dentro {count, plural, one {tiene permisos propios y pasará a usar los de esta carpeta.} other {tienen permisos propios y pasarán a usar los de esta carpeta.}} No se incluyen los elementos que usted no puede ver.',
  opens: '{count, plural, one {# elemento pasa a ser visible para más personas.} other {# elementos pasan a ser visibles para más personas.}} Aparecen primero.',
  unreadable: '{count, plural, one {# elemento no se pudo leer y se deja como está.} other {# elementos no se pudieron leer y se dejan como están.}}',
  list: 'Elementos que cambiarán',
  gains: 'Obtiene acceso: {who}',
  loses: 'Pierde acceso: {who}',
  same: 'Las mismas personas conservan el mismo acceso.',
  confirm: '{count, plural, one {Reemplazar permisos en # elemento} other {Reemplazar permisos en # elementos}}',
  confirmOpens: '{count, plural, one {Reemplazar permisos en # elemento} other {Reemplazar permisos en # elementos}} ({opens} serán visibles para más personas)',
  done: '{count, plural, one {# elemento usa ahora los permisos de esta carpeta.} other {# elementos usan ahora los permisos de esta carpeta.}}',
  undone: '{count, plural, one {# elemento recuperó sus propios permisos.} other {# elementos recuperaron sus propios permisos.}}',
  changedSince: '{count, plural, one {# elemento cambió desde la vista previa y se dejó como estaba:} other {# elementos cambiaron desde la vista previa y se dejaron como estaban:}}',
  failed: '{count, plural, one {# elemento no se pudo cambiar:} other {# elementos no se pudieron cambiar:}}',
  undo: 'Deshacer',
  leaveTitle: '¿Detener a mitad de camino?',
  leaveDescription: 'Los permisos todavía se están cambiando. Si sale ahora, el proceso se detiene a medias.',
  stay: 'Quedarse',
  leave: 'Salir de todos modos',
  withFollowers: 'Con los elementos que contienen y que los siguen, cambian {count} elementos.',
  followers: '{count, plural, one {y # elemento dentro que lo sigue} other {y # elementos dentro que lo siguen}}',
  folderChanged: 'Los permisos de esta carpeta cambiaron desde la vista previa, así que no se cambió nada. Vuelva a ver la vista previa para saber qué haría aplicarlos ahora.',
  previewAgain: 'Ver vista previa de nuevo',
};
export const reviewed = false;
