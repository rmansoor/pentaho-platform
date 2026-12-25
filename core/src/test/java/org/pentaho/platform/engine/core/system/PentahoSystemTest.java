/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2021 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.engine.core.system;

import org.dom4j.Node;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatcher;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.ILogger;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoObjectReference;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISessionStartupAction;
import org.pentaho.platform.api.engine.ISolutionEngine;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.engine.ISystemSettings;
import org.pentaho.platform.api.engine.ObjectFactoryException;
import org.pentaho.platform.util.logging.Logger;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Collections;
import java.util.LinkedList;
import java.util.Map;
import java.util.Properties;

import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class PentahoSystemTest {
  private final String testSystemPropertyName = "testSystemPropertyName";
  private final String testXMLValue = "testXMLValue";
  private final String testPropertyValue = "testPropertyValue";

  private IPentahoSession session;

  private IPentahoObjectFactory pentahoObjectFactory;

  private ByteArrayOutputStream baos;
  private PrintStream oldOut;

  @Before
  public void setUp() {
    baos = new ByteArrayOutputStream();
    oldOut = System.out;
    System.setOut( new PrintStream( baos ) );

    session = mock( IPentahoSession.class );
    PentahoSessionHolder.setSession( session );
  }

  @After
  public void tearDown() {
    System.setOut( oldOut );
    PentahoSystem.deregisterObjectFactory( pentahoObjectFactory );
    PentahoSystem.setSessionStartupActions( null );
    PentahoSystem.shutdown();
    System.clearProperty( testSystemPropertyName );
  }

  @Test
  public void testSessionStartup() throws ObjectFactoryException {
    int oldLogLevel = Logger.getLogLevel();
    Logger.setLogLevel( ILogger.TRACE );

    final ISolutionEngine engine = mock( ISolutionEngine.class );
    pentahoObjectFactory = mock( IPentahoObjectFactory.class );
    when( pentahoObjectFactory.objectDefined( anyString() ) ).thenReturn( true );
    when( pentahoObjectFactory.get( this.anyClass(), anyString(), any( IPentahoSession.class ) ) ).thenAnswer( invocation -> engine );
    PentahoSystem.registerObjectFactory( pentahoObjectFactory );

    ISessionStartupAction action = mock( ISessionStartupAction.class );
    when( action.getActionOutputScope() ).thenReturn( PentahoSystem.SCOPE_SESSION );
    when( action.getSessionType() ).thenReturn( session.getClass().getName() );

    when( session.isAuthenticated() ).thenReturn( true );

    PentahoSystem.setSessionStartupActions( Collections.singletonList( action ) );
    PentahoSystem.sessionStartup( session, null );

    System.out.flush();

    assertNotNull( baos );
    assertTrue( baos.toString().contains( "Process session startup actions" ) );

    Logger.setLogLevel( oldLogLevel );
  }
  /**
   * When there are settings in pentaho.xml, we should use it overwriting properties file
   */
  @Test
  public void testInitXMLFactoriesXMLTest() throws Exception {
    initXMLFactories( true );
    assertEquals( testXMLValue, System.getProperty( testSystemPropertyName ) );
  }

  /**
   * Use properties file when no settings in pentaho.xml
   */
  @Test
  public void testInitXMLFactoriesPropertiesTest() throws Exception {
    initXMLFactories( false );
    assertEquals( testPropertyValue, System.getProperty( testSystemPropertyName ) );
  }

  private void initXMLFactories( boolean factoriesInPentahoXML ) throws Exception {
    // mock pentaho.xml
    final ISystemSettings settingsService = mock( ISystemSettings.class );
    if ( factoriesInPentahoXML ) {
      final Node testNode = mock( Node.class );
      final Node testNodeName = mock( Node.class );
      when( testNodeName.getText() ).thenReturn( testSystemPropertyName );
      when( testNode.selectSingleNode( eq( "@name" ) ) ).thenReturn( testNodeName );
      final Node testNodeImplementation = mock( Node.class );
      when( testNodeImplementation.getText() ).thenReturn( testXMLValue );
      when( testNode.selectSingleNode( eq( "@implementation" ) ) ).thenReturn( testNodeImplementation );
      when( settingsService.getSystemSettings( "xml-factories/factory-impl" ) ).thenReturn( new LinkedList<Node>() {
        {
          add( testNode );
        } } );
    } else {
      when( settingsService.getSystemSettings(  "xml-factories/factory-impl" ) ).thenReturn( new LinkedList<Node>() );
    }
    when( settingsService.getSystemSetting( anyString(), anyString() ) ).thenReturn( "" );

    PentahoSystem.setSystemSettingsService( settingsService );

    // mock java-system-properties.properties
    final IPentahoObjectFactory objectFactory = mock( IPentahoObjectFactory.class );
    final ISystemConfig systemConfig = mock( ISystemConfig.class );
    final IConfiguration configuration = mock( IConfiguration.class );
    when( configuration.getProperties() ).thenReturn( new Properties() { {
        setProperty( testSystemPropertyName, testPropertyValue );
      } } );
    when( systemConfig.getConfiguration( eq( PentahoSystem.JAVA_SYSTEM_PROPERTIES ) ) ).thenReturn( configuration );

    when( objectFactory.objectDefined( eq( ISystemConfig.class ) ) ).thenReturn( true );
    final IPentahoObjectReference pentahoObjectReference = mock( IPentahoObjectReference.class );
    when( pentahoObjectReference.getObject() ).thenReturn( systemConfig );
    when( objectFactory.getObjectReferences( eq( ISystemConfig.class ), any( IPentahoSession.class ),
        nullable( Map.class ) ) ).thenReturn( new LinkedList() { {
            add( pentahoObjectReference );
          } } );

    PentahoSystem.registerObjectFactory( objectFactory );

    PentahoSystem.init();
  }

  private Class<?> anyClass() {
    return argThat( new AnyClassMatcher() );
  }

  private static class AnyClassMatcher implements ArgumentMatcher<Class<?>> {
    @Override
    public boolean matches( Class<?> arg ) {
      // We return true, because we want to acknowledge all class types
      return true;
    }
  }

  /**
   * CWBA-759: the system identity has exactly the roles SecurityHelper#runAsSystem gives it (the user role list
   * service's), and nothing beyond them: not acl-voter/admin-role as well.
   */
  @Test
  public void theSystemIdentityHasTheUsersRolesAndNothingMore() {
    org.pentaho.platform.api.engine.IUserRoleListService userRoles =
      mock( org.pentaho.platform.api.engine.IUserRoleListService.class );
    when( userRoles.getRolesForUser( null, "admin" ) ).thenReturn( java.util.Arrays.asList( "Authenticated", "Administrator" ) );
    assertEquals( java.util.Arrays.asList( "Authenticated", "Administrator" ),
      names( PentahoSystem.systemAuthorities( "admin", "Admin", userRoles ) ) );
  }

  @Test
  public void beforeTheUserRoleListServiceExistsOnlyTheAdminRole() {
    assertEquals( java.util.Arrays.asList( "Admin" ), names( PentahoSystem.systemAuthorities( "admin", "Admin", null ) ) );
  }

  /** CWBA-759: the roles are read with the system session in place; reading them needs its tenant. */
  @Test
  public void theRolesAreReadWithTheSystemSessionInPlace() throws Exception {
    final org.pentaho.platform.api.engine.IUserRoleListService userRoles =
      mock( org.pentaho.platform.api.engine.IUserRoleListService.class );
    final String[] seen = new String[ 1 ];
    when( userRoles.getRolesForUser( null, "admin" ) ).thenAnswer( invocation -> {
      IPentahoSession current = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
      seen[ 0 ] = current == null ? null : current.getName();
      return java.util.Arrays.asList( "Authenticated", "Administrator" );
    } );
    IPentahoSession before = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    java.util.List<String> during = PentahoSystem.asSystem( "admin", "Admin", userRoles, () -> {
      java.util.List<String> names = new java.util.ArrayList<>();
      for ( org.springframework.security.core.GrantedAuthority a
        : org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getAuthorities() ) {
        names.add( a.getAuthority() );
      }
      return names;
    } );
    assertEquals( "admin", seen[ 0 ] );
    assertEquals( java.util.Arrays.asList( "Authenticated", "Administrator" ), during );
    assertSame( before, org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() );
  }

  /** CWBA-789: the start-up identity is the system, under the administrator's name all the same. */
  @Test
  public void theStartUpIdentitySessionIsMarkedAsTheSystem() throws Exception {
    IPentahoSession before = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    String during = PentahoSystem.asSystem( "admin", "Admin", null, () -> {
      IPentahoSession s = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
      return s.getName() + " " + SystemSessions.isSystem( s );
    } );
    assertEquals( "admin true", during );
    assertFalse( SystemSessions.isSystem( before ) );
  }

  @Test
  public void aServiceThatFailsOrKnowsNoRolesLeavesOnlyTheAdminRole() {
    org.pentaho.platform.api.engine.IUserRoleListService failing =
      mock( org.pentaho.platform.api.engine.IUserRoleListService.class );
    when( failing.getRolesForUser( null, "admin" ) ).thenThrow( new IllegalStateException( "not started" ) );
    assertEquals( java.util.Arrays.asList( "Admin" ), names( PentahoSystem.systemAuthorities( "admin", "Admin", failing ) ) );

    org.pentaho.platform.api.engine.IUserRoleListService none =
      mock( org.pentaho.platform.api.engine.IUserRoleListService.class );
    when( none.getRolesForUser( null, "admin" ) ).thenReturn( Collections.emptyList() );
    assertEquals( java.util.Arrays.asList( "Admin" ), names( PentahoSystem.systemAuthorities( "admin", "Admin", none ) ) );
  }

  private static java.util.List<String> names(
    java.util.List<org.springframework.security.core.GrantedAuthority> authorities ) {
    java.util.List<String> out = new java.util.ArrayList<>();
    for ( org.springframework.security.core.GrantedAuthority a : authorities ) {
      out.add( a.getAuthority() );
    }
    return out;
  }
}
