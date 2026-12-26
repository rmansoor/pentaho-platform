/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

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

  /** The session attribute that holds whom a system session acts for (CWBA-836). */
  private static final String CALLER = SystemSessions.class.getName() + ".caller";

  /** Whom a system session acts for: only this class makes one, so no other code can put a name there. */
  private static final class Caller {
    private final String name;

    private Caller( String name ) {
      this.name = name;
    }
  }

  /**
   * Marks a system session made to do something for {@code caller}'s session (CWBA-836): the user behind it is kept, so
   * a change made as the system for a user can still say who asked. A system caller passes on its own caller; no caller
   * (a start-up job, an import) leaves none.
   */
  public static <S extends IPentahoSession> S markFor( S session, IPentahoSession caller ) {
    mark( session );
    String name = caller == null ? null : isSystem( caller ) ? callerOf( caller ) : caller.getName();
    if ( session != null && name != null ) {
      session.setAttribute( CALLER, new Caller( name ) );
    }
    return session;
  }

  /** Whom a system session acts for, or null; always null for a session that isn't a system session. */
  public static String callerOf( IPentahoSession session ) {
    if ( !isSystem( session ) ) {
      return null;
    }
    Object c = session.getAttribute( CALLER );
    return c instanceof Caller ? ( (Caller) c ).name : null;
  }

  /**
   * Who is acting on this thread now: the signed-in user, or for a system session the user it acts for; null when it
   * is the platform itself, with no user behind it.
   */
  public static String actor( IPentahoSession session ) {
    if ( session == null ) {
      return null;
    }
    return isSystem( session ) ? callerOf( session ) : session.getName();
  }

  /** Whether the session is one of the platform's system sessions; false for null. */
  public static boolean isSystem( IPentahoSession session ) {
    return session != null && session.getAttribute( ATTRIBUTE ) == MARK;
  }
}
