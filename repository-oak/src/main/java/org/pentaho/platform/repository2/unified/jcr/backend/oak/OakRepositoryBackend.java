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

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import java.util.ArrayList;
import java.util.List;

import javax.jcr.Repository;
import javax.sql.DataSource;

import org.apache.jackrabbit.api.JackrabbitRepository;
import org.apache.jackrabbit.oak.Oak;
import org.apache.jackrabbit.oak.jcr.Jcr;
import org.apache.jackrabbit.oak.plugins.document.DocumentNodeStore;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBDocumentNodeStoreBuilder;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBOptions;
import org.apache.jackrabbit.oak.security.internal.SecurityProviderBuilder;
import org.apache.jackrabbit.oak.spi.security.ConfigurationParameters;
import org.apache.jackrabbit.oak.spi.security.SecurityProvider;
import org.apache.jackrabbit.oak.security.authentication.AuthenticationConfigurationImpl;
import org.apache.jackrabbit.oak.security.authentication.token.TokenConfigurationImpl;
import org.apache.jackrabbit.oak.security.principal.PrincipalConfigurationImpl;
import org.apache.jackrabbit.oak.security.privilege.PrivilegeConfigurationImpl;
import org.apache.jackrabbit.oak.security.user.UserConfigurationImpl;
import org.apache.jackrabbit.oak.spi.security.user.UserConstants;
import org.apache.jackrabbit.oak.spi.xml.ImportBehavior;
import org.apache.jackrabbit.oak.spi.xml.ProtectedItemImporter;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAuthorizationConfiguration;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoSessionSupport;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoAuthenticationConfiguration;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalConfiguration;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalProvider;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource;
import org.pentaho.platform.repository2.unified.jcr.backend.RepositoryBackend;

/**
 * The Jackrabbit Oak backend (CWBA-119), on one of two stores:
 * <ul>
 * <li>{@code document} (default): a {@link DocumentNodeStore} on a relational database, documents and binaries both
 * through the given {@link DataSource} (PostgreSQL, Oracle, SQL Server, MySQL, DB2, H2; not HSQLDB). Several servers
 * can share it (clusterId);</li>
 * <li>{@code segment}: Oak's file store (TarMK) in a directory, for one server without an external database, as the
 * bundled server (CWBA-178).</li>
 * </ul>
 * Access decisions follow Pentaho's ACL rules ({@link PentahoAuthorizationConfiguration}, CWBA-120), with magic ACEs
 * and tenant-qualified owners from a {@link PentahoSessionSupport} (CWBA-121).
 */
public class OakRepositoryBackend implements RepositoryBackend {

  public static final String NAME = "oak";

  /**
   * Where Jackrabbit 2 keeps users and groups, so where Pentaho's are after a migration. Oak's own defaults
   * (/home/users, /home/groups) would make Oak reject every migrated user (OakConstraint0029).
   */
  public static final String JACKRABBIT2_USERS_PATH = "/rep:security/rep:authorizables/rep:users";

  public static final String JACKRABBIT2_GROUPS_PATH = "/rep:security/rep:authorizables/rep:groups";

  private String usersPath = JACKRABBIT2_USERS_PATH;

  private String groupsPath = JACKRABBIT2_GROUPS_PATH;

  private PentahoSessionSupport sessionSupport = PentahoSessionSupport.NONE;

  /** repository.xml's adminId: the repository admin Pentaho logs in as. */
  public static final String DEFAULT_ADMIN_ID = "pentahoRepoAdmin";

  private PentahoPrincipalSource principalSource;

  private List<String> preAuthenticationTokens = new ArrayList<>();

  private String adminId = DEFAULT_ADMIN_ID;

  private DataSource dataSource;

  private String tablePrefix = "";

  private org.springframework.core.io.Resource jackrabbit2Home;

  private boolean allowEmptyOverJackrabbit2;

  private int clusterId;

  private org.apache.jackrabbit.oak.spi.state.NodeStore nodeStore;

  /** Releases the store (DocumentNodeStore#dispose, FileStore#close). */
  private Runnable storeDisposer;

  private boolean segmentStore;

