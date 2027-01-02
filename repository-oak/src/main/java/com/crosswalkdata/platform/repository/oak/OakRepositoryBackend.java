/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository.oak;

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
import com.crosswalkdata.platform.repository.oak.security.PentahoAuthorizationConfiguration;
import com.crosswalkdata.platform.repository.oak.security.PentahoSessionSupport;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoAuthenticationConfiguration;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoPrincipalConfiguration;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoPrincipalProvider;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoPrincipalSource;
import com.crosswalkdata.platform.repository.backend.RepositoryBackend;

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

  private static final org.apache.commons.logging.Log log =
    org.apache.commons.logging.LogFactory.getLog( OakRepositoryBackend.class );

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

  /** Where changes to users and groups go, this server's and other cluster nodes': the server's user caches. */
  private com.crosswalkdata.platform.repository.oak.platform.AuthorizableChangeObserver.Sink authorizableChanges =
    com.crosswalkdata.platform.repository.oak.platform.AuthorizableChangeObserver.USER_CACHES;

  /** Runs {@link #authorizableChanges} off the commit and background-read threads; closed on stop. */
  private org.apache.jackrabbit.oak.spi.commit.BackgroundObserver authorizableObserver;

  private java.util.concurrent.ExecutorService authorizableExecutor;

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

  /** The segment store's files, for compaction (null on the document store). */
  private org.apache.jackrabbit.oak.segment.file.FileStore fileStore;

  /**
   * Garbage collection (CWBA-123): every gcIntervalHours (0: never), keeping gcMaxRevisionAgeHours of history. Null
   * when not configured: then 24 on a single server and off on a cluster node (clusterId set), since Oak's revision
   * and blob GC are meant to run on one node of a shared document store (review of #19).
   */
  private Long gcIntervalHours;

  /** Minutes from start to the first scheduled run: about an hour, so a server restarted nightly still collects. */
  long gcInitialDelayMinutes = 60 + new java.util.Random().nextInt( 31 );

  /** Scheduled runs so far: the segment store compacts its tail daily and fully every seventh run. */
  private int scheduledRuns;

  private long gcMaxRevisionAgeHours = 24;

  private boolean failTraversingQueries;

  /**
   * @param fail "true" to make queries that no index serves fail instead of walking the repository (CWBA-123): to find
   *             unindexed queries in tests; off by default
   */
  public void setFailTraversingQueries( String fail ) {
    this.failTraversingQueries = fail != null && "true".equalsIgnoreCase( fail.trim() );
  }

  /** Tar file size of the segment store in MB (0: Oak's default, 256); small values only for tests. */
  int segmentMaxFileSizeMb;

  private java.util.concurrent.ScheduledExecutorService gcScheduler;

  private final Object gcLock = new Object();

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

  /**
   * @param hours how often garbage collection runs (revision, journal and blob GC on the document store, compaction on
   *              the segment store); 0 turns the schedule off. Default 24; an unresolved placeholder keeps it. On a
   *              cluster sharing a document store, run it on one server only (0 on the others).
   */
  public void setGcIntervalHours( String hours ) {
    long h = hoursOr( hours, -1 );
    this.gcIntervalHours = h < 0 ? null : h;
  }

  /** The interval in effect: as configured, else 24 hours on a single server and none on a cluster node. */
  long effectiveGcIntervalHours() {
    if ( gcIntervalHours != null ) {
      return gcIntervalHours;
    }
    return clusterId > 0 ? 0 : 24;
  }

  /** @param hours how much history garbage collection keeps (old revisions, removed binaries); default 24 */
  public void setGcMaxRevisionAgeHours( String hours ) {
    this.gcMaxRevisionAgeHours = Math.max( 1, hoursOr( hours, 24 ) );
  }

  private static long hoursOr( String hours, long fallback ) {
    try {
      long h = Long.parseLong( hours == null ? "" : hours.trim() );
      return h < 0 ? fallback : h;
    } catch ( NumberFormatException e ) {
      return fallback;
    }
  }

  /** @param segmentDirectory where the segment store keeps its files (created if missing) */
  public void setSegmentDirectory( org.springframework.core.io.Resource segmentDirectory ) {
    this.segmentDirectory = segmentDirectory;
  }

  public void setTablePrefix( String tablePrefix ) {
    this.tablePrefix = tablePrefix == null ? "" : tablePrefix.trim();
  }

  /**
   * What the document store does when renewing its cluster lease comes late (a long pause: suspended VM, sleep, a
   * very long GC). STRICT, Oak's own default, refuses all further access until restart; LENIENT (the default here)
   * still renews it and stops only if another cluster node has taken over this one's cluster id meanwhile; DISABLED
   * never checks (tests only). CWBA-125: a benchmark host asleep for a few minutes left STRICT unusable. A cluster on
   * shared storage that would rather stop than risk two nodes writing as one should choose STRICT.
   */
  private org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode leaseCheckMode =
    org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode.LENIENT;

  /** @param mode STRICT, LENIENT or DISABLED; anything else (an unresolved placeholder) keeps LENIENT */
  public void setLeaseCheckMode( String mode ) {
    try {
      leaseCheckMode = org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode.valueOf(
        mode == null ? "" : mode.trim().toUpperCase( java.util.Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      leaseCheckMode = org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode.LENIENT;
      // an unset property (an unresolved placeholder) is expected; anything else is a mistake worth seeing
      if ( mode != null && !mode.trim().isEmpty() && !mode.trim().startsWith( "${" ) ) {
        log.warn( "oak.leaseCheckMode \"" + mode + "\" is not STRICT, LENIENT or DISABLED: using LENIENT" );
      }
    }
  }

  org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode getLeaseCheckMode() {
    return leaseCheckMode;
  }

  /**
   * The document store's in-memory cache, in MB; 0 keeps Oak's default (256 MB). CWBA-125: a walk over a repository
   * larger than the cache keeps evicting and re-reading documents, so a server with heap to spare and a large
   * repository should raise it. It is capped at a quarter of the heap (see {@link #cappedCacheSizeMb}).
   */
  private int cacheSizeMb;

  /** @param mb the cache size in MB; empty or an unresolved placeholder keeps Oak's default */
  public void setCacheSizeMb( String mb ) {
    String v = mb == null ? "" : mb.trim();
    if ( v.isEmpty() || v.startsWith( "${" ) ) {
      cacheSizeMb = 0;
      return;
    }
    try {
      cacheSizeMb = Math.max( 0, Integer.parseInt( v ) );
    } catch ( NumberFormatException e ) {
      cacheSizeMb = 0;
      log.warn( "oak.cacheSizeMb \"" + mb + "\" is not a number: using Oak's default cache size" );
    }
  }

  int getCacheSizeMb() {
    return cacheSizeMb;
  }

  /** The share of the heap the document store's cache may take, whatever is configured. */
  static final int MAX_CACHE_SHARE_OF_HEAP = 4;

  /**
   * The cache size to use: the configured one, but at most a quarter of the heap (review of #24). Oak takes the
   * configured size as given, so a typo such as 40000 would let its cache grow past the heap and take the server down
   * under load.
   *
   * @param maxHeapBytes {@link Runtime#maxMemory()}; {@link Long#MAX_VALUE} when the heap has no limit
   */
  static int cappedCacheSizeMb( int configuredMb, long maxHeapBytes ) {
    if ( configuredMb <= 0 || maxHeapBytes == Long.MAX_VALUE ) {
      return configuredMb;
    }
    long limitMb = maxHeapBytes / MAX_CACHE_SHARE_OF_HEAP / ( 1024L * 1024L );
    if ( configuredMb <= limitMb ) {
      return configuredMb;
    }
    log.warn( "oak.cacheSizeMb " + configuredMb + " is more than a quarter of the " + maxHeapBytes / ( 1024L * 1024L )
      + " MB heap: using " + limitMb + " MB" );
    return (int) limitMb;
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
  /**
   * Where changes to users and groups are reported (the server's user caches unless set); null reports nowhere. For
   * tests that start more than one backend in one JVM.
   */
  public void setAuthorizableChanges(
    com.crosswalkdata.platform.repository.oak.platform.AuthorizableChangeObserver.Sink sink ) {
    this.authorizableChanges = sink;
  }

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
      Oak oak = new Oak( store );
      if ( authorizableChanges != null ) {
        // user and group changes, this server's and, on a cluster, the other nodes', reach the user caches
        authorizableExecutor = java.util.concurrent.Executors.newSingleThreadExecutor( r -> {
          Thread t = new Thread( r, "oak-user-changes" );
          t.setDaemon( true );
          return t;
        } );
        authorizableObserver = new org.apache.jackrabbit.oak.spi.commit.BackgroundObserver(
          new com.crosswalkdata.platform.repository.oak.platform.AuthorizableChangeObserver( usersPath, groupsPath,
            authorizableChanges ), authorizableExecutor );
        oak.with( authorizableObserver );
      }
      // Pentaho's own password hashes are kept as given (CWBA-121)
      repository = new Jcr( oak.with( new org.apache.jackrabbit.oak.spi.commit.EditorHook(
        new com.crosswalkdata.platform.repository.oak.platform.PentahoPasswordHashHook() ) ) )
        // indexes for Pentaho's queries (CWBA-122); after Oak's initial content, which makes /oak:index
        .with( new PentahoIndexInitializer() )
        // lock owner info and checkin dates, as Jackrabbit 2 kept them (CWBA-122); after Oak's version hook
        .with( new org.apache.jackrabbit.oak.spi.commit.EditorHook(
          new com.crosswalkdata.platform.repository.oak.platform.PentahoIntendedValuesHook() ) )
        .with( queryLimits() )
        .with( securityProvider() ).createRepository();
    } catch ( Exception | Error e ) {
      closeAuthorizableObserver();
      storeDisposer.run();
      storeDisposer = null;
      fileStore = null;
      throw e;
    }
    nodeStore = store;
    scheduleGarbageCollection();
    ensureRootAcl();
    ensureUserStoreAcl();
    ensureTrashFolderType();
    removeOakAdminPassword();
    // session support that needs admin sessions (role bindings for magic ACEs) gets them now
    if ( sessionSupport instanceof com.crosswalkdata.platform.repository.oak.platform.AdminSessionAware
      && principalSource != null && !preAuthenticationTokens.isEmpty() ) {
      ( (com.crosswalkdata.platform.repository.oak.platform.AdminSessionAware) sessionSupport )
        .setAdminSessions( this::loginAsAdmin );
    }
    return repository;
  }

  private org.apache.jackrabbit.oak.segment.file.FileStoreBuilder segmentStoreBuilder( java.io.File dir ) {
    org.apache.jackrabbit.oak.segment.file.FileStoreBuilder builder =
      org.apache.jackrabbit.oak.segment.file.FileStoreBuilder.fileStoreBuilder( dir )
        // compaction runs when asked (schedule or collectGarbage), not only when Oak estimates enough gain
        .withGCOptions( org.apache.jackrabbit.oak.segment.compaction.SegmentGCOptions.defaultGCOptions()
          .setEstimationDisabled( true ) );
    return segmentMaxFileSizeMb > 0 ? builder.withMaxFileSize( segmentMaxFileSizeMb ) : builder;
  }

  private org.apache.jackrabbit.oak.spi.query.QueryLimits queryLimits() {
    org.apache.jackrabbit.oak.query.QueryEngineSettings settings = new org.apache.jackrabbit.oak.query.QueryEngineSettings();
    settings.setFailTraversal( failTraversingQueries );
    return settings;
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
        segmentStoreBuilder( dir ).build();
      storeDisposer = fileStore::close;
      this.fileStore = fileStore;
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
    requireBinaryIdOrder();
    RDBOptions options = new RDBOptions().tablePrefix( tablePrefix );
    // CWBA-1398: transactions ended on return, whatever jdbc/jackrabbit's pool is set to
    RDBDocumentNodeStoreBuilder builder = RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder()
      .setRDBConnection( new TransactionEndingDataSource( dataSource ), options );
    if ( clusterId > 0 ) {
      builder.setClusterId( clusterId );
    }
    builder.setLeaseCheckMode( leaseCheckMode );
    int cacheMb = cappedCacheSizeMb( cacheSizeMb, Runtime.getRuntime().maxMemory() );
    if ( cacheMb > 0 ) {
      builder.memoryCacheSize( cacheMb * 1024L * 1024L );
    }
    // not Oak's own default (STRICT): say which one is in effect (review of #20)
    log.info( "Oak document store: lease check " + leaseCheckMode + ( clusterId > 0 ? ", cluster id " + clusterId
      : "" ) + ", cache " + ( cacheMb > 0 ? cacheMb + " MB" : "Oak's default" ) );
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
      // CWBA-282: say what to run; the tool is a separate download unzipped into the server folder (CWBA-661)
      throw new IllegalStateException( "The Oak repository is empty, but this server's Jackrabbit 2 repository holds "
        + "content (" + found + "). To move it to Oak: stop the server, back up pentaho-solutions/system/jackrabbit "
        + "and the Jackrabbit 2 database (on the bundled server: tomcat/bin/data/hsqldb), then unzip the migration "
        + "tool (helix-repository-migration-<version>.zip, a separate download) into the server folder and run it "
        + "there: "
        + "./migrate-repository.sh (migrate-repository.bat on Windows). Jackrabbit 2 was "
        + "retired in this release (CWBA-182): to stay on it, keep running the previous release. To start an empty "
        + "Oak repository anyway, set oak.allowEmptyOverJackrabbit2=true in "
        + "pentaho-solutions/system/repository.spring.properties." );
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
    try ( java.sql.Connection connection = connection();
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
    try ( java.sql.Connection connection = connection() ) {
      product = connection.getMetaData().getDatabaseProductName();
    }
    if ( product != null && product.toUpperCase( java.util.Locale.ROOT ).contains( "HSQL" ) ) {
      throw new IllegalStateException( "The Oak repository cannot be stored in " + product + " (jdbc/jackrabbit). Use "
        + "H2, PostgreSQL, MySQL, Oracle, SQL Server or DB2, or oak.store=segment in repository.spring.properties" );
    }
  }

  /**
   * CWBA-1398: on PostgreSQL Oak keys its documents on a text ID ({@code varchar}) and finds a node's children with ID
   * range queries ({@code ID > '4:/a/b/' and ID < '4:/a/b0'}), which needs byte order. Under a language collation
   * (en_US.UTF-8, the default of many Linux and cloud databases; or ICU) the ranges miss rows: permission entries and
   * version histories go unseen (users other than the administrator are refused), and on restart Oak creates
   * /jcr:system again (OakMerge0004 "already existed"). Refused at start, before Oak writes anything. The order is
   * tested, not the collation's name: the ID column's collation once the table exists, else the database's default
   * (Oak creates the table with it). MySQL and SQL Server store the ID as varbinary, Oracle and DB2 compare binary by
   * default: not checked.
   */
  private void requireBinaryIdOrder() throws java.sql.SQLException {
    requireBinaryIdOrder( new TransactionEndingDataSource( dataSource ), tablePrefix );
  }

  /**
   * The check above for another DataSource (the migration tool's target, CWBA-1398).
   *
   * @throws IllegalStateException on PostgreSQL when Oak's IDs would not sort in byte order, saying how to create the
   *                               database
   */
  public static void requireBinaryIdOrder( DataSource dataSource, String tablePrefix ) throws java.sql.SQLException {
    try ( java.sql.Connection connection = dataSource.getConnection() ) {
      String product = connection.getMetaData().getDatabaseProductName();
      if ( product == null || !product.toUpperCase( java.util.Locale.ROOT ).contains( "POSTGRES" ) ) {
        return;
      }
      String prefix = tablePrefix == null ? "" : tablePrefix.trim();
      String table = ( prefix + "NODES" ).toLowerCase( java.util.Locale.ROOT );
      String collation = idColumnCollation( connection, table );
      if ( collation == null ) {
        collation = databaseCollation( connection );
      }
      if ( !sortsBytewise( connection, collation ) ) {
        throw new IllegalStateException( postgresCollationMessage( collation, table ) );
      }
    }
  }

  /** The collation of the table's ID column, or null if the table does not exist yet or uses the database default. */
  private static String idColumnCollation( java.sql.Connection connection, String table )
    throws java.sql.SQLException {
    String sql = "select co.collname from pg_attribute a join pg_class c on c.oid = a.attrelid "
      + "join pg_collation co on co.oid = a.attcollation "
      + "where c.relname = ? and a.attname = 'id' and pg_table_is_visible( c.oid )";
    try ( java.sql.PreparedStatement statement = connection.prepareStatement( sql ) ) {
      statement.setString( 1, table );
      try ( java.sql.ResultSet rows = statement.executeQuery() ) {
        if ( rows.next() ) {
          String name = rows.getString( 1 );
          return "default".equals( name ) ? null : name;
        }
      }
    }
    return null;
  }

  /** The database's default collation (LC_COLLATE), as {@code pg_database} names it. */
  private static String databaseCollation( java.sql.Connection connection ) throws java.sql.SQLException {
    try ( java.sql.Statement statement = connection.createStatement();
          java.sql.ResultSet rows = statement.executeQuery(
            "select datcollate from pg_database where datname = current_database()" ) ) {
      return rows.next() ? rows.getString( 1 ) : null;
    }
  }

  /**
   * Whether text compares byte by byte under the collation (null: the database default): '/' before '0', which a
   * language collation ignores, and upper case before lower case, which ICU and language collations reverse.
   */
  static boolean sortsBytewise( java.sql.Connection connection, String collation ) throws java.sql.SQLException {
    String with = "";
    if ( collation != null && !collation.equals( databaseCollation( connection ) ) ) {
      with = " collate \"" + collation.replace( "\"", "\"\"" ) + "\"";
    }
    try ( java.sql.Statement statement = connection.createStatement();
          java.sql.ResultSet rows = statement.executeQuery(
            "select ( 'a/z'" + with + " < 'a0' ) and ( 'B'" + with + " < 'a' )" ) ) {
      return rows.next() && rows.getBoolean( 1 );
    }
  }

  static String postgresCollationMessage( String collation, String table ) {
    return "The Oak repository's PostgreSQL database (jdbc/jackrabbit) sorts text by language (collation " + collation
      + "), but Oak's tables need byte order: sorted by language, users other than the administrator cannot read "
      + "their files and the server fails at its next start. Create the database with collation C and start again: "
      + "CREATE DATABASE "
      + "jackrabbit WITH OWNER = jcr_user ENCODING = 'UTF8' LC_COLLATE = 'C' LC_CTYPE = 'C' TEMPLATE = template0 "
      + "(as data/postgresql/create_jcr_postgresql.sql does). A repository already stored under collation " + collation
      + " cannot be trusted: start from a new database (moving content in again, if needed, with the migration tool "
      + "from a backup). Table checked: " + table + ".";
  }

  /**
   * A connection for the backend's own queries, ended like Oak's (CWBA-1398): the pool may hand out a connection Oak
   * left with autocommit off, and a query on it opens a transaction that must not go back to the pool open.
   */
  private java.sql.Connection connection() throws java.sql.SQLException {
    return TransactionEndingDataSource.endingTransactionOnClose( dataSource.getConnection() );
  }

  /** The node store, for tests that look below JCR (hidden properties). */
  org.apache.jackrabbit.oak.spi.state.NodeStore nodeStore() {
    return nodeStore;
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

  /**
   * Registers pho_nt:pentahoTrashFolder, the trash folder without ordered children (CWBA-125): Oak stores a folder's
   * child order as one list on the folder, which each deletion rewrote. Here rather than in the Spring list of node
   * types, so that Jackrabbit 2 (and every configuration that lists the types) stays as it is. The pho_nt namespace may
   * not be registered yet on a new repository; the session factory skips namespaces that exist.
   */
  private void ensureTrashFolderType() throws Exception {
    javax.jcr.Session system = loginAsSystem();
    try {
      javax.jcr.NamespaceRegistry namespaces = system.getWorkspace().getNamespaceRegistry();
      if ( !java.util.Arrays.asList( namespaces.getURIs() ).contains(
        org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants.PHO_NT_NS ) ) {
        namespaces.registerNamespace( "pho_nt", //$NON-NLS-1$
          org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants.PHO_NT_NS );
      }
      javax.jcr.nodetype.NodeTypeManager types = system.getWorkspace().getNodeTypeManager();
      if ( types.hasNodeType( "pho_nt:" + org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders //$NON-NLS-1$
        .TrashFolderNtdProvider.NAME ) ) {
        return;
      }
      // with its supertype, which a new repository does not have yet; the session factory registers that one again,
      // unchanged
      types.registerNodeTypes( new javax.jcr.nodetype.NodeTypeDefinition[] {
        new org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.InternalFolderNtdProvider()
          .getNodeTypeDefinition( types, system.getValueFactory() ),
        new org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.TrashFolderNtdProvider()
          .getNodeTypeDefinition( types, system.getValueFactory() ) }, true );
    } finally {
      system.logout();
    }
  }

  /**
   * The root ACL Jackrabbit 2 gave a new repository (ACLProvider#initRootACL, then PentahoACLProvider#updateRootAcl):
   * {@code administrators} all, {@code everyone} read and read access control. Without it no session can even read
   * the root. Only set on a repository whose root has no ACL yet; a migrated one brings its own.
   */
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

  /**
   * Garbage collection now (CWBA-123); also what the schedule runs. On the document store: revision GC (old revisions
   * and deleted documents), journal GC and blob GC (binaries no longer referenced), keeping gcMaxRevisionAgeHours of
   * history. On the segment store: full compaction and cleanup of the tar files; Oak keeps two generations, so removed
   * content is reclaimed from the second run on.
   *
   * @return what was done, for the log
   */
  public String collectGarbage() throws Exception {
    return collectGarbage( java.util.concurrent.TimeUnit.HOURS.toSeconds( gcMaxRevisionAgeHours ), true );
  }

  /** {@link #collectGarbage()} keeping the given history (tests use short ones). */
  String collectGarbage( long maxAgeSeconds ) throws Exception {
    return collectGarbage( maxAgeSeconds, true );
  }

  /**
   * @param fullCompaction on the segment store: rewrite everything (a manual run, the weekly scheduled one), or only
   *                       what changed since the last compaction (the daily scheduled one: far less IO, review of #19)
   */
  String collectGarbage( long maxAgeSeconds, boolean fullCompaction ) throws Exception {
    synchronized ( gcLock ) {
      org.apache.jackrabbit.oak.spi.state.NodeStore store = nodeStore;
      if ( store == null ) {
        throw new IllegalStateException( "The Oak repository is not started" );
      }
      long started = System.currentTimeMillis();
      if ( fileStore != null ) {
        long before = fileStore.size();
        // compaction, then removal of what older generations no longer need (fullGC would also estimate first)
        boolean compacted = fullCompaction ? fileStore.compactFull() : fileStore.compactTail();
        fileStore.cleanup();
        return "segment store " + ( fullCompaction ? "full" : "tail" ) + " "
          + ( compacted ? "compacted" : "not compacted (cancelled or failed)" ) + ": " + before
          + " -> " + fileStore.size() + " bytes in " + ( System.currentTimeMillis() - started ) + " ms";
      }
      DocumentNodeStore documents = (DocumentNodeStore) store;
      // write out pending last-revision updates first, so recent deletions are seen as such
      documents.runBackgroundOperations();
      org.apache.jackrabbit.oak.plugins.document.VersionGarbageCollector.VersionGCStats revisions =
        documents.getVersionGarbageCollector().gc( maxAgeSeconds, java.util.concurrent.TimeUnit.SECONDS );
      int journal = new org.apache.jackrabbit.oak.plugins.document.JournalGarbageCollector( documents,
        java.util.concurrent.TimeUnit.SECONDS.toMillis( maxAgeSeconds ) ).gc();
      org.apache.jackrabbit.oak.plugins.blob.MarkSweepGarbageCollector blobs = documents.createBlobGarbageCollector(
        maxAgeSeconds, org.apache.jackrabbit.oak.spi.cluster.ClusterRepositoryInfo.getOrCreateId( documents ),
        new org.apache.jackrabbit.oak.spi.whiteboard.DefaultWhiteboard(),
        org.apache.jackrabbit.oak.stats.StatisticsProvider.NOOP );
      String blobOutcome = "not available for this blob store";
      if ( blobs != null ) {
        try {
          blobs.collectGarbage( false );
          blobOutcome = "done";
        } catch ( java.io.IOException e ) {
          // Oak sweeps only after marking at least one binary in use: a repository without any skips it. The message is
          // Oak's (MarkSweepGarbageCollector, the same in 2.6 and 2.8); after an Oak upgrade this check may need its new wording
          if ( e.getMessage() == null || !e.getMessage().contains( "Marked references not available" ) ) {
            throw e;
          }
          blobOutcome = "skipped (no binaries in use)";
        }
      }
      return "document store: revision GC " + gcCount( revisions, "deletedDocGCCount" ) + " deleted, "
        + gcCount( revisions, "splitDocGCCount" ) + " split; journal entries removed: " + journal + "; blob GC "
        + blobOutcome + "; " + ( System.currentTimeMillis() - started ) + " ms";
    }
  }

  /**
   * A count from Oak's revision GC statistics (its fields are not public; its toString lists them). Tied to Oak's
   * VersionGCStats#toString (the same in 2.6 and 2.8): after an Oak upgrade it may show "?", which only affects the log line.
   */
  static String gcCount( Object stats, String name ) {
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( name + "=(\\d+)" ).matcher( String.valueOf( stats ) );
    return m.find() ? m.group( 1 ) : "?";
  }

  private void scheduleGarbageCollection() {
    long interval = effectiveGcIntervalHours();
    if ( interval <= 0 ) {
      log.info( "Oak repository garbage collection is not scheduled"
        + ( gcIntervalHours == null ? " (a cluster node: set oak.gc.intervalHours on one node)" : "" ) );
      return;
    }
    scheduledRuns = 0;
    gcScheduler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor( r -> {
      Thread t = new Thread( r, "oak-repository-gc" );
      t.setDaemon( true );
      return t;
    } );
    gcScheduler.scheduleWithFixedDelay( () -> {
      try {
        boolean full = scheduledRuns++ % 7 == 6;
        log.info( "Oak repository garbage collection: " + collectGarbage(
          java.util.concurrent.TimeUnit.HOURS.toSeconds( gcMaxRevisionAgeHours ), full ) );
      } catch ( Exception | Error e ) {
        log.warn( "Oak repository garbage collection failed", e );
      }
    }, gcInitialDelayMinutes, java.util.concurrent.TimeUnit.HOURS.toMinutes( interval ),
      java.util.concurrent.TimeUnit.MINUTES );
    log.info( "Oak repository garbage collection every " + interval + " h, first in " + gcInitialDelayMinutes
      + " min" );
  }

  private void closeAuthorizableObserver() {
    if ( authorizableObserver != null ) {
      authorizableObserver.close();
      authorizableObserver = null;
    }
    if ( authorizableExecutor != null ) {
      authorizableExecutor.shutdownNow();
      authorizableExecutor = null;
    }
  }

  @Override
  public synchronized void stop() {
    if ( gcScheduler != null ) {
      gcScheduler.shutdownNow();
      // revision and blob GC do not stop on an interrupt: cancel them, so the store is not closed under a running GC
      if ( fileStore != null ) {
        fileStore.cancelGC();
      } else if ( nodeStore instanceof DocumentNodeStore ) {
        ( (DocumentNodeStore) nodeStore ).getVersionGarbageCollector().cancel();
      }
      try {
        if ( !gcScheduler.awaitTermination( 30, java.util.concurrent.TimeUnit.SECONDS ) ) {
          log.warn( "Oak repository garbage collection did not stop within 30 s; closing the store anyway" );
        }
      } catch ( InterruptedException e ) {
        Thread.currentThread().interrupt();
      }
      gcScheduler = null;
    }
    try {
      if ( repository instanceof JackrabbitRepository ) {
        ( (JackrabbitRepository) repository ).shutdown();
      }
    } finally {
      closeAuthorizableObserver();
      repository = null;
      if ( nodeStore != null ) {
        try {
          storeDisposer.run();
        } finally {
          nodeStore = null;
          storeDisposer = null;
          fileStore = null;
        }
      }
    }
  }
}
