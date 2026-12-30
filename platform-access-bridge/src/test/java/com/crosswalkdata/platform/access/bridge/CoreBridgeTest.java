/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: GPL-2.0-only */

package com.crosswalkdata.platform.access.bridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import com.crosswalkdata.platform.access.PlatformAccess;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.engine.ISystemSettings;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

/** {@link CoreBridge} answers what the platform calls answer, and {@code PlatformAccess} finds it by itself. */
public class CoreBridgeTest {

  /** A type of this test only, so registrations don't meet other tests' objects. */
  public interface Greeter {
    String greet();
  }

  @After
  public void cleanUp() {
    PlatformAccess.reset();
    PentahoSystem.clearObjectFactory();
    PentahoSessionHolder.removeSession();
    SecurityHelper.setMockInstance( null );
    PentahoSystem.setSystemSettingsService( null );
  }

  @Test
  public void platformAccessFindsCoreBridgeOnTheClassPath() {
    PlatformAccess.reset();
    Greeter g = () -> "hi";
    PentahoSystem.registerObject( g, Greeter.class );
    assertSame( g, PlatformAccess.get( Greeter.class ) );
  }

  @Test
  public void lookupsAnswerWhatPentahoSystemAnswers() {
    CoreBridge bridge = new CoreBridge();
    assertNull( bridge.get( Greeter.class ) );
    assertNull( PentahoSystem.get( Greeter.class ) );
    assertTrue( bridge.getAll( Greeter.class ).isEmpty() );

    Greeter one = () -> "one";
    Greeter two = () -> "two";
    PentahoSystem.registerObject( one, Greeter.class );
    PentahoSystem.registerObject( two, Greeter.class );

    assertSame( PentahoSystem.get( Greeter.class ), bridge.get( Greeter.class ) );
    assertSame( PentahoSystem.get( Greeter.class, (IPentahoSession) null ), bridge.get( Greeter.class, null ) );
    assertSame( PentahoSystem.get( Greeter.class, (String) null, null ), bridge.get( Greeter.class, (String) null, null ) );
    List<Greeter> all = bridge.getAll( Greeter.class );
    assertEquals( PentahoSystem.getAll( Greeter.class ), all );
    assertEquals( 2, all.size() );
  }

  @Test
  public void sessionIsTheHoldersSession() {
    CoreBridge bridge = new CoreBridge();
    IPentahoSession session = mock( IPentahoSession.class );
    bridge.setSession( session );
    assertSame( session, PentahoSessionHolder.getSession() );
    assertSame( session, bridge.session() );
    bridge.removeSession();
    assertNull( PentahoSessionHolder.getSession() );
  }

  @Test
  public void securityIsTheSecurityHelper() {
    ISecurityHelper helper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( helper );
    assertSame( helper, new CoreBridge().security() );
  }

  @Test
  public void systemSettingsComeFromTheSettingsService() {
    ISystemSettings settings = mock( ISystemSettings.class );
    when( settings.getSystemSetting( "x.xml", "name", "fallback" ) ).thenReturn( "value" );
    when( settings.getSystemSetting( "name", "fallback" ) ).thenReturn( "main" );
    PentahoSystem.setSystemSettingsService( settings );
    CoreBridge bridge = new CoreBridge();
    assertEquals( "value", bridge.systemSetting( "x.xml", "name", "fallback" ) );
    assertEquals( "main", bridge.systemSetting( "name", "fallback" ) );
  }
}