  private org.springframework.core.io.Resource segmentDirectory;

  private Repository repository;

  @Override
  public String getName() {
    return NAME;
  }

  /**
   * @param dataSource the database holding the repository's tables (created on first start)
   */
  public void setDataSource( DataSource dataSource ) {
    this.dataSource = dataSource;
  }

  /**
   * @param tablePrefix prepended to Oak's table names, so the repository can share a schema; empty by default
   */
  /**
   * @param jackrabbit2Home the Jackrabbit 2 repository home (jackrabbit/repository): if it holds a repository, a new,
   *                        empty Oak repository is refused (CWBA-179)
   */
  public void setJackrabbit2Home( org.springframework.core.io.Resource jackrabbit2Home ) {
    this.jackrabbit2Home = jackrabbit2Home;
  }

  /**
   * @param allow "true" to start an empty Oak repository even where Jackrabbit 2 data is found (a deliberate fresh
   *              start); anything else, an unresolved placeholder included, keeps the guard on
   */
  public void setAllowEmptyOverJackrabbit2( String allow ) {
    this.allowEmptyOverJackrabbit2 = allow != null && "true".equalsIgnoreCase( allow.trim() );
  }

  /**
   * @param store "segment" for Oak's file store in {@link #setSegmentDirectory}; anything else (an unresolved
   *              placeholder included) the document store on {@link #setDataSource}
   */
  public void setStore( String store ) {
    this.segmentStore = store != null && "segment".equalsIgnoreCase( store.trim() );
  }

  /** @param segmentDirectory where the segment store keeps its files (created if missing) */
  public void setSegmentDirectory( org.springframework.core.io.Resource segmentDirectory ) {
    this.segmentDirectory = segmentDirectory;
  }

  public void setTablePrefix( String tablePrefix ) {
    this.tablePrefix = tablePrefix == null ? "" : tablePrefix.trim();
  }

  /**
   * @param clusterId this server's cluster node id; 0 (the default) lets Oak pick a free one
   */
  public void setClusterId( int clusterId ) {
    if ( clusterId < 0 ) {
      throw new IllegalArgumentException( "clusterId must be 0 (automatic) or positive" );
    }
    this.clusterId = clusterId;
  }

  /**
   * @param usersPath the folder Oak keeps users under; defaults to Jackrabbit 2's
   */
  public void setUsersPath( String usersPath ) {
    this.usersPath = requirePath( usersPath, "usersPath" );
  }

  /**
   * @param groupsPath the folder Oak keeps groups under; defaults to Jackrabbit 2's
   */
  public void setGroupsPath( String groupsPath ) {
    this.groupsPath = requirePath( groupsPath, "groupsPath" );
  }

  private static String requirePath( String path, String name ) {
    if ( path == null || !path.trim().startsWith( "/" ) ) {
      throw new IllegalArgumentException( name + " must be an absolute path" );
    }
    return path.trim();
  }

  /**
   * @param sessionSupport magic ACEs and owner names per session (from the login bridge, CWBA-121); none by default
   */
  public void setSessionSupport( PentahoSessionSupport sessionSupport ) {
    this.sessionSupport = sessionSupport == null ? PentahoSessionSupport.NONE : sessionSupport;
  }

  /**
   * @param principalSource Pentaho's users and roles (Spring Security on a server); with tokens, turns on Pentaho's
   *                        pre-authenticated login (CWBA-121)
   */
  public void setPrincipalSource( PentahoPrincipalSource principalSource ) {
    this.principalSource = principalSource;
  }

  /**
   * @param tokens comma-separated pre-authentication tokens, as repository.xml's preAuthenticationTokens
   */
  public void setPreAuthenticationTokens( String tokens ) {
    preAuthenticationTokens = new ArrayList<>();
    if ( tokens != null ) {
      for ( String t : tokens.split( "," ) ) {
        if ( !t.trim().isEmpty() ) {
          preAuthenticationTokens.add( t.trim() );
        }
      }
    }
  }

  /**
   * @param adminId the user id Pentaho's repository admin logs in with; {@value #DEFAULT_ADMIN_ID} by default
   */
  public void setAdminId( String adminId ) {
    this.adminId = adminId == null || adminId.trim().isEmpty() ? DEFAULT_ADMIN_ID : adminId.trim();
  }

