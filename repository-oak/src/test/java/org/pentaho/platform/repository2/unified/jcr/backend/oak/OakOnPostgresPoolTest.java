/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlList;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;
import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;
import javax.jcr.version.VersionIterator;
import javax.jcr.version.VersionManager;

import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.tomcat.jdbc.pool.PoolProperties;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoAuthenticationConfiguration;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource;

/**
 * CWBA-1398: the document store on PostgreSQL through Tomcat's JDBC pool configured as jdbc/jackrabbit ships in
 * context.xml (no rollbackOnReturn): first start, a user other than the administrator reading a versioned file and its
 * versions, a restart, and a database that sorts by language refused before Oak writes anything. Needs a PostgreSQL
 * server where the test may create and drop databases; skipped otherwise:
 * <pre>
 * mvn -pl repository-oak test -Dtest=OakOnPostgresPoolTest \
 *   -Doak.it.postgresUrl=jdbc:postgresql://127.0.0.1:5432/postgres -Doak.it.postgresUser=postgres \
 *   -Doak.it.postgresPassword=...
 * </pre>
 */
@SuppressWarnings( "nls" )
public class OakOnPostgresPoolTest {

  private static final String TOKEN = "pT4sQ8nW2yLc";

  private static final String PAT = "pat-/pentaho/acme";

  private static final String AUTHENTICATED = "Authenticated_/pentaho/acme";

  private static final String FILE = "/files/report.prpt";

  private static String url;

  private final List<String> databases = new ArrayList<>();

  private final List<org.apache.tomcat.jdbc.pool.DataSource> pools = new ArrayList<>();

  private OakRepositoryBackend backend;

  private Repository repository;

  @BeforeClass
  public static void needsPostgres() {
    url = System.getProperty( "oak.it.postgresUrl" );
    assumeTrue( "set -Doak.it.postgresUrl to run (a PostgreSQL server where databases may be created)",
      url != null && !url.isEmpty() );
  }

  @After
  public void tearDown() throws Exception {
    if ( backend != null ) {
      backend.stop();
    }
    pools.forEach( p -> p.close( true ) );
    try ( Connection admin = admin(); Statement s = admin.createStatement() ) {
      for ( String db : databases ) {
        s.execute( "drop database if exists " + db + " with ( force )" );
      }
    }
  }

  @Test
  public void aUserReadsAVersionedFileBeforeAndAfterARestart() throws Exception {
    org.apache.tomcat.jdbc.pool.DataSource pool = shippedPool( database( "C" ) );
    backend = start( pool );
    writeVersionedFileReadableBy( AUTHENTICATED );
    assertUserReadsTheFileAndItsVersions();
    assertEquals( "Oak's reads left no transaction open on a pooled connection", 0, openTransactions( pool ) );

    backend.stop();
    backend = start( pool );
    assertUserReadsTheFileAndItsVersions();
  }

