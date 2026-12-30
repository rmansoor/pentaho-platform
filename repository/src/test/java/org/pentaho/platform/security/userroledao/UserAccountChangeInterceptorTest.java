/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.userroledao;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoRole;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.AccountChange;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import com.crosswalkdata.platform.security.SystemSessions;
import com.crosswalkdata.platform.security.UserAccountChangeInterceptor;
import org.pentaho.platform.security.userroledao.ws.ProxyPentahoUser;
import org.pentaho.platform.security.userroledao.ws.UserRoleWebService;
import org.pentaho.test.platform.engine.core.MicroPlatform;
import org.springframework.aop.framework.ProxyFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CWBA-836: changes to accounts made through the user and role store reach the published account-change listeners,
 * after they succeed, whichever way they were made (the store itself, the SOAP service; the REST services and user
 * import are covered in extensions).
 */
public class UserAccountChangeInterceptorTest {

  /** Records what it hears. */
  static final class Recorder implements IUserAccountListener {
    final List<AccountChange> heard = new CopyOnWriteArrayList<>();

    @Override
    public void accountChanged( AccountChange change ) {
      heard.add( change );
    }

    String said() {
      List<String> out = new ArrayList<>();
      heard.forEach( c -> out.add( c.getChange() + ":" + c.getUser() + ":" + ( c.getActor() == null ? "-" : c.getActor() ) ) );
      return String.join( ",", out );
    }
  }

  /** Always fails. */
  static final class Failing implements IUserAccountListener {
    @Override
    public void accountChanged( AccountChange change ) {
      throw new IllegalStateException( "listener broken" );
    }
  }

  private final List<IPentahoObjectRegistration> registrations = new ArrayList<>();
  private Recorder recorder;
  private IUserRoleDao target;
  private IUserRoleDao store;
  private MicroPlatform platform;

  @Before
  public void setUp() throws java.io.IOException {
    com.crosswalkdata.platform.security.UserAccountChanges.useCountFile(
      java.nio.file.Files.createTempDirectory( "account-changes" ).resolve( "count" ) );
    platform = new MicroPlatform( "src/test/resources/solution" );
    recorder = new Recorder();
    registrations.add( PentahoSystem.registerObject( recorder ) );
    target = mock( IUserRoleDao.class );
    store = proxied( target );
    PentahoSessionHolder.setSession( new StandaloneSession( "admin" ) );
  }

  @After
  public void tearDown() {
    com.crosswalkdata.platform.security.UserAccountChanges.useCountFile( null );
    registrations.forEach( IPentahoObjectRegistration::remove );
    PentahoSessionHolder.removeSession();
  }

  static IUserRoleDao proxied( IUserRoleDao dao ) {
    ProxyFactory f = new ProxyFactory( dao );
    f.setInterfaces( IUserRoleDao.class );
    f.addAdvice( new UserAccountChangeInterceptor() );
    return (IUserRoleDao) f.getProxy();
  }

  static IPentahoUser user( String name ) {
    IPentahoUser u = mock( IPentahoUser.class );
    when( u.getUsername() ).thenReturn( name );
    return u;
  }

  // ---- what fires

  @Test
  public void aPasswordSetByAnAdministratorFires() {
    store.setPassword( null, "ana", "secret" );
    assertEquals( "PASSWORD_SET:ana:admin", recorder.said() );
    assertFalse( recorder.heard.get( 0 ).isOwn() );
    assertFalse( "never the password", recorder.heard.get( 0 ).toString().contains( "secret" ) );
  }

  @Test
  public void aUsersOwnPasswordChangeSaysSo() {
    PentahoSessionHolder.setSession( new StandaloneSession( "ana" ) );
    store.setPassword( null, "ana", "secret" );
    assertTrue( recorder.heard.get( 0 ).isOwn() );
  }

  @Test
  public void aChangeMadeAsTheSystemForAUserNamesThatUser() {
    // what runAsSystem does: a marked system session that keeps who asked
    StandaloneSession system = SystemSessions.markFor( new StandaloneSession( "admin" ), new StandaloneSession( "ana" ) );
    PentahoSessionHolder.setSession( system );
    store.setPassword( null, "ana", "secret" );
    assertEquals( "PASSWORD_SET:ana:ana", recorder.said() );
    assertTrue( recorder.heard.get( 0 ).isOwn() );
  }

  @Test
  public void aChangeWithNoUserBehindItCountsAsAnAdministrators() {
    PentahoSessionHolder.removeSession();
    store.setPassword( null, "ana", "secret" );
    PentahoSessionHolder.setSession( SystemSessions.mark( new StandaloneSession( "admin" ) ) );
    store.setPassword( null, "ana", "again" );
    assertEquals( "PASSWORD_SET:ana:-,PASSWORD_SET:ana:-", recorder.said() );
    assertFalse( recorder.heard.get( 0 ).isOwn() );
    assertFalse( recorder.heard.get( 1 ).isOwn() );
  }

  @Test
  public void anAttributeOnAUsersSessionCantPassForTheCaller() {
    StandaloneSession plain = new StandaloneSession( "mallory" );
    plain.setAttribute( SystemSessions.class.getName() + ".caller", "ana" );
    assertNull( SystemSessions.callerOf( plain ) );
    PentahoSessionHolder.setSession( plain );
    store.setPassword( null, "ana", "secret" );
    assertEquals( "PASSWORD_SET:ana:mallory", recorder.said() );
  }

