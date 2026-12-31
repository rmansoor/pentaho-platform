/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.api.audit;

/**
 * The server's audit trail (CWBA-1020): who did what, for administrators' Audit page. Platform code and plugins record
 * events through {@code PentahoSystem.get( IAuditLog.class )}.
 *
 * <p>Recording never fails or slows the caller: events are written in the background, and an event that can't be
 * written is dropped with a warning in the server log.</p>
 *
 * <p><b>Never record secrets</b>: no passwords, tokens, keys, connection strings or request bodies, and for refused
 * sign-ins never the name as typed (people paste passwords into the name field), only an existing user's name or
 * {@link AuditEvent#UNKNOWN_USER}.</p>
 */
public interface IAuditLog {

  /** Records an event; returns at once. */
  void record( AuditEvent event );
}
