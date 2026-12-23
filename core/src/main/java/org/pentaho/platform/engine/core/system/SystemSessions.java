/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.engine.core.system;

import org.pentaho.platform.api.engine.IPentahoSession;

/**
 * Tells the platform's own system sessions apart from users' sessions (CWBA-789). The system runs under the name of a
 * real account ({@code singleTenantAdminUserName}, "admin" by default), so the name can't say which is which; the
 * sessions the platform makes for itself carry a mark instead.
 * <p>
 * The mark is an object only this class holds, kept in a session attribute: no request, parameter or setting can put
 * it on a user's session, and a session without it is never taken for the system. A thread started inside a system
 * session shares the session, and with it the mark.
 */
public final class SystemSessions {

  /** The session attribute that holds the mark. */
  public static final String ATTRIBUTE = SystemSessions.class.getName() + ".mark";

  private static final Object MARK = new Object() {
    @Override
    public String toString() {
      return "the platform's system session";
    }
  };

  private SystemSessions() {
  }

  /** Marks a session the platform made to act as itself, not as a user. */
  public static <S extends IPentahoSession> S mark( S session ) {
    if ( session != null ) {
      session.setAttribute( ATTRIBUTE, MARK );
    }
    return session;
  }

  /** Whether the session is one of the platform's system sessions; false for null. */
  public static boolean isSystem( IPentahoSession session ) {
    return session != null && session.getAttribute( ATTRIBUTE ) == MARK;
  }
}
