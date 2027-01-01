/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.core.system;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditTrail;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IServerFolderDenyList;
import org.pentaho.platform.api.engine.ISystemSessions;

/** CWBA-1285: the platform's lookups of our services, and what each does when nothing provides it. */
public class PentahoSystemLookupsTest {

  private IPentahoObjectRegistration systemSessions;

  @Before
  public void setUp() {
    systemSessions = TestSystemSessions.register();
  }

  @After
  public void tearDown() {
    if ( systemSessions != null ) {
      systemSessions.remove();
    }
    PentahoSessionHolder.removeSession();
  }

  @Test
  public void withSystemSessionsTheStartUpIdentityIsMarked() throws Exception {
    assertEquals( "admin true", PentahoSystem.asSystem( "admin", "Admin", null,
      () -> PentahoSessionHolder.getSession().getName() + " "
        + TestSystemSessions.INSTANCE.isSystem( PentahoSessionHolder.getSession() ) ) );
    assertSame( TestSystemSessions.INSTANCE, PentahoSystem.systemSessions() );
  }

  /** Without an ISystemSessions, the start-up identity isn't handed out unmarked: it fails, naming it. */
  @Test
  public void withoutSystemSessionsTheStartUpIdentityFailsClosed() {
    systemSessions.remove();
    systemSessions = null;
    IPentahoSession before = new StandaloneSession( "ana" );
    PentahoSessionHolder.setSession( before );
    IllegalStateException e = assertThrows( IllegalStateException.class,
      () -> PentahoSystem.asSystem( "admin", "Admin", null, () -> "ran" ) );
    assertTrue( e.getMessage(), e.getMessage().contains( ISystemSessions.class.getName() ) );
    assertSame( before, PentahoSessionHolder.getSession() );
  }

  /** required() names what is missing instead of answering null. */
  @Test
  public void requiredNamesTheMissingInterface() {
    IllegalStateException e = assertThrows( IllegalStateException.class,
      () -> PentahoSystem.required( IServerFolderDenyList.class ) );
    assertTrue( e.getMessage(), e.getMessage().contains( IServerFolderDenyList.class.getName() ) );
  }

  /** With no audit trail, recording does nothing and the WARN is logged once per start, not per call. */
  @Test
  public void withoutAnAuditTrailRecordingDoesNothingAndWarnsOnce() {
    PentahoSystem.resetAuditTrailWarning();
    assertFalse( PentahoSystem.auditTrailWarned() );
    IAuditTrail trail = PentahoSystem.auditTrail();
    assertTrue( PentahoSystem.auditTrailWarned() );
    assertFalse( trail.isQuiet() );
    trail.record( AuditEvent.of( "test" ) );
    assertSame( trail, PentahoSystem.auditTrail() );
  }

  /** With an audit trail registered, it is the one used. */
  @Test
  public void aRegisteredAuditTrailIsUsed() {
    IAuditTrail mine = new IAuditTrail() {
      @Override
      public void record( AuditEvent.Builder event ) {
      }

      @Override
      public boolean isQuiet() {
        return true;
      }
    };
    IPentahoObjectRegistration r = PentahoSystem.registerObject( mine, IAuditTrail.class );
    try {
      assertSame( mine, PentahoSystem.auditTrail() );
    } finally {
      r.remove();
    }
  }
}