  /**
   * Oak's security with Pentaho's access decisions (CWBA-120), and users and groups where Pentaho keeps them.
   * {@code importBehavior=besteffort}: Pentaho's ACL metadata entry uses a principal name no principal has.
   */
  SecurityProvider securityProvider() {
    PentahoAuthorizationConfiguration authorization = new PentahoAuthorizationConfiguration();
    authorization.setSessionSupport( sessionSupport );
    AuthenticationConfigurationImpl authentication = new AuthenticationConfigurationImpl();
    PrincipalConfigurationImpl principals = new PrincipalConfigurationImpl();
    if ( principalSource != null && !preAuthenticationTokens.isEmpty() ) {
      // Pentaho's sessions: pre-authenticated, with Pentaho's users and roles (CWBA-121)
      PentahoPrincipalProvider pentaho = new PentahoPrincipalProvider( principalSource, adminId );
      PentahoAuthenticationConfiguration pentahoAuthentication =
        new PentahoAuthenticationConfiguration( preAuthenticationTokens, pentaho );
      pentahoAuthentication.setSessionSupport( sessionSupport );
      authentication = pentahoAuthentication;
      principals = new PentahoPrincipalConfiguration( pentaho );
    }
    return SecurityProviderBuilder.newBuilder().with(
      authentication, ConfigurationParameters.EMPTY,
      new PrivilegeConfigurationImpl(), ConfigurationParameters.EMPTY,
      // Oak's own admin user gets no password: Pentaho never logs in as it (its repository admin is adminId, through
      // the Pentaho login), so a well-known one (admin/admin) would only be a way in
      new UserConfigurationImpl(), ConfigurationParameters.of( java.util.Map.of(
        UserConstants.PARAM_USER_PATH, usersPath, UserConstants.PARAM_GROUP_PATH, groupsPath,
        UserConstants.PARAM_OMIT_ADMIN_PW, Boolean.TRUE ) ),
      authorization, ConfigurationParameters.of( ProtectedItemImporter.PARAM_IMPORT_BEHAVIOR,
        ImportBehavior.NAME_BESTEFFORT ),
      principals, ConfigurationParameters.EMPTY,
      new TokenConfigurationImpl(), ConfigurationParameters.EMPTY ).build();
  }

  @Override
  public synchronized Repository start() throws Exception {
    if ( nodeStore != null ) {
      throw new IllegalStateException( "The Oak repository is already started" );
    }
    org.apache.jackrabbit.oak.spi.state.NodeStore store = openStore();
    try {
      refuseEmptyOverJackrabbit2( store );
      // Pentaho's own password hashes are kept as given (CWBA-121)
      repository = new Jcr( new Oak( store ).with( new org.apache.jackrabbit.oak.spi.commit.EditorHook(
        new org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.PentahoPasswordHashHook() ) ) )
        // indexes for Pentaho's queries (CWBA-122); after Oak's initial content, which makes /oak:index
        .with( new PentahoIndexInitializer() )
        // lock owner info and checkin dates, as Jackrabbit 2 kept them (CWBA-122); after Oak's version hook
        .with( new org.apache.jackrabbit.oak.spi.commit.EditorHook(
          new org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.PentahoIntendedValuesHook() ) )
        .with( securityProvider() ).createRepository();
    } catch ( Exception | Error e ) {
      storeDisposer.run();
      storeDisposer = null;
      throw e;
    }
    nodeStore = store;
    ensureRootAcl();
    ensureUserStoreAcl();
    removeOakAdminPassword();
    // session support that needs admin sessions (role bindings for magic ACEs) gets them now
    if ( sessionSupport instanceof org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.AdminSessionAware
      && principalSource != null && !preAuthenticationTokens.isEmpty() ) {
      ( (org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.AdminSessionAware) sessionSupport )
        .setAdminSessions( this::loginAsAdmin );
    }
    return repository;
  }

