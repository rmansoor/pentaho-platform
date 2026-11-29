/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;

import org.apache.jackrabbit.api.security.JackrabbitAccessControlList;
import org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoMagicAces;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoAuthenticationConfiguration;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource;
import org.pentaho.platform.security.policy.rolebased.AbstractJcrBackedRoleBindingDao;
import org.pentaho.platform.security.userroledao.DefaultTenantedPrincipleNameResolver;

/**
 * The platform's session support on the Oak backend (CWBA-121): magic ACEs from role bindings, and owners stored
 * without a tenant.
 */
@SuppressWarnings( "nls" )
public class PlatformOnOakTest {

  private static final String TOKEN = "ZchBOvP8q9FQ";

  private static final String HOME = "/pentaho/acme/home/suzy";

  /** Owner stored without a tenant ("suzy"): not a known principal, so no owner entry, as on Jackrabbit 2. */
  private static final String LEGACY = "/pentaho/acme/home/legacy";

  private OakRepositoryBackend backend;

  private javax.jcr.Repository repository;

  private final List<String> roleBindingSessions = new ArrayList<>();

  @Before
  public void setUp() throws Exception {
    Map<String, Set<String>> users = new HashMap<>();
    users.put( "admin-/pentaho/acme", new HashSet<>( Arrays.asList( "Administrator_/pentaho/acme",
      "Authenticated_/pentaho/acme" ) ) );
    users.put( "suzy-/pentaho/acme", new HashSet<>( Arrays.asList( "Authenticated_/pentaho/acme" ) ) );
    users.put( "pat-/pentaho/acme", new HashSet<>( Arrays.asList( "Authenticated_/pentaho/acme" ) ) );
    PentahoPrincipalSource source = new PentahoPrincipalSource() {
      @Override
      public Kind kind( String name ) {
        return users.containsKey( name ) ? Kind.USER : name.contains( "_/" ) ? Kind.ROLE : Kind.UNKNOWN;
      }

      @Override
      public Set<String> roles( String user ) {
        return users.getOrDefault( user, Collections.emptySet() );
      }
    };

    // role bindings as the DAO reports them; it records whose session it was given
    AbstractJcrBackedRoleBindingDao dao = mock( AbstractJcrBackedRoleBindingDao.class );
    when( dao.getBoundLogicalRoleNames( any( Session.class ), any( ITenant.class ), anyList() ) ).thenAnswer( c -> {
      roleBindingSessions.add( c.<Session>getArgument( 0 ).getUserID() );
      List<String> roles = c.getArgument( 2 );
      return roles.contains( "Administrator" ) ? Arrays.asList( "org.pentaho.security.administerSecurity" )
        : Collections.emptyList();
    } );

    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-platform-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    backend.setPrincipalSource( source );
    backend.setPreAuthenticationTokens( TOKEN );
    backend.setSessionSupport( new PlatformSessionSupport( PentahoMagicAces.loadRules(),
      new DefaultTenantedPrincipleNameResolver(),
      new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER ),
      new RoleBindingLogicalRoleResolver( dao, backend::loginAsAdmin ) ) );
    repository = backend.start();

    Session admin = backend.loginAsAdmin();
    try {
      admin.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
      Node n = admin.getRootNode();
      for ( String name : HOME.substring( 1 ).split( "/" ) ) {
        n = n.addNode( name, "nt:unstructured" );
      }
      n.getParent().addNode( "legacy", "nt:unstructured" );
      admin.save();
      AccessControlManager acm = admin.getAccessControlManager();
      ownerOnly( acm, HOME, "suzy-/pentaho/acme" );
      ownerOnly( acm, LEGACY, "suzy" );
      admin.save();
    } finally {
      admin.logout();
    }
    roleBindingSessions.clear();
  }

  @After
  public void tearDown() {
    backend.stop();
  }

  /** A non-inheriting Pentaho ACL with only its metadata entry: only the owner (and magic ACEs) can get in. */
  private static void ownerOnly( AccessControlManager acm, String path, String owner ) throws Exception {
    JackrabbitAccessControlList list = AccessControlUtils.getAccessControlList( acm, path );
    for ( AccessControlEntry e : list.getAccessControlEntries() ) {
      list.removeAccessControlEntry( e );
    }
    list.addEntry( new PrincipalImpl( "org.pentaho.jcr:" + owner + ":false" ),
      new Privilege[] { acm.privilegeFromName( "jcr:retentionManagement" ) }, true );
    acm.setPolicy( path, list );
  }

  private boolean canSee( String user ) throws Exception {
    return canSee( user, HOME );
  }

  private boolean canSee( String user, String path ) throws Exception {
    SimpleCredentials creds = new SimpleCredentials( user, "ingnored".toCharArray() );
    creds.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE, TOKEN );
    Session s = repository.login( creds );
    try {
      return s.nodeExists( path );
    } finally {
      s.logout();
    }
  }

  @Test
  public void magicAcesAndOwnersComeFromThePlatform() throws Exception {
    assertTrue( "the owner", canSee( "suzy-/pentaho/acme" ) );
    assertFalse( "owner stored without a tenant is not a known principal: no owner entry (as on Jackrabbit 2)",
      canSee( "suzy-/pentaho/acme", LEGACY ) );
    assertTrue( "but the tenant admin's magic ACE still applies", canSee( "admin-/pentaho/acme", LEGACY ) );
    assertTrue( "tenant admin: magic ACE from the administerSecurity binding", canSee( "admin-/pentaho/acme" ) );
    assertFalse( "neither owner nor bound to a magic ACE", canSee( "pat-/pentaho/acme" ) );
    assertFalse( "role bindings were looked up", roleBindingSessions.isEmpty() );
    for ( String user : roleBindingSessions ) {
      assertEquals( "role bindings are read as the repository admin, never with the user's own session",
        OakRepositoryBackend.DEFAULT_ADMIN_ID, user );
    }
  }
}
