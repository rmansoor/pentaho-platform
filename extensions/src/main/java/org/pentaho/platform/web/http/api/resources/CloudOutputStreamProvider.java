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

  // this run's state, never saved with the job (CWBA-377: a failed upload must fail the run)
  private transient volatile boolean runMarked;
  private transient volatile boolean opened;
  private transient volatile boolean closed;
  private transient volatile String failure;

  /** {@link CloudRunActionInvoker}, before the run: only a run it watches may write. */
  void beginRun() {
    runMarked = true;
    opened = false;
    closed = false;
    failure = null;
  }

  /** After the run: why its output wasn't saved, or null when it was. */
  String endRun() {
    runMarked = false;
    String where = "the cloud connection " + connectionId;
    if ( failure != null ) {
      return "Schedule \"" + scheduleName + "\": " + failure;
    }
    if ( !opened ) {
      return "Schedule \"" + scheduleName + "\" produced no output for " + where + ", so nothing was saved.";
    }
    if ( !closed ) {
      return "Schedule \"" + scheduleName + "\" didn't finish its output for " + where + ", so nothing was saved.";
    }
    return null;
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
      return new Upload( out, key, where );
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

  /** The cloud stream; a failed upload on close is logged before it is thrown. */
  private final class Upload extends FilterOutputStream {
    private final String key;
    private final String where;

    Upload( OutputStream out, String key, String where ) {
      super( out );
      this.key = key;
      this.where = where;
    }

    @Override
    public void write( byte[] b, int off, int len ) throws IOException {
      out.write( b, off, len );
    }

    @Override
    public void close() throws IOException {
      if ( closed ) {
        return;
      }
      try {
        super.close();
        closed = true;
      } catch ( IOException | RuntimeException e ) {
        failure = "couldn't save " + key + " to " + where + ": " + e.getMessage();
        logger.error( "Schedule \"" + scheduleName + "\" couldn't save " + key + " to " + where + ": " + e.getMessage() );
        throw e;
      }
    }
  }
}