  /** Opens the configured store and sets {@link #storeDisposer}. */
  private org.apache.jackrabbit.oak.spi.state.NodeStore openStore() throws Exception {
    if ( segmentStore ) {
      if ( segmentDirectory == null ) {
        throw new IllegalStateException( "The Oak segment store needs a segmentDirectory" );
      }
      java.io.File dir = segmentDirectory.getFile();
      if ( !dir.isDirectory() && !dir.mkdirs() ) {
        throw new IllegalStateException( "Cannot create the Oak segment store directory " + dir );
      }
      org.apache.jackrabbit.oak.segment.file.FileStore fileStore =
        org.apache.jackrabbit.oak.segment.file.FileStoreBuilder.fileStoreBuilder( dir ).build();
      storeDisposer = fileStore::close;
      try {
        return org.apache.jackrabbit.oak.segment.SegmentNodeStoreBuilders.builder( fileStore ).build();
      } catch ( RuntimeException | Error e ) {
        fileStore.close();
        throw e;
      }
    }
    if ( dataSource == null ) {
      throw new IllegalStateException( "The Oak backend needs a dataSource" );
    }
    requireSupportedDatabase();
    RDBOptions options = new RDBOptions().tablePrefix( tablePrefix );
    RDBDocumentNodeStoreBuilder builder =
      RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder().setRDBConnection( dataSource, options );
    if ( clusterId > 0 ) {
      builder.setClusterId( clusterId );
    }
    DocumentNodeStore store = builder.build();
    storeDisposer = store::dispose;
    return store;
  }

