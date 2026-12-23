/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.pipelines;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Locale;
import java.util.Properties;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.engine.core.system.PentahoSystem;

/**
 * The server's settings for running pipelines (CWDI-326, CWDI-327).
 * <p>
 * <b>One switch: may pipelines run inside this server?</b> When not, schedules, "Run" on a file, action sequences, Spoon
 * and the designer hand them to {@link org.pentaho.platform.api.pipelines.IPipelineRunService}, which runs them on
 * workers. It is decided, first to last:
 * <ol>
 *   <li>by an administrator, on the Tray page or through {@code /api/pipeline-runs/server-runs}; kept in
 *   {@value #SAVED_FILE}, readable only by the server's account;</li>
 *   <li>by {@code pipelines/server-runs} in pentaho.xml, true or false;</li>
 *   <li>by the older {@code pipelines/use-run-service} in pentaho.xml: true means not allowed (false, which servers
 *   shipped by default, decides nothing);</li>
 *   <li>otherwise not at all: not allowed, so pipelines run only on workers (CWDI-327, once the server came with its
 *   own worker, CWDI-330). A server upgraded without the setting says so at start and on the Tray page.</li>
 * </ol>
 */
public class PipelineRunSettings {

  private static final Log logger = LogFactory.getLog( PipelineRunSettings.class );

  /** Whether pipelines may run inside this server. */
  static final String SERVER_RUNS = "pipelines/server-runs";
  /** The switch of CWDI-326, from before {@link #SERVER_RUNS}: true means they go to workers. */
  static final String USE_RUN_SERVICE = "pipelines/use-run-service";
  /** Whether a schedule may start a run while its earlier one hasn't ended. */
  static final String OVERLAPPING_SCHEDULE_RUNS = "pipelines/overlapping-schedule-runs";
  /** An administrator's choice, in the solution folder. */
  static final String SAVED_FILE = "system/pipelines/server-runs.properties";

  /** Where the switch was decided. */
  public enum Source {
    /** An administrator chose it. */
    ADMINISTRATOR,
    /** pentaho.xml, {@code pipelines/server-runs}. */
    CONFIGURATION,
    /** pentaho.xml, the older {@code pipelines/use-run-service}. */
    OLDER_SETTING,
    /** Nowhere: runs in the server aren't allowed; they run only on workers. */
    NOT_SET
  }

  /**
   * The switch as it is now.
   *
   * @param changedBy who chose it, when an administrator did; otherwise null
   * @param changedAt when, likewise
   */
  public record ServerRuns( boolean allowed, Source source, String changedBy, Instant changedAt ) {
    public boolean decided() {
      return source != Source.NOT_SET;
    }
  }

  private final Supplier<Path> savedFile;

  public PipelineRunSettings() {
    this( PipelineRunSettings::defaultSavedFile );
  }

  PipelineRunSettings( Supplier<Path> savedFile ) {
    this.savedFile = savedFile;
  }

  private static Path defaultSavedFile() {
    IApplicationContext context = PentahoSystem.getApplicationContext();
    return context == null ? null : Path.of( context.getSolutionPath( SAVED_FILE ) );
  }

  /** Whether schedules and the other callers hand their pipelines to the run service: when runs in the server aren't allowed. */
  public boolean useRunService() {
    return !serverRuns().allowed();
  }

  public boolean overlappingScheduleRuns() {
    return isOn( OVERLAPPING_SCHEDULE_RUNS );
  }

  public ServerRuns serverRuns() {
    ServerRuns saved = saved();
    if ( saved != null ) {
      return saved;
    }
    String configured = setting( SERVER_RUNS );
    if ( "true".equalsIgnoreCase( configured ) || "false".equalsIgnoreCase( configured ) ) {
      return new ServerRuns( Boolean.parseBoolean( configured ), Source.CONFIGURATION, null, null );
    }
    if ( "true".equalsIgnoreCase( setting( USE_RUN_SERVICE ) ) ) {
      return new ServerRuns( false, Source.OLDER_SETTING, null, null );
    }
    return new ServerRuns( false, Source.NOT_SET, null, null );
  }

  /**
   * Saves an administrator's choice, which counts from now on, over pentaho.xml.
   *
   * @return the switch as it was before
   */
  public synchronized ServerRuns choose( boolean allowed, String by ) throws IOException {
    ServerRuns before = serverRuns();
    Path target = savedFile.get();
    if ( target == null ) {
      throw new IOException( "The server's solution folder isn't known" );
    }
    Properties values = new Properties();
    values.setProperty( "allowed", Boolean.toString( allowed ) );
    values.setProperty( "changed-by", by == null ? "" : by );
    values.setProperty( "changed-at", Instant.now().toString() );
    Files.createDirectories( target.getParent() );
    Path written = target.resolveSibling( target.getFileName() + ".new" );
    Files.deleteIfExists( written );
    try {
      Files.createFile( written, PosixFilePermissions.asFileAttribute( PosixFilePermissions.fromString( "rw-------" ) ) );
    } catch ( UnsupportedOperationException e ) {
      Files.createFile( written );
    }
    try ( Writer out = Files.newBufferedWriter( written, StandardCharsets.UTF_8 ) ) {
      values.store( out, "Whether pipelines may run inside this server (CWDI-327). Set on the Tray page." );
    }
    Files.move( written, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    return before;
  }

  /** The administrator's choice, or null. A file that can't be read doesn't allow anything it didn't say. */
  private ServerRuns saved() {
    Path file;
    try {
      file = savedFile.get();
    } catch ( RuntimeException e ) {
      return null;
    }
    if ( file == null || !Files.isRegularFile( file ) ) {
      return null;
    }
    Properties values = new Properties();
    try ( Reader in = Files.newBufferedReader( file, StandardCharsets.UTF_8 ) ) {
      values.load( in );
    } catch ( IOException e ) {
      logger.error( "Couldn't read " + file + "; pipelines don't run in this server until it can be read", e );
      return new ServerRuns( false, Source.ADMINISTRATOR, null, null );
    }
    String allowed = values.getProperty( "allowed", "" ).trim().toLowerCase( Locale.ROOT );
    if ( !allowed.equals( "true" ) && !allowed.equals( "false" ) ) {
      logger.error( file + " says neither true nor false; pipelines don't run in this server until it is set again" );
      return new ServerRuns( false, Source.ADMINISTRATOR, null, null );
    }
    Instant at = null;
    try {
      at = Instant.parse( values.getProperty( "changed-at", "" ) );
    } catch ( RuntimeException e ) {
      // not known
    }
    String by = values.getProperty( "changed-by", "" );
    return new ServerRuns( allowed.equals( "true" ), Source.ADMINISTRATOR, by.isEmpty() ? null : by, at );
  }

  private static String setting( String name ) {
    try {
      Object value = PentahoSystem.getSystemSetting( name, "" );
      return value == null ? "" : String.valueOf( value ).trim();
    } catch ( RuntimeException e ) {
      return "";
    }
  }

  private static boolean isOn( String setting ) {
    return "true".equalsIgnoreCase( setting( setting ) );
  }
}
