/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package org.pentaho.platform.api.engine;

/**
 * The optional engines (Reporting, Pipelines, Analysis) and the file types each needs (CWBA-1032), by engine id
 * ("reporting", "pipelines", "analysis").
 *
 * <p>The platform provides it as an object of this type. It is informational: a caller that finds none logs a WARN and
 * goes on as if it had no engine information, without pausing or refusing anything.</p>
 */
public interface IEngines {

  /** The id of the engine a file type belongs to ("prpt", ".PRPT" or "/public/a.prpt"), or null. */
  String forFile( String nameOrType );

  /** Whether {@code id} names an engine. */
  boolean known( String id );

  /** Whether the engine's runtime is installed on this server. */
  boolean installed( String id );
}
