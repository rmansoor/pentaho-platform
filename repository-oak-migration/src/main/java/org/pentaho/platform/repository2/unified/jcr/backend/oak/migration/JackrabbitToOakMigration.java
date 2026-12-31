/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
 * <li>the copy, with oak-upgrade, into the target: a database (Oak's tables, {@code oak_} by default) or a directory
 * (Oak's file store);</li>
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

  /** Oak's file store (segment, TarMK) to copy into instead of a database, or null (CWBA-178). */
  private final File targetSegment;

  /** Into Oak's document store on a database. */
  public JackrabbitToOakMigration( SourceConfig source, DataSource target, String tablePrefix, PrintStream log ) {
    this.source = source;
    this.target = target;
    this.tablePrefix = tablePrefix;
    this.targetSegment = null;
    this.log = log;
  }

  /** Into Oak's file store (segment, TarMK) in a directory, as the bundled server uses it (oak.store=segment). */
  public JackrabbitToOakMigration( SourceConfig source, File targetSegment, PrintStream log ) {
    this.source = source;
    this.target = null;
    this.tablePrefix = "";
    this.targetSegment = targetSegment;
    this.log = log;
  }

  /** The target's node store, and how to release it. */
  private static final class TargetStore {
    final org.apache.jackrabbit.oak.spi.state.NodeStore store;
    final Runnable close;

    TargetStore( org.apache.jackrabbit.oak.spi.state.NodeStore store, Runnable close ) {
      this.store = store;
      this.close = close;
    }
  }

  private TargetStore openTarget() throws Exception {
    if ( targetSegment != null ) {
      if ( !targetSegment.isDirectory() && !targetSegment.mkdirs() ) {
        throw new IllegalStateException( "Cannot create " + targetSegment );
      }
      org.apache.jackrabbit.oak.segment.file.FileStore files =
        org.apache.jackrabbit.oak.segment.file.FileStoreBuilder.fileStoreBuilder( targetSegment ).build();
      return new TargetStore( org.apache.jackrabbit.oak.segment.SegmentNodeStoreBuilders.builder( files ).build(),
        files::close );
    }
    DocumentNodeStore store = RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder()
      .setRDBConnection( target, new RDBOptions().tablePrefix( tablePrefix ) ).build();
    return new TargetStore( store, store::dispose );
  }

  private OakRepositoryBackend targetBackend() {
    OakRepositoryBackend oak = new OakRepositoryBackend();
    if ( targetSegment != null ) {
      oak.setStore( "segment" );
      oak.setSegmentDirectory( new org.springframework.core.io.FileSystemResource( targetSegment ) );
    } else {
      oak.setDataSource( target );
      oak.setTablePrefix( tablePrefix );
    }
    return oak;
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
      TargetStore opened = openTarget();
      org.apache.jackrabbit.oak.spi.state.NodeStore store = opened.store;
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
        opened.close.run();
      }
      OakRepositoryBackend oak = targetBackend();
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
    // CWBA-1398: a PostgreSQL target sorting by language would take the whole copy, then fail to start
    if ( target != null ) {
      try {
        OakRepositoryBackend.requireBinaryIdOrder( target, tablePrefix );
      } catch ( IllegalStateException e ) {
        report.add( Level.ERROR, "target", e.getMessage(), null );
        return;
      }
    }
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
   * and one target: --target-url (JDBC, Oak's document store) or --target-segment (a directory, Oak's file store, as
   * the bundled server uses with oak.store=segment). For a source configured with jdbc/jackrabbit (JNDI):
   * --source-url and --source-driver.
   * Optional: --source-user, --source-password, --target-user, --target-password, --table-prefix (oak_), --admin-id
   * (pentahoRepoAdmin), --check (pre-flight only).
   * <p>
   * Or --install &lt;Pentaho server folder&gt; (what migrate-repository.sh/.bat pass, CWBA-282): every option not
   * given is read from that install ({@link InstallDefaults}), passwords included; it asks before starting unless
   * --yes is given.
   * <p>
   * Exit codes: 0 done (and verified), 1 errors in the report, 2 refused or not confirmed, 3 nothing to migrate (no
   * Jackrabbit 2 repository in the source home; nothing read or written).
   */
  public static void main( String[] args ) throws Exception {
    Map<String, String> opts = new HashMap<>();
    for ( int i = 0; i < args.length; i++ ) {
      if ( "--check".equals( args[ i ] ) || "--yes".equals( args[ i ] ) ) {
        opts.put( args[ i ].substring( 2 ), "true" );
      } else if ( args[ i ].startsWith( "--" ) && i + 1 < args.length ) {
        opts.put( args[ i ].substring( 2 ), args[ ++i ] );
      } else {
        System.err.println( "Unknown argument: " + args[ i ] );
        System.exit( 2 );
      }
    }
    InstallDefaults install = null;
    if ( opts.containsKey( "install" ) ) {
      install = InstallDefaults.forConsole( new File( opts.get( "install" ) ), System.out );
      try {
        opts = install.resolve( opts );
      } catch ( IllegalStateException e ) {
        System.err.println( e.getMessage() );
        System.exit( 2 );
      }
      // before describing the run and asking: a new install has nothing to migrate
      exitIfNothingToMigrate( opts );
      install.describe( opts );
      if ( !opts.containsKey( "check" ) && !opts.containsKey( "yes" ) && !confirmed() ) {
        System.err.println( "Nothing done." );
        System.exit( 2 );
      }
    }
    for ( String required : new String[] { "source-config", "source-home" } ) {
      if ( !opts.containsKey( required ) ) {
        System.err.println( "Missing --" + required + "; see JackrabbitToOakMigration#main" );
        System.exit( 2 );
      }
    }
    exitIfNothingToMigrate( opts );
    if ( !opts.containsKey( "check" ) && opts.containsKey( "target-url" ) == opts.containsKey( "target-segment" ) ) {
      System.err.println( "Give one target: --target-url (database) or --target-segment (directory)" );
      System.exit( 2 );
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
    JackrabbitToOakMigration migration = opts.containsKey( "target-segment" )
      ? new JackrabbitToOakMigration( source, new File( opts.get( "target-segment" ) ), System.out )
      : new JackrabbitToOakMigration( source, target, opts.getOrDefault( "table-prefix", "oak_" ), System.out );
    MigrationReport report = opts.containsKey( "check" ) ? migration.check() : migration.run();
    report.print( System.out );
    if ( target != null ) {
      target.close();
    }
    if ( install != null && !opts.containsKey( "check" ) && !report.hasErrors() ) {
      install.nextSteps( opts );
    }
    System.exit( report.hasErrors() ? 1 : 0 );
  }

  /** Exit code when the source holds no Jackrabbit 2 repository: nothing was read or written. */
  static final int NOTHING_TO_MIGRATE = 3;

  /**
   * Why there is nothing to migrate from {@code home}, or null when it holds a Jackrabbit 2 repository. Every Jackrabbit
   * 2 repository that has run has {@code workspaces/<name>/workspace.xml} in its home, also when its content is in a
   * database; a server that never ran Jackrabbit 2 (a new install) has none. Checked before Jackrabbit is opened, which
   * would otherwise fail on its lock file with a stack trace.
   */
  static String noJackrabbit2( File home ) {
    File[] workspaces = new File( home, "workspaces" ).listFiles( f -> new File( f, "workspace.xml" ).isFile() );
    if ( workspaces != null && workspaces.length > 0 ) {
      return null;
    }
    return "No Jackrabbit 2 repository in " + home.getAbsolutePath() + " (no workspaces/<name>/workspace.xml): "
      + "nothing to migrate. A server that never ran on Jackrabbit 2 needs no migration; it starts on Oak as it is. "
      + "If the Jackrabbit 2 repository is elsewhere, give its home with --source-home and its repository.xml with "
      + "--source-config.";
  }

  /** Says why and exits with {@link #NOTHING_TO_MIGRATE} when the source home holds no Jackrabbit 2 repository. */
  private static void exitIfNothingToMigrate( Map<String, String> opts ) {
    String nothing = opts.containsKey( "source-home" ) ? noJackrabbit2( new File( opts.get( "source-home" ) ) ) : null;
    if ( nothing != null ) {
      System.err.println( nothing );
      System.exit( NOTHING_TO_MIGRATE );
    }
  }

  private static boolean confirmed() {
    java.io.Console console = System.console();
    if ( console == null ) {
      System.err.println( "No console to confirm on: run it from a terminal, or add --yes." );
      return false;
    }
    String answer = console.readLine( "%nMigrate now? [y/N] " );
    return answer != null && answer.trim().toLowerCase( java.util.Locale.ROOT ).startsWith( "y" );
  }
}
