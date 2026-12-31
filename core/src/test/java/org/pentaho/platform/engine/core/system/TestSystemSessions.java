/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.core.system;

import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISystemSessions;

/**
 * An {@link ISystemSessions} for core's own tests (CWBA-1285): core has no dependency on platform-services, where the
 * server's one lives, so its tests register this one wherever they make system sessions.
 */
public final class TestSystemSessions implements ISystemSessions {

  public static final TestSystemSessions INSTANCE = new TestSystemSessions();

  private static final String MARK = TestSystemSessions.class.getName() + ".mark";
  private static final String CALLER = TestSystemSessions.class.getName() + ".caller";
  private static final Object SYSTEM = new Object();

  private TestSystemSessions() {
  }

  /** Registers {@link #INSTANCE} with the platform; remove the registration when the test is done. */
  public static IPentahoObjectRegistration register() {
    return PentahoSystem.registerObject( INSTANCE, ISystemSessions.class );
  }

  @Override
  public <S extends IPentahoSession> S mark( S session ) {
    if ( session != null ) {
      session.setAttribute( MARK, SYSTEM );
    }
    return session;
  }

  @Override
  public <S extends IPentahoSession> S markFor( S session, IPentahoSession caller ) {
    mark( session );
    String name = nameOf( caller );
    if ( session != null && name != null ) {
      session.setAttribute( CALLER, name );
    }
    return session;
  }

  @Override
  public boolean isSystem( IPentahoSession session ) {
    return session != null && session.getAttribute( MARK ) == SYSTEM;
  }

  @Override
  public String callerOf( IPentahoSession session ) {
    if ( !isSystem( session ) ) {
      return null;
    }
    Object c = session.getAttribute( CALLER );
    return c instanceof String ? (String) c : null;
  }

  @Override
  public String actor( IPentahoSession session ) {
    return nameOf( session );
  }

  /** As the server's: null for none, and for a destroyed session, which throws on every read. */
  private String nameOf( IPentahoSession session ) {
    if ( session == null ) {
      return null;
    }
    try {
      return isSystem( session ) ? callerOf( session ) : session.getName();
    } catch ( IllegalStateException destroyed ) {
      return null;
    }
  }
}
