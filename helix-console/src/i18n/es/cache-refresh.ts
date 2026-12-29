/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** The Spanish of ../en/cache-refresh.ts. */
export const refresh = {
  title: 'Actualizar cachés',
  intro: 'Hace que el servidor vuelva a leer lo que guarda en memoria tras un cambio hecho fuera de la consola: un archivo de configuración, un modelo de datos o un esquema de análisis editado en disco.',
  all: 'Actualizar todo',
  refreshingAll: 'Actualizando…',
  button: 'Actualizar',
  refreshing: 'Actualizando…',
  one: 'Actualizar {name}',
  done: '{name} actualizado',
  allDone: '{count, plural, one {# caché actualizada} other {Las # cachés actualizadas}}',
  failed: 'No se pudo actualizar {name}: {message}',
  lastRefreshed: 'Última actualización: {when}',
  caches: {
    systemSettings: { label: 'Configuración del sistema', hint: 'Vuelve a leer los archivos de pentaho-solutions/system.' },
    metadata: { label: 'Metadatos de informes', hint: 'Recarga los modelos de metadatos que usan los informes y los orígenes de datos.' },
    globalActions: { label: 'Variables globales', hint: 'Vuelve a ejecutar las acciones globales para que las variables de sesión y globales estén al día.' },
    mondrianSchemaCache: { label: 'Caché de esquemas de análisis', hint: 'Mondrian: recarga todos los esquemas de análisis y descarta sus resultados en caché.' },
    reportingDataCache: { label: 'Caché de datos de informes', hint: 'Descarta los resultados de consultas que guardan los informes, para que la próxima ejecución lea la base de datos.' },
    authorizationDecisionCache: { label: 'Caché de autorización', hint: 'Olvida las decisiones de permisos que recuerda el servidor, para que los cambios de roles y permisos se apliquen de inmediato.' },
  },
};
export const reviewed = false;