  @Test
  public void aDatabaseSortingByLanguageIsRefusedBeforeOakWritesAnything() throws Exception {
    String db;
    try {
      db = database( "en_US.utf8" );
    } catch ( SQLException e ) {
      assumeTrue( "this PostgreSQL server has no en_US.utf8 locale: " + e.getMessage(), false );
      return;
    }
    org.apache.tomcat.jdbc.pool.DataSource pool = shippedPool( db );
    try {
      backend = start( pool );
      fail( "a database sorting by language must be refused" );
    } catch ( IllegalStateException expected ) {
      backend = null;
      assertTrue( expected.getMessage(), expected.getMessage().contains( "collation en_US.utf8" ) );
      assertTrue( expected.getMessage(), expected.getMessage().contains( "LC_COLLATE = 'C'" ) );
    }
    try ( Connection c = pool.getConnection(); ResultSet tables = c.getMetaData().getTables( null, null, "oak_%",
      null ) ) {
      assertFalse( "no Oak table was created", tables.next() );
    }
    // the same check for the migration tool's target, before it copies anything
    try {
      OakRepositoryBackend.requireBinaryIdOrder( pool, "oak_" );
      fail( "the migration's target must be refused too" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "collation en_US.utf8" ) );
    }
  }

  @Test
  public void anIdColumnInByteOrderIsAcceptedOnADatabaseSortingByLanguage() throws Exception {
    String db;
    try {
      db = database( "en_US.utf8" );
    } catch ( SQLException e ) {
      assumeTrue( "this PostgreSQL server has no en_US.utf8 locale: " + e.getMessage(), false );
      return;
    }
    org.apache.tomcat.jdbc.pool.DataSource pool = shippedPool( db );
    // the table as Oak creates it, with the ID column's collation set: what the check looks at once the table exists
    try ( Connection c = pool.getConnection(); Statement s = c.createStatement() ) {
      s.execute( "create table oak_nodes ( ID varchar(512) collate \"C\" not null primary key, MODIFIED bigint, "
        + "HASBINARY smallint, DELETEDONCE smallint, MODCOUNT bigint, CMODCOUNT bigint, DSIZE bigint, VERSION "
        + "smallint, SDTYPE smallint, SDMAXREVTIME bigint, DATA varchar(16384), BDATA bytea )" );
    }
    try ( Connection c = pool.getConnection() ) {
      assertTrue( OakRepositoryBackend.sortsBytewise( c, "C" ) );
      assertFalse( OakRepositoryBackend.sortsBytewise( c, "en_US.utf8" ) );
      assertFalse( OakRepositoryBackend.sortsBytewise( c, null ) );
    }
  }

  private void writeVersionedFileReadableBy( String role ) throws Exception {
    Session system = OakTestSessions.system( repository );
    try {
      Node folder = system.getRootNode().addNode( "files", "nt:unstructured" );
      Node file = folder.addNode( "report.prpt", "nt:unstructured" );
      file.addMixin( "mix:versionable" );
      file.setProperty( "title", "first" );
      system.save();
      AccessControlManager acm = system.getAccessControlManager();
      AccessControlList acl = (AccessControlList) acm.getApplicablePolicies( "/files" ).nextAccessControlPolicy();
      acl.addAccessControlEntry( ( (JackrabbitSession) system ).getPrincipalManager().getPrincipal( role ),
        new Privilege[] { acm.privilegeFromName( Privilege.JCR_READ ) } );
      acm.setPolicy( "/files", acl );
      system.save();

      VersionManager versions = system.getWorkspace().getVersionManager();
      versions.checkin( FILE );
      versions.checkout( FILE );
      file.setProperty( "title", "second" );
      system.save();
      versions.checkin( FILE );
    } finally {
      system.logout();
    }
  }

  private void assertUserReadsTheFileAndItsVersions() throws Exception {
    SimpleCredentials creds = new SimpleCredentials( PAT, new char[ 0 ] );
    creds.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE, TOKEN );
    Session pat = repository.login( creds );
    try {
      assertEquals( "second", pat.getNode( FILE ).getProperty( "title" ).getString() );
      VersionHistory history = pat.getWorkspace().getVersionManager().getVersionHistory( FILE );
      int count = 0;
      for ( VersionIterator it = history.getAllVersions(); it.hasNext(); ) {
        Version v = it.nextVersion();
        count += v.getName().equals( "jcr:rootVersion" ) ? 0 : 1;
      }
      assertEquals( "both versions, read by a user", 2, count );
      // the version history by its id, as Pentaho reads it for a file's version
      assertEquals( history.getPath(), pat.getNodeByIdentifier( history.getIdentifier() ).getPath() );
    } finally {
      pat.logout();
    }
  }

  private OakRepositoryBackend start( javax.sql.DataSource pool ) throws Exception {
    OakRepositoryBackend oak = new OakRepositoryBackend();
    oak.setDataSource( pool );
    oak.setTablePrefix( "oak_" );
    oak.setPrincipalSource( new PentahoPrincipalSource() {
      @Override
      public Kind kind( String name ) {
        return PAT.equals( name ) ? Kind.USER : AUTHENTICATED.equals( name ) ? Kind.ROLE : Kind.UNKNOWN;
      }

      @Override
      public Set<String> roles( String user ) {
        return PAT.equals( user ) ? Collections.singleton( AUTHENTICATED ) : Collections.emptySet();
      }
    } );
    oak.setPreAuthenticationTokens( TOKEN );
    repository = oak.start();
    return oak;
  }

  /** A new database with the given collation, dropped after the test. */
  private String database( String collation ) throws SQLException {
    String name = "oak1398_" + UUID.randomUUID().toString().replace( "-", "" ).substring( 0, 12 );
    try ( Connection admin = admin(); Statement s = admin.createStatement() ) {
      s.execute( "create database " + name + " with encoding = 'UTF8' lc_collate = '" + collation + "' lc_ctype = '"
        + collation + "' template = template0" );
    }
    databases.add( name );
    return name;
  }

  /** jdbc/jackrabbit's attributes in the shipped datasources/postgresql/context.xml, with no rollbackOnReturn. */
  private org.apache.tomcat.jdbc.pool.DataSource shippedPool( String database ) {
    PoolProperties p = new PoolProperties();
    p.setUrl( url.substring( 0, url.lastIndexOf( '/' ) + 1 ) + database );
    p.setUsername( System.getProperty( "oak.it.postgresUser", "" ) );
    p.setPassword( System.getProperty( "oak.it.postgresPassword", "" ) );
    p.setDriverClassName( "org.postgresql.Driver" );
    p.setMaxActive( 20 );
    p.setMinIdle( 0 );
    p.setMaxIdle( 5 );
    p.setInitialSize( 0 );
    p.setMaxWait( 10000 );
    p.setValidationQuery( "select 1" );
    org.apache.tomcat.jdbc.pool.DataSource pool = new org.apache.tomcat.jdbc.pool.DataSource( p );
    pools.add( pool );
    return pool;
  }

  /** Connections of this pool's database that sit idle inside a transaction. */
  private static int openTransactions( org.apache.tomcat.jdbc.pool.DataSource pool ) throws SQLException {
    String db = pool.getUrl().substring( pool.getUrl().lastIndexOf( '/' ) + 1 ).toLowerCase( Locale.ROOT );
    try ( Connection admin = admin(); Statement s = admin.createStatement();
          ResultSet rows = s.executeQuery( "select count(*) from pg_stat_activity where datname = '" + db
            + "' and state like 'idle in transaction%'" ) ) {
      rows.next();
      return rows.getInt( 1 );
    }
  }

  private static Connection admin() throws SQLException {
    return DriverManager.getConnection( url, System.getProperty( "oak.it.postgresUser", "" ),
      System.getProperty( "oak.it.postgresPassword", "" ) );
  }
}
