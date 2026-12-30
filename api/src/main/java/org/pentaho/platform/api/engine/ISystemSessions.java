/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package org.pentaho.platform.api.engine;

/**
 * Tells the platform's own system sessions apart from users' sessions (CWBA-789). The system runs under the name of a
 * real account, so the name can't say which is which; the sessions the platform makes for itself carry a mark instead.
 * The mark is something only the implementation holds: no request, parameter or setting can put it on a user's
 * session, and a session without it is never taken for the system.
 *
 * <p>The platform looks the implementation up as an object of this type. Code that makes system sessions must not go
 * on without one: an unmarked system session would be taken for a user's.</p>
 */
public interface ISystemSessions {

  /** Marks a session the platform made to act as itself, not as a user, and returns it. {@code null} stays null. */
  <S extends IPentahoSession> S mark( S session );

  /**
   * Marks a system session made to do something for {@code caller}'s session (CWBA-836), and returns it: the user
   * behind it is kept, so a change made as the system for a user can still say who asked. A system caller passes on
   * its own caller; no caller (a start-up job, an import) leaves none.
   */
  <S extends IPentahoSession> S markFor( S session, IPentahoSession caller );

  /** Whether the session is one of the platform's system sessions; false for null. */
  boolean isSystem( IPentahoSession session );

  /** Whom a system session acts for, or null; always null for a session that isn't a system session. */
  String callerOf( IPentahoSession session );

  /**
   * Who is acting now: the signed-in user, or for a system session the user it acts for; null when it is the platform
   * itself, with no user behind it.
   */
  String actor( IPentahoSession session );
}
