/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package com.crosswalkdata.platform.api.audit;

/**
 * Records what people do to the audit trail (CWBA-1020), filling in the current user and client address where the
 * event doesn't name them.
 *
 * <p>The platform provides it as an object of this type. A caller that finds none records nothing and logs one WARN
 * per server start: a missing audit trail is visible, and doesn't stop the action it would have recorded.</p>
 */
public interface IAuditTrail {

  /** Records the event, with the current user and client address where they aren't set. */
  void record( AuditEvent.Builder event );

  /** Whether recording is switched off for the current thread (work done "quietly"). */
  boolean isQuiet();
}