  /**
   * Logs in as Pentaho's repository admin, the way Pentaho does (pre-authentication token): full access, and Oak's own
   * permission provider. For platform code that must read the repository while a user's session is being set up
   * (role bindings for magic ACEs, CWBA-121). Needs the Pentaho login (principal source and tokens).
   */
  public javax.jcr.Session loginAsAdmin() throws javax.jcr.RepositoryException {
    if ( repository == null ) {
      throw new IllegalStateException( "The Oak repository is not started" );
    }
    if ( principalSource == null || preAuthenticationTokens.isEmpty() ) {
      throw new IllegalStateException( "The Pentaho login is not configured" );
    }
    javax.jcr.SimpleCredentials credentials = new javax.jcr.SimpleCredentials( adminId, new char[ 0 ] );
    credentials.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE,
      preAuthenticationTokens.get( 0 ) );
    return repository.login( credentials );
  }

  /**
   * The root ACL Jackrabbit 2 gave a new repository (ACLProvider#initRootACL, then PentahoACLProvider#updateRootAcl):
   * {@code administrators} all, {@code everyone} read and read access control. Without it no session can even read
   * the root. Only set on a repository whose root has no ACL yet; a migrated one brings its own.
   */
  /**
   * CWBA-179: an install upgraded to backend=oak whose content is still in Jackrabbit 2 would otherwise come up with a
   * new, empty Oak repository, which looks like data loss. Refused when the Oak store holds no repository yet and
   * Jackrabbit 2 data is found: a repository in the Jackrabbit 2 home, or Jackrabbit 2's tables in the database.
   */
  void refuseEmptyOverJackrabbit2( org.apache.jackrabbit.oak.spi.state.NodeStore store ) throws Exception {
    if ( allowEmptyOverJackrabbit2 || store.getRoot().hasChildNode( "jcr:system" ) ) {
      return;
    }
    String found = jackrabbit2Data();
    if ( found != null ) {
      throw new IllegalStateException( "The Oak repository is empty, but a Jackrabbit 2 repository exists (" + found
        + "). Move its content with the migration tool (repository-oak-migration), or keep backend=jackrabbit2 in "
        + "repository.spring.properties. To start an empty Oak repository anyway, set "
        + "oak.allowEmptyOverJackrabbit2=true there." );
    }
  }

  /** Where Jackrabbit 2 data was found, or null. */
  String jackrabbit2Data() throws Exception {
    if ( jackrabbit2Home != null && jackrabbit2Home.exists() ) {
      java.io.File workspaces = new java.io.File( jackrabbit2Home.getFile(), "workspaces" );
      java.io.File[] found = workspaces.listFiles( f -> new java.io.File( f, "workspace.xml" ).isFile() );
      if ( found != null && found.length > 0 ) {
        return "workspaces in " + jackrabbit2Home.getFile().getAbsolutePath();
      }
    }
    if ( dataSource == null ) {
      return null;
    }
    // Jackrabbit 2's bundle persistence keeps <prefix>BUNDLE with <prefix>REFS (default_, version_, security_), in the
    // repository's own schema; a lone *_BUNDLE table, or one in another schema of a shared database, is not it
    java.util.Set<String> names = new java.util.HashSet<>();
    try ( java.sql.Connection connection = dataSource.getConnection();
          java.sql.ResultSet tables = connection.getMetaData().getTables( connection.getCatalog(),
            schemaOf( connection ), "%", new String[] { "TABLE" } ) ) {
      while ( tables.next() ) {
        String name = tables.getString( "TABLE_NAME" );
        if ( name != null ) {
          names.add( name.toUpperCase( java.util.Locale.ROOT ) );
        }
      }
    }
    for ( String name : names ) {
      if ( name.endsWith( "BUNDLE" ) && names.contains( name.substring( 0, name.length() - "BUNDLE".length() )
        + "REFS" ) ) {
        return "table " + name;
      }
    }
    return null;
  }

  /** The connection's schema, or null where the driver has none (then the catalog limits the search). */
  private static String schemaOf( java.sql.Connection connection ) {
    try {
      return connection.getSchema();
    } catch ( java.sql.SQLException | AbstractMethodError e ) {
      return null;
    }
  }

  /**
   * Oak's RDB store does not know HSQLDB (the bundled server's default for jdbc/jackrabbit): it falls back to default
   * settings and then fails with "Unable to write format version". Say what is wrong instead.
   */
  private void requireSupportedDatabase() throws java.sql.SQLException {
    String product;
    try ( java.sql.Connection connection = dataSource.getConnection() ) {
      product = connection.getMetaData().getDatabaseProductName();
    }
    if ( product != null && product.toUpperCase( java.util.Locale.ROOT ).contains( "HSQL" ) ) {
      throw new IllegalStateException( "The Oak repository cannot be stored in " + product + " (jdbc/jackrabbit). Use "
        + "H2, PostgreSQL, MySQL, Oracle, SQL Server or DB2, or backend=jackrabbit2 in repository.spring.properties" );
    }
  }

  /**
   * A session with Oak's system subject: full access, no user. For maintenance (tools, tests); Pentaho's own sessions
   * go through the Pentaho login.
   */
  public javax.jcr.Session loginAsSystem() throws javax.jcr.RepositoryException {
    if ( repository == null ) {
      throw new IllegalStateException( "The Oak repository is not started" );
    }
    try {
      return javax.security.auth.Subject.doAs( org.apache.jackrabbit.oak.spi.security.authentication.SystemSubject
        .INSTANCE, (java.security.PrivilegedExceptionAction<javax.jcr.Session>) () -> repository.login( null, null ) );
    } catch ( java.security.PrivilegedActionException e ) {
      throw e.getException() instanceof javax.jcr.RepositoryException
        ? (javax.jcr.RepositoryException) e.getException() : new javax.jcr.RepositoryException( e.getException() );
    }
  }

  /**
   * Repositories made before Oak's admin user went without a password (or by another tool) keep admin/admin: remove
   * it. rep:password is protected, so this edits the node store directly.
   */
  private void removeOakAdminPassword() throws Exception {
    String path;
    javax.jcr.Session system = loginAsSystem();
    try {
      org.apache.jackrabbit.api.security.user.Authorizable admin =
        ( (org.apache.jackrabbit.api.JackrabbitSession) system ).getUserManager()
          .getAuthorizable( UserConstants.DEFAULT_ADMIN_ID );
      if ( admin == null || admin.isGroup() ) {
        return;
      }
      path = admin.getPath();
    } finally {
      system.logout();
    }
    org.apache.jackrabbit.oak.spi.state.NodeBuilder root = nodeStore.getRoot().builder();
    org.apache.jackrabbit.oak.spi.state.NodeBuilder user = root;
    for ( String name : org.apache.jackrabbit.oak.commons.PathUtils.elements( path ) ) {
      user = user.getChildNode( name );
    }
    if ( user.exists() && user.hasProperty( UserConstants.REP_PASSWORD ) ) {
      user.removeProperty( UserConstants.REP_PASSWORD );
      nodeStore.merge( root, org.apache.jackrabbit.oak.spi.commit.EmptyHook.INSTANCE,
        org.apache.jackrabbit.oak.spi.commit.CommitInfo.EMPTY );
    }
  }

  /**
   * Users and groups (password hashes included) are closed to every Pentaho session (security review, CWBA-120): the
   * one entry names "administrators", a group Oak does not have here, so in effect only the admin and system sessions
   * (which bypass ACLs) read them.
   * Without an ACL of its own, /rep:security inherits the root's, which lets everyone read. Pentaho reads users with
   * the admin session (JcrUserRoleDao on adminJcrTemplate) and resolves principals through Spring Security, so no
   * Pentaho session needs to read them. Enforced on every start, whatever ACL the folder had (review of #15).
   */
  private void ensureUserStoreAcl() throws Exception {
    javax.jcr.Session system = loginAsSystem();
    try {
      if ( !system.nodeExists( "/rep:security" ) ) {
        return;
      }
      javax.jcr.security.AccessControlManager acm = system.getAccessControlManager();
      org.apache.jackrabbit.api.security.JackrabbitAccessControlList acl =
        org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils.getAccessControlList( acm,
          "/rep:security" );
      javax.jcr.security.Privilege all = acm.privilegeFromName( javax.jcr.security.Privilege.JCR_ALL );
      javax.jcr.security.AccessControlEntry[] entries = acl.getAccessControlEntries();
      if ( entries.length == 1 && "administrators".equals( entries[ 0 ].getPrincipal().getName() )
        && entries[ 0 ] instanceof org.apache.jackrabbit.api.security.JackrabbitAccessControlEntry
        && ( (org.apache.jackrabbit.api.security.JackrabbitAccessControlEntry) entries[ 0 ] ).isAllow()
        && java.util.Arrays.asList( entries[ 0 ].getPrivileges() ).contains( all ) ) {
        return;
      }
      // whatever it holds (a migrated repository's, an older default): exactly administrators, all
      for ( javax.jcr.security.AccessControlEntry entry : entries ) {
        acl.removeAccessControlEntry( entry );
      }
      acl.addEntry( new org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl( "administrators" ),
        new javax.jcr.security.Privilege[] { all }, true );
      acm.setPolicy( "/rep:security", acl );
      system.save();
    } finally {
      system.logout();
    }
  }

  private void ensureRootAcl() throws Exception {
    javax.jcr.Session system = loginAsSystem();
    try {
      javax.jcr.security.AccessControlManager acm = system.getAccessControlManager();
      if ( acm.getPolicies( "/" ).length > 0 ) {
        return;
      }
      org.apache.jackrabbit.api.security.JackrabbitAccessControlList acl =
        org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils.getAccessControlList( acm, "/" );
      acl.addEntry( new org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl( "administrators" ),
        new javax.jcr.security.Privilege[] { acm.privilegeFromName( javax.jcr.security.Privilege.JCR_ALL ) }, true );
      acl.addEntry( org.apache.jackrabbit.oak.spi.security.principal.EveryonePrincipal.getInstance(),
        new javax.jcr.security.Privilege[] { acm.privilegeFromName( javax.jcr.security.Privilege.JCR_READ ),
          acm.privilegeFromName( javax.jcr.security.Privilege.JCR_READ_ACCESS_CONTROL ) }, true );
      acm.setPolicy( "/", acl );
      system.save();
    } finally {
      system.logout();
    }
  }

  @Override
  public synchronized void stop() {
    try {
      if ( repository instanceof JackrabbitRepository ) {
        ( (JackrabbitRepository) repository ).shutdown();
      }
    } finally {
      repository = null;
      if ( nodeStore != null ) {
        try {
          storeDisposer.run();
        } finally {
          nodeStore = null;
          storeDisposer = null;
        }
      }
    }
  }
}