  @Test
  public void rolesUsersAndRoleMembersFire() {
    ITenant t = mock( ITenant.class );
    store.setUserRoles( t, "ana", new String[] { "Power User" } );
    store.createUser( t, "bo", "pw", "", new String[ 0 ] );
    store.deleteUser( user( "cy" ) );
    store.createRole( t, "Report Author", "", new String[] { "dee" } );
    assertEquals( "ROLES_CHANGED:ana:admin,CREATED:bo:admin,REMOVED:cy:admin,ROLES_CHANGED:dee:admin", recorder.said() );
  }

  @Test
  public void roleMembersFireOnlyForWhoChanged() {
    ITenant t = mock( ITenant.class );
    List<IPentahoUser> before = List.of( user( "ana" ), user( "bo" ) );
    when( target.getRoleMembers( t, "Report Author" ) ).thenReturn( before );
    store.setRoleMembers( t, "Report Author", new String[] { "ana", "cy" } );
    // ana kept: nothing; cy added and bo taken out: both told
    assertEquals( "ROLES_CHANGED:cy:admin,ROLES_CHANGED:bo:admin", recorder.said() );
  }

  @Test
  public void deletingARoleTellsItsMembers() {
    ITenant t = mock( ITenant.class );
    IPentahoRole role = mock( IPentahoRole.class );
    when( role.getTenant() ).thenReturn( t );
    when( role.getName() ).thenReturn( "Report Author" );
    List<IPentahoUser> members = List.of( user( "ana" ) );
    when( target.getRoleMembers( t, "Report Author" ) ).thenReturn( members );
    store.deleteRole( role );
    assertEquals( "ROLES_CHANGED:ana:admin", recorder.said() );
  }

  @Test
  public void readingFiresNothing() {
    store.getUser( null, "ana" );
    store.getUsers();
    store.getRoleMembers( null, "Report Author" );
    assertEquals( "", recorder.said() );
  }

  // ---- after it succeeds, and never in its way

  @Test
  public void aChangeThatFailsFiresNothing() {
    doThrow( new RuntimeException( "store said no" ) ).when( target ).setPassword( any(), eq( "ana" ), anyString() );
    try {
      store.setPassword( null, "ana", "secret" );
      fail( "the store's error comes through" );
    } catch ( RuntimeException expected ) {
      assertEquals( "store said no", expected.getMessage() );
    }
    assertEquals( "", recorder.said() );
  }

  @Test
  public void aFailingListenerNeitherStopsTheChangeNorTheOthers() {
    registrations.add( 0, PentahoSystem.registerObject( new Failing() ) );
    store.setPassword( null, "ana", "secret" );
    org.mockito.Mockito.verify( target ).setPassword( null, "ana", "secret" );
    assertEquals( "PASSWORD_SET:ana:admin", recorder.said() );
  }

  // ---- the paths

  @Test
  public void theSoapServiceGoesThroughIt() throws Exception {
    platform.defineInstance( "userRoleDaoTxn", store );
    IPentahoUser ana = user( "ana" );
    when( target.getUser( any(), eq( "ana" ) ) ).thenReturn( ana );
    UserRoleWebService soap = new UserRoleWebService() {
      @Override
      protected boolean isAdmin() {
        return true;
      }
    };
    ProxyPentahoUser proxyUser = new ProxyPentahoUser();
    proxyUser.setName( "ana" );
    proxyUser.setPassword( "secret" );
    proxyUser.setDescription( "" );
    soap.updateUser( proxyUser );
    soap.setRoles( proxyUser, new org.pentaho.platform.security.userroledao.ws.ProxyPentahoRole[ 0 ] );
    assertEquals( "PASSWORD_SET:ana:admin,ROLES_CHANGED:ana:admin", recorder.said() );
  }

  @Test
  public void theServerConfigurationPutsItFirstOnBothStores() throws Exception {
    File f = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/repository.spring.xml" );
    assertTrue( f.getAbsolutePath(), f.isFile() );
    DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
    dbf.setNamespaceAware( true );
    Document doc = dbf.newDocumentBuilder().parse( f );
    NodeList beans = doc.getElementsByTagNameNS( "*", "bean" );
    List<String> checked = new ArrayList<>();
    boolean defined = false;
    for ( int i = 0; i < beans.getLength(); i++ ) {
      Element b = (Element) beans.item( i );
      String id = b.getAttribute( "id" );
      if ( "userAccountChangeInterceptor".equals( id ) ) {
        defined = UserAccountChangeInterceptor.class.getName().equals( b.getAttribute( "class" ) );
      }
      if ( "userRoleDaoProxy".equals( id ) || "userRoleDaoTxn".equals( id ) ) {
        NodeList refs = b.getElementsByTagNameNS( "*", "idref" );
        assertTrue( id, refs.getLength() > 0 );
        assertEquals( id + ": outermost, so it runs after the transaction commits", "userAccountChangeInterceptor",
          ( (Element) refs.item( 0 ) ).getAttribute( "bean" ) );
        checked.add( id );
      }
    }
    assertTrue( defined );
    Collections.sort( checked );
    assertEquals( List.of( "userRoleDaoProxy", "userRoleDaoTxn" ), checked );
  }
}
