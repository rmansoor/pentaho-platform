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

package org.pentaho.platform.web.http.api.resources;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * A scheduled or background run's output written to a cloud connection (CWBA-377) instead of the
 * repository. It is stored in the job like {@link RepositoryFileStreamProvider}, whose input file, name,
 * timestamp format and overwrite setting it keeps; the output goes through the data-access plugin's
 * {@link ICloudOutputTarget}, as the run's user (the schedule's owner), checked again at every run.
 *
 * <p>Its output path, as the scheduler sees it, is the owner's home folder ({@code /home/<owner>/<name>.*}),
 * so the scheduler plugin's output-path resolver, which sends any path that isn't a repository folder to a
 * fallback, leaves it as it is. Nothing is written there: {@link #getOutputStream()} writes to the cloud
 * only, and fails the run rather than falling back. Its string form names the real target
 * ({@code outputFile = cloud:<id>/<folder>/<name>.*}), which is what the console reads back.</p>
 */
public class CloudOutputStreamProvider extends RepositoryFileStreamProvider {
  private static final long serialVersionUID = 3772210531911004377L;
  private static final Log logger = LogFactory.getLog( CloudOutputStreamProvider.class );
  static final String CREATE_CONTENT = "org.pentaho.repository.create";

  private String connectionId;
  /** Relative to the connection's root; "" is the root. */
  private String folder;
  private String scheduleName;

  // this run's state, never saved with the job (CWBA-377: a failed upload must fail the run, and a failed
  // run must not save a partial output)
  private transient volatile boolean runMarked;
  private transient volatile boolean opened;
  private transient volatile boolean finished;
  private transient volatile String failure;
  private transient volatile Upload upload;

  /** {@link CloudRunActionInvoker}, before the run: only a run it watches may write. */
  void beginRun() {
    runMarked = true;
    opened = false;
    finished = false;
    failure = null;
    upload = null;
  }

  /**
   * After the run, once its outcome is known: the output is saved only when the action succeeded and
   * finished it; otherwise it is abandoned, never uploaded. Closing the stream during the run (the report
   * engine or the scheduler may) only marks it finished, so a report that fails halfway can't save a
   * partial output, nor replace a good one.
   *
   * @return why the output wasn't saved, or null when it was
   */
  String endRun( boolean actionSucceeded ) {
    runMarked = false;
    String where = "the cloud connection " + connectionId;
    try {
      if ( failure != null ) {
        return "Schedule \"" + scheduleName + "\": " + failure;
      }
      if ( !opened ) {
        return "Schedule \"" + scheduleName + "\" produced no output for " + where + ", so nothing was saved.";
      }
      if ( !actionSucceeded ) {
        return "Schedule \"" + scheduleName + "\" failed, so its output wasn't saved to " + where + ".";
      }
      if ( !finished ) {
        return "Schedule \"" + scheduleName + "\" didn't finish its output for " + where + ", so nothing was saved.";
      }
      upload.commit();
      return failure == null ? null : "Schedule \"" + scheduleName + "\": " + failure;
    } finally {
      if ( upload != null ) {
        upload.abandonIfOpen();
      }
    }
  }

  public CloudOutputStreamProvider( String inputFilePath, String ownerHomeOutputPath, boolean autoCreateUniqueFilename,
                                    String appendDateFormat, String connectionId, String folder, String scheduleName ) {
    super( inputFilePath, ownerHomeOutputPath, autoCreateUniqueFilename, appendDateFormat );
    this.connectionId = connectionId;
    this.folder = folder == null ? "" : folder;
    this.scheduleName = scheduleName;
  }

  public CloudOutputStreamProvider() {
  }

  public String getConnectionId() {
    return connectionId;
  }

  public String getFolder() {
    return folder;
  }

  /** {@code cloud:<id>/<folder>}, as a schedule request names it. */
  public String getTarget() {
    return ICloudOutputTarget.SCHEME + connectionId + ( folder.isEmpty() ? "" : "/" + folder );
  }

  /**
   * The connection id and folder of a {@code cloud:<id>[/<folder>]} output; null when {@code outputFile}
   * doesn't name a cloud target. The folder has no leading or trailing "/" ("" for the root); a full output
   * path ({@code …/<name>.*}) names its folder.
   */
  public static String[] parseTarget( String outputFile ) {
    if ( outputFile == null || !outputFile.trim().startsWith( ICloudOutputTarget.SCHEME ) ) {
      return null;
    }
    String rest = outputFile.trim().substring( ICloudOutputTarget.SCHEME.length() );
    if ( rest.endsWith( ".*" ) ) {
      rest = rest.substring( 0, Math.max( rest.lastIndexOf( '/' ), 0 ) );
    }
    int slash = rest.indexOf( '/' );
    String id = slash < 0 ? rest : rest.substring( 0, slash );
    String folder = slash < 0 ? "" : rest.substring( slash + 1 );
    while ( folder.endsWith( "/" ) ) {
      folder = folder.substring( 0, folder.length() - 1 );
    }
    return new String[] { id, folder };
  }

  /** The name the output gets, with its timestamp and extension, as for the repository. */
  String objectName() {
    String path = getTempOutputFilePath();
    return path.substring( path.lastIndexOf( '/' ) + 1 );
  }

  @Override
  public OutputStream getOutputStream() throws Exception {
    if ( !runMarked ) {
      // a run that didn't go through CloudRunActionInvoker couldn't report a failed upload: write nothing
      String message = "This server can't confirm uploads to cloud connections, so nothing was saved.";
      logger.error( "Schedule \"" + scheduleName + "\": " + message );
      throw new IOException( message );
    }
    String user = PentahoSessionHolder.getSession() != null ? PentahoSessionHolder.getSession().getName() : null;
    ICloudOutputTarget target = PentahoSystem.get( ICloudOutputTarget.class );
    String where = "the cloud connection " + connectionId;
    try {
      if ( target == null ) {
        throw new IOException( "Cloud output isn't available on this server, so nothing was saved." );
      }
      String described = target.describe( connectionId );
      if ( described != null ) {
        where = "\"" + described + "\"";
      }
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      if ( policy != null && !policy.isAllowed( CREATE_CONTENT ) ) {
        throw new IOException( user + " isn't allowed to create content, so nothing was saved to " + where + "." );
      }
      // an HTML report also writes its images, to the repository: not for a cloud run
      String mime = getStreamingAction() != null ? getStreamingAction().getMimeType( null ) : null;
      if ( mime != null && mime.toLowerCase().contains( "html" ) ) {
        throw new IOException( "HTML output can't be saved to " + where + ": choose PDF, Excel or CSV for this report." );
      }
      ICloudOutputTarget.Check check = target.check( connectionId, folder, user );
      if ( check != ICloudOutputTarget.Check.OK ) {
        throw new IOException( problem( check, user, where ) );
      }
      String key = ( folder.isEmpty() ? "" : folder + "/" ) + objectName();
      OutputStream out = target.open( connectionId, key, user, scheduleName, !autoCreateUniqueFilename() );
      opened = true;
      upload = new Upload( out, key, where );
      return upload;
    } catch ( IOException | RuntimeException e ) {
      failure = e.getMessage();
      // the scheduler logs a failed run, but may close streams quietly: say it plainly here too
      logger.error( "Schedule \"" + scheduleName + "\" couldn't save its output to " + where + ": " + e.getMessage() );
      throw e;
    }
  }

  /** The sentence a failed check gives, for the run's log and the person scheduling. */
  public static String problem( ICloudOutputTarget.Check check, String user, String where ) {
    switch ( check ) {
      case NO_CONNECTION:
        return where + " no longer exists, so nothing was saved.";
      case OUTPUT_NOT_ALLOWED:
        return where + " doesn't allow scheduled output any more, so nothing was saved.";
      case NOT_SHARED:
        return where + " isn't shared with " + user + ", so nothing was saved.";
      case BAD_PATH:
        return "The folder isn't under the root of " + where + ", so nothing was saved.";
      default:
        return "Nothing was saved to " + where + ".";
    }
  }

  @Override
  public String toString() {
    String name = getOutputPath() == null ? "" : getOutputPath().substring( getOutputPath().lastIndexOf( '/' ) + 1 );
    return "input file = " + getInputFilePath() + ":outputFile = " + getTarget() + "/" + name;
  }

  /**
   * The cloud stream. Closing it during the run only marks the output finished; {@link #commit()} uploads it
   * (the target's stream uploads when closed), {@link #abandonIfOpen()} drops it without uploading.
   */
  private final class Upload extends FilterOutputStream {
    private final String key;
    private final String where;
    private boolean done;

    Upload( OutputStream out, String key, String where ) {
      super( out );
      this.key = key;
      this.where = where;
    }

    @Override
    public void write( byte[] b, int off, int len ) throws IOException {
      if ( finished ) {
        throw new IOException( "The output was already finished." );
      }
      out.write( b, off, len );
    }

    @Override
    public void write( int b ) throws IOException {
      if ( finished ) {
        throw new IOException( "The output was already finished." );
      }
      out.write( b );
    }

    @Override
    public void flush() throws IOException {
      out.flush();
    }

    /** During the run: the output is complete, not yet saved. */
    @Override
    public void close() {
      finished = true;
    }

    /** After a successful run: upload it (the target's stream uploads on close). */
    void commit() {
      done = true;
      try {
        out.close();
      } catch ( IOException | RuntimeException e ) {
        failure = "couldn't save " + key + " to " + where + ": " + e.getMessage();
        logger.error( "Schedule \"" + scheduleName + "\" couldn't save " + key + " to " + where + ": " + e.getMessage() );
      }
    }

    /**
     * Drops an output that wasn't committed: the target's stream is aborted if it can be (its public
     * abort() method), so nothing is uploaded; one that can't be is left unclosed, never uploaded.
     */
    void abandonIfOpen() {
      if ( done ) {
        return;
      }
      done = true;
      try {
        java.lang.reflect.Method abort = out.getClass().getMethod( "abort" );
        abort.invoke( out );
      } catch ( NoSuchMethodException e ) {
        logger.warn( "Schedule \"" + scheduleName + "\": the output for " + where
          + " wasn't saved; its temporary copy is left until the server stops (the target can't abort it)" );
      } catch ( Exception e ) {
        logger.warn( "Schedule \"" + scheduleName + "\": couldn't abort the output for " + where + ": " + e.getMessage() );
      }
    }
  }
}
