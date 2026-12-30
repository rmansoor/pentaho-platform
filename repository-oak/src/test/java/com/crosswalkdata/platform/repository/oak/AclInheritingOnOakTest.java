/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository.oak;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileAclUtils;
import org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils;
import org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.PlatformSessionSupport;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.RoleBindingLogicalRoleResolver;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoMagicAces;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoAuthenticationConfiguration;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource;
import org.pentaho.platform.repository2.unified.webservices.RepositoryFileAclAdapter;
import org.pentaho.platform.security.policy.rolebased.AbstractJcrBackedRoleBindingDao;
import org.pentaho.platform.security.userroledao.DefaultTenantedPrincipleNameResolver;

/**
 * CWBA-958: a shared folder can be put back to inheriting its parent's permissions, through the same ACL update the
 * REST ACL endpoint uses, and on Oak it then really takes the parent's entries.
 */
@SuppressWarnings( "nls" )
public class AclInheritingOnOakTest {

  private static final String TOKEN = "Kq3vT0aLw8Rz";

  private static final String SUZY = "suzy-/pentaho/acme";

  private static final String PAT = "pat-/pentaho/acme";

  private static final String ADMIN = "admin-/pentaho/acme";

  private static final String AUTHENTICATED = "Authenticated_/pentaho/acme";

  private static final String PARENT = "/pentaho/acme/public";

  private static final String FOLDER = PARENT + "/qa_inh";

  private OakRepositoryBackend backend;

  private javax.jcr.Repository repository;

  private Object savedUserNames;

  private Object savedRoleNames;

  @Before
  public void setUp() throws Exception {
    Map<String, Set<String>> users = new HashMap<>();
    users.put( ADMIN, new HashSet<>( Arrays.asList( "Administrator_/pentaho/acme", AUTHENTICATED ) ) );
    users.put( SUZY, new HashSet<>( Collections.singletonList( AUTHENTICATED ) ) );
    users.put( PAT, new HashSet<>( Collections.singletonList( AUTHENTICATED ) ) );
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
    AbstractJcrBackedRoleBindingDao bindings = mock( AbstractJcrBackedRoleBindingDao.class );
    when( bindings.getBoundLogicalRoleNames( any( Session.class ), any( ITenant.class ), anyList() ) )
      .thenReturn( Collections.emptyList() );

    // the names the ACL utilities tenant, as the platform's beans would give them
    savedUserNames = swap( "userNameUtils", new DefaultTenantedPrincipleNameResolver() );
    savedRoleNames = swap( "roleNameUtils",
      new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER ) );

    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-acl-inheriting-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    backend.setPrincipalSource( source );
    backend.setPreAuthenticationTokens( TOKEN );
    backend.setSessionSupport( new PlatformSessionSupport( PentahoMagicAces.loadRules(),
      new DefaultTenantedPrincipleNameResolver(),
      new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER ),
      new RoleBindingLogicalRoleResolver( bindings, backend::loginAsAdmin ) ) );
    repository = backend.start();

    Session admin = backend.loginAsAdmin();
    try {
      javax.jcr.NamespaceRegistry ns = admin.getWorkspace().getNamespaceRegistry();
      ns.registerNamespace( "pho", PentahoJcrConstants.PHO_NS );
      ns.registerNamespace( "pho_nt", PentahoJcrConstants.PHO_NT_NS );
      ns.registerNamespace( "pho_mix", PentahoJcrConstants.PHO_MIX_NS );
      Node n = admin.getRootNode();
      for ( String name : FOLDER.substring( 1 ).split( "/" ) ) {
        n = n.addNode( name, "nt:unstructured" );
      }
      admin.save();
      // the parent: its own entries, everyone signed in may read
      update( admin, PARENT, acl( admin, PARENT, false ).ace( new RepositoryFileSid( AUTHENTICATED,
        RepositoryFileSid.Type.ROLE ), EnumSet.of( RepositoryFilePermission.READ ) ) );
      // the folder starts out inheriting, as a new folder does
      update( admin, FOLDER, acl( admin, FOLDER, true ) );
    } finally {
      admin.logout();
    }
  }

  @After
  public void tearDown() throws Exception {
    backend.stop();
    swap( "userNameUtils", savedUserNames );
    swap( "roleNameUtils", savedRoleNames );
  }

  @Test
  public void aSharedFolderCanInheritAgain() throws Exception {
    Session admin = backend.loginAsAdmin();
    try {
      assertTrue( "a new folder inherits", read( admin, FOLDER ).isEntriesInheriting() );
      assertTrue( "and so everyone signed in sees it", canSee( PAT ) );

      // shared with suzy alone: its own entries, inheriting off
      update( admin, FOLDER, acl( admin, FOLDER, false ).ace( new RepositoryFileSid( SUZY ),
        EnumSet.of( RepositoryFilePermission.READ ) ) );
      assertFalse( read( admin, FOLDER ).isEntriesInheriting() );
      assertTrue( canSee( SUZY ) );
      assertFalse( "no longer takes the parent's entries", canSee( PAT ) );

      // back to inheriting the way the REST API gets it: what a GET gave, inheriting switched on, entries still in it
      RepositoryFileAclAdapter adapter = new RepositoryFileAclAdapter();
      RepositoryFileAclDto sent = adapter.marshal( read( admin, FOLDER ) );
      sent.setEntriesInheriting( true );
      JcrRepositoryFileAclUtils.updateAcl( admin, adapter.unmarshal( sent ) );
      admin.save();
      RepositoryFileAcl back = read( admin, FOLDER );
      assertTrue( "stored as inheriting", back.isEntriesInheriting() );
      assertEquals( "its own entries are dropped", 0, back.getAces().size() );
      assertTrue( "the parent's entries apply again", canSee( PAT ) );
      assertTrue( canSee( SUZY ) );

      // and it can be shared again after that
      update( admin, FOLDER, acl( admin, FOLDER, false ).ace( new RepositoryFileSid( SUZY ),
        EnumSet.of( RepositoryFilePermission.READ ) ) );
      assertFalse( read( admin, FOLDER ).isEntriesInheriting() );
      assertFalse( canSee( PAT ) );
    } finally {
      admin.logout();
    }
  }

  private static RepositoryFileAcl.Builder acl( Session session, String path, boolean inheriting ) throws Exception {
    return new RepositoryFileAcl.Builder( session.getNode( path ).getIdentifier(), new RepositoryFileSid( ADMIN ) )
      .entriesInheriting( inheriting );
  }

  private static void update( Session session, String path, RepositoryFileAcl.Builder acl ) throws Exception {
    JcrRepositoryFileAclUtils.updateAcl( session, acl.build() );
    session.save();
  }

  private static RepositoryFileAcl read( Session session, String path ) throws Exception {
    session.refresh( false );
    return JcrRepositoryFileAclUtils.getAcl( session, new PentahoJcrConstants( session ),
      session.getNode( path ).getIdentifier() );
  }

  private boolean canSee( String user ) throws Exception {
    SimpleCredentials creds = new SimpleCredentials( user, "ignored".toCharArray() );
    creds.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE, TOKEN );
    Session s = repository.login( creds );
    try {
      return s.nodeExists( FOLDER );
    } finally {
      s.logout();
    }
  }

  private static Object swap( String field, Object value ) throws Exception {
    Field f = JcrTenantUtils.class.getDeclaredField( field );
    f.setAccessible( true );
    Object old = f.get( null );
    f.set( null, value );
    return old;
  }
}
