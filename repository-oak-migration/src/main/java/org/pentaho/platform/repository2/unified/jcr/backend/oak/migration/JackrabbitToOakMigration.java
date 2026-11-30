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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.migration;

import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.sql.DataSource;

import org.apache.commons.dbcp2.BasicDataSource;
import org.apache.commons.io.FileUtils;
import org.apache.jackrabbit.core.RepositoryImpl;
import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.apache.jackrabbit.oak.plugins.document.DocumentNodeStore;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBDocumentNodeStoreBuilder;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBOptions;
import org.apache.jackrabbit.oak.upgrade.RepositoryUpgrade;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.MigrationReport.Level;

/**
 * Moves a Pentaho repository from Jackrabbit 2 to Oak (CWBA-126), with the server stopped:
 * <ol>
 * <li>pre-flight checks on the source ({@link Preflight}); stops on errors;</li>
 * <li>the copy, with oak-upgrade, into the target database (Oak's tables, {@code oak_} by default);</li>
 * <li>repairs for what oak-upgrade leaves ({@link Repairs});</li>
 * <li>verification of the copy against the source ({@link Verifier}).</li>
 * </ol>
 * The target must not hold a repository yet. Access control entries are copied as they are: the Oak backend reads
 * Jackrabbit 2's rep:policy form, and magic ACEs are computed per session, so there is nothing to convert.
 */
public class JackrabbitToOakMigration {

  private final SourceConfig source;

  private final DataSource target;

  private final String tablePrefix;

  private final PrintStream log;

  public JackrabbitToOakMigration( SourceConfig source, DataSource target, String tablePrefix, PrintStream log ) {
    this.source = source;
    this.target = target;
    this.tablePrefix = tablePrefix;
    this.log = log;
  }

  /** Only the pre-flight checks. */
  public MigrationReport check() throws Exception {
    source.requireNotInUse();
    MigrationReport report = new MigrationReport();
    File work = Files.createTempDirectory( "jr2-to-oak" ).toFile();
    try {
      preflight( source.write( work ), report );
    } finally {
      FileUtils.deleteQuietly( work );
    }
    return report;
  }

  public MigrationReport run() throws Exception {
    source.requireNotInUse();
    MigrationReport report = new MigrationReport();
    File work = Files.createTempDirectory( "jr2-to-oak" ).toFile();
    try {
      RepositoryConfig config = source.write( work );
      log.println( "1/4 pre-flight checks" );
      preflight( config, report );
      if ( report.hasErrors() ) {
        return report;
      }
      log.println( "2/4 copy (oak-upgrade)" );
      DocumentNodeStore store = RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder()
        .setRDBConnection( target, new RDBOptions().tablePrefix( tablePrefix ) ).build();
      try {
        // any content: a repository, or what a failed earlier run left (see the README on cleaning up)
        if ( store.getRoot().getChildNodeCount( 1 ) > 0 ) {
          report.add( Level.ERROR, "copy", "the target is not empty (a repository, or a failed earlier run: use empty "
            + "tables, another table prefix or an empty directory)", null );
          return report;
        }
        long t0 = System.currentTimeMillis();
        RepositoryUpgrade.copy( source.write( new File( work, "copy" ) ), store );
        report.count( "copy milliseconds", System.currentTimeMillis() - t0 );
        log.println( "3/4 repairs" );
        new Repairs( report ).run( store );
      } finally {
        store.dispose();
      }
      OakRepositoryBackend oak = new OakRepositoryBackend();
      oak.setDataSource( target );
      oak.setTablePrefix( tablePrefix );
      try {
        javax.jcr.Repository repository = oak.start();
        Session system = oak.loginAsSystem();
        try {
          new Repairs( report ).upgradeSimpleVersioningTypes( system );
          log.println( "4/4 verification" );
          RepositoryImpl jr2 = RepositoryImpl.create( source.write( new File( work, "verify" ) ) );
          try {
            Session from = login( jr2, null );
            Session fromSecurity = loginSecurity( jr2 );
            try {
              new Verifier( report ).run( from, fromSecurity, system );
            } finally {
              from.logout();
              if ( fromSecurity != null ) {
                fromSecurity.logout();
              }
            }
          } finally {
            jr2.shutdown();
          }
        } finally {
          system.logout();
        }
      } finally {
        oak.stop();
      }
      return report;
    } finally {
      FileUtils.deleteQuietly( work );
    }
  }

  private void preflight( RepositoryConfig config, MigrationReport report ) throws Exception {
    RepositoryImpl jr2 = RepositoryImpl.create( config );
    try {
      Session session = login( jr2, null );
      Session security = loginSecurity( jr2 );
      try {
        new Preflight( report ).run( session, security );
      } finally {
        session.logout();
        if ( security != null ) {
          security.logout();
        }
      }
    } finally {
      jr2.shutdown();
    }
  }

  /** Jackrabbit's default login: its admin user is the admin id, with the id as password unless changed. */
  private Session login( RepositoryImpl jr2, String workspace ) throws Exception {
    return jr2.login( new SimpleCredentials( source.getAdminId(), source.getAdminId().toCharArray() ), workspace );
  }

  /** Jackrabbit's security workspace, where its own users are (Pentaho keeps its users in the default one). */
  private Session loginSecurity( RepositoryImpl jr2 ) throws Exception {
    try {
      return login( jr2, "security" );
    } catch ( javax.jcr.NoSuchWorkspaceException e ) {
      return null;
    }
  }

  /**
   * Command line. Required: --source-config (jackrabbit/repository.xml), --source-home (the repository home),
   * --target-url (JDBC). For a source configured with jdbc/jackrabbit (JNDI): --source-url and --source-driver.
   * Optional: --source-user, --source-password, --target-user, --target-password, --table-prefix (oak_), --admin-id
   * (pentahoRepoAdmin), --check (pre-flight only).
   */
  public static void main( String[] args ) throws Exception {
    Map<String, String> opts = new HashMap<>();
    for ( int i = 0; i < args.length; i++ ) {
      if ( "--check".equals( args[ i ] ) ) {
        opts.put( "check", "true" );
      } else if ( args[ i ].startsWith( "--" ) && i + 1 < args.length ) {
        opts.put( args[ i ].substring( 2 ), args[ ++i ] );
      }
    }
    for ( String required : new String[] { "source-config", "source-home", "target-url" } ) {
      if ( !opts.containsKey( required ) && !( "target-url".equals( required ) && opts.containsKey( "check" ) ) ) {
        System.err.println( "Missing --" + required + "; see JackrabbitToOakMigration#main" );
        System.exit( 2 );
      }
    }
    SourceConfig source = new SourceConfig( new File( opts.get( "source-config" ) ), new File( opts.get(
      "source-home" ) ), opts.get( "source-driver" ), opts.get( "source-url" ), opts.get( "source-user" ),
      opts.get( "source-password" ), opts.getOrDefault( "admin-id", "pentahoRepoAdmin" ) );
    BasicDataSource target = null;
    if ( opts.containsKey( "target-url" ) ) {
      target = new BasicDataSource();
      target.setUrl( opts.get( "target-url" ) );
      target.setUsername( opts.get( "target-user" ) );
      target.setPassword( opts.get( "target-password" ) );
    }
    JackrabbitToOakMigration migration =
      new JackrabbitToOakMigration( source, target, opts.getOrDefault( "table-prefix", "oak_" ), System.out );
    MigrationReport report = opts.containsKey( "check" ) ? migration.check() : migration.run();
    report.print( System.out );
    if ( target != null ) {
      target.close();
    }
    System.exit( report.hasErrors() ? 1 : 0 );
  }
}
