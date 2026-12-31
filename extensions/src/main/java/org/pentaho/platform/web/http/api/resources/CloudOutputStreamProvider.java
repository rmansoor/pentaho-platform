/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;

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
 *
 * <p>HTML (CWBA-541): only for a {@code .prpt} report, as one page with its pictures in it
 * ({@link #prepareHtmlPage}, {@link HtmlPagePictures}). The page is kept in a temporary file during the run and
 * uploaded once after a successful run; its pictures and the file are deleted whatever the outcome.</p>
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
  // CWBA-541: this run's HTML page, when it is one
  private transient volatile String pageToken;
  private transient volatile long runStarted;
  private transient volatile File page;

  /** The report engine's parameters for an HTML page with its pictures in it (CWBA-541). */
  static final String USE_JCR = "useJcr";
  static final String OUTPUT_TARGET = "output-target";
  static final String CONTENT_HANDLER_PATTERN = "content-handler-pattern";
  static final String HTML_STREAM = "table/html;page-mode=stream";
  /** System setting: the largest HTML page with its pictures, in MB. */
  static final String MAX_HTML_MB = "scheduler.cloud-html-max-mb";
  static final long DEFAULT_MAX_HTML_MB = 50;
  private static final SecureRandom RANDOM = new SecureRandom();

  /** {@link CloudRunActionInvoker}, before the run: only a run it watches may write. */
  void beginRun() {
    runMarked = true;
    opened = false;
    finished = false;
    failure = null;
    upload = null;
    pageToken = null;
    page = null;
    runStarted = System.currentTimeMillis();
  }

  /**
   * CWBA-541: for a {@code .prpt} report, has the engine write any HTML as one long page whose pictures go to the
   * server's temporary folder, linked with a token that is random for this run, so they can be put into the page
   * afterwards. HTML from anything else is refused when the output is opened.
   *
   * <p>CWBA-1428: every report run is prepared, not only one whose {@code output-target} names HTML. The engine can
   * write HTML without being asked: a schedule kept at the default type has no output-target (the engine then writes
   * the report's preferred type, else one long HTML page), and a report can lock its own type. The picture settings
   * only matter if the engine writes HTML. A requested HTML type is still turned into one long page; a requested PDF,
   * Excel or CSV is left as it is.</p>
   */
  void prepareHtmlPage( Map<String, Object> params ) {
    String input = getInputFilePath();
    if ( input == null || !input.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      return;
    }
    Object target = params.get( OUTPUT_TARGET );
    boolean askedForHtml = target != null && String.valueOf( target ).toLowerCase( Locale.ROOT ).contains( "html" );
    byte[] random = new byte[ 16 ];
    RANDOM.nextBytes( random );
    StringBuilder token = new StringBuilder();
    for ( byte b : random ) {
      token.append( String.format( "%02x", b ) );
    }
    pageToken = token.toString();
    params.put( USE_JCR, Boolean.FALSE );
    if ( askedForHtml ) {
      params.put( OUTPUT_TARGET, HTML_STREAM );
    }
    params.put( CONTENT_HANDLER_PATTERN, HtmlPagePictures.pattern( pageToken ) );
  }

  /** The server's temporary folder, where the report engine writes an HTML page's pictures. */
  static File pictureFolder() {
    org.pentaho.platform.api.engine.IApplicationContext ctx = PentahoSystem.getApplicationContext();
    return ctx == null ? null : new File( ctx.getFileOutputPath( "system/tmp/" ) );
  }

  static long maxHtmlBytes() {
    long mb = DEFAULT_MAX_HTML_MB;
    try {
      String v = PentahoSystem.getSystemSetting( MAX_HTML_MB, null );
      if ( v != null && Long.parseLong( v.trim() ) > 0 ) {
        mb = Long.parseLong( v.trim() );
      }
    } catch ( RuntimeException e ) {
      // the default
    }
    return mb * 1024 * 1024;
  }

  private HtmlPagePictures pictures() {
    File folder = pictureFolder();
    return pageToken == null || folder == null ? null : new HtmlPagePictures( pageToken, folder, runStarted, maxHtmlBytes() );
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
      cleanUpPage();
    }
  }

  /** CWBA-541: deletes the HTML page's temporary file and this run's pictures, whatever the outcome. */
  private void cleanUpPage() {
    File f = page;
    page = null;
    if ( f == null ) {
      return;
    }
    try {
      HtmlPagePictures pictures = pictures();
      if ( pictures != null && f.isFile() && f.length() <= maxHtmlBytes() ) {
        for ( File picture : pictures.picturesOf( Files.readAllBytes( f.toPath() ) ) ) {
          Files.deleteIfExists( picture.toPath() );
        }
      }
    } catch ( IOException | RuntimeException e ) {
      logger.warn( "Schedule \"" + scheduleName + "\": couldn't delete the pictures of its HTML page: " + e.getMessage() );
    } finally {
      try {
        Files.deleteIfExists( f.toPath() );
      } catch ( IOException e ) {
        logger.warn( "Schedule \"" + scheduleName + "\": couldn't delete " + f + ": " + e.getMessage() );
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
      // HTML writes its pictures apart: only a report's page, with its pictures put in afterwards (CWBA-541)
      String mime = getStreamingAction() != null ? getStreamingAction().getMimeType( null ) : null;
      boolean html = mime != null && mime.toLowerCase( Locale.ROOT ).contains( "html" );
      if ( html && ( pageToken == null || pictureFolder() == null ) ) {
        throw new IOException( "HTML output can be saved to " + where + " only for a report (.prpt): choose PDF, Excel or CSV for this file." );
      }
      ICloudOutputTarget.Check check = target.check( connectionId, folder, user );
      if ( check != ICloudOutputTarget.Check.OK ) {
        throw new IOException( problem( check, user, where ) );
      }
      String key = ( folder.isEmpty() ? "" : folder + "/" ) + objectName();
      if ( html ) {
        // nothing goes to the connection until the run has ended well: the page waits in a file of its own
        page = Files.createTempFile( "helix-cloud-page-", ".html" ).toFile();
        opened = true;
        upload = new Upload( Files.newOutputStream( page.toPath() ), key, where, true );
        return upload;
      }
      OutputStream out = target.open( connectionId, key, user, scheduleName, !autoCreateUniqueFilename() );
      opened = true;
      upload = new Upload( out, key, where, false );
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
      case NOT_SHARED:
        return where + " doesn't exist or isn't shared with " + user + ", so nothing was saved.";
      case OUTPUT_NOT_ALLOWED:
        return where + " doesn't allow scheduled output any more, so nothing was saved.";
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
    /** CWBA-541: out is the page's temporary file; the pictures are put in and it is uploaded at commit. */
    private final boolean htmlPage;
    private boolean done;

    Upload( OutputStream out, String key, String where, boolean htmlPage ) {
      super( out );
      this.key = key;
      this.where = where;
      this.htmlPage = htmlPage;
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
      if ( htmlPage ) {
        commitPage();
        return;
      }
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
    /** The page's temporary file, with this run's pictures put in, uploaded as the run's user. */
    private void commitPage() {
      try {
        out.close();
        File f = page;
        long max = maxHtmlBytes();
        if ( f == null || f.length() > max ) {
          throw new IOException( "The HTML page would be larger than the limit of " + ( max / ( 1024 * 1024 ) )
            + " MB, so nothing was saved. Choose PDF, or show fewer rows or pictures." );
        }
        byte[] html;
        try ( InputStream in = Files.newInputStream( f.toPath() ) ) {
          html = in.readAllBytes();
        }
        byte[] whole = pictures().embed( html );
        String user = PentahoSessionHolder.getSession() != null ? PentahoSessionHolder.getSession().getName() : null;
        ICloudOutputTarget target = PentahoSystem.get( ICloudOutputTarget.class );
        if ( target == null ) {
          throw new IOException( "Cloud output isn't available on this server, so nothing was saved." );
        }
        // the owner's access is checked again for the upload, as for any output
        ICloudOutputTarget.Check check = target.check( connectionId, folder, user );
        if ( check != ICloudOutputTarget.Check.OK ) {
          throw new IOException( problem( check, user, where ) );
        }
        OutputStream cloud = target.open( connectionId, key, user, scheduleName, !autoCreateUniqueFilename() );
        try {
          cloud.write( whole );
        } catch ( IOException | RuntimeException e ) {
          // a page written halfway is never uploaded
          abort( cloud );
          throw e;
        }
        cloud.close();
      } catch ( IOException | RuntimeException e ) {
        failure = "couldn't save " + key + " to " + where + ": " + e.getMessage();
        logger.error( "Schedule \"" + scheduleName + "\" couldn't save " + key + " to " + where + ": " + e.getMessage() );
      }
    }

    void abandonIfOpen() {
      if ( done ) {
        return;
      }
      done = true;
      if ( htmlPage ) {
        // only a local file: closed here and deleted with the pictures
        try {
          out.close();
        } catch ( IOException e ) {
          // deleted anyway
        }
        return;
      }
      abort( out );
    }

    /** Aborts a target's stream if it can be (its public abort() method), so nothing is uploaded. */
    private void abort( OutputStream stream ) {
      try {
        java.lang.reflect.Method abort = stream.getClass().getMethod( "abort" );
        abort.invoke( stream );
      } catch ( NoSuchMethodException e ) {
        logger.warn( "Schedule \"" + scheduleName + "\": the output for " + where
          + " wasn't saved; its temporary copy is left until the server stops (the target can't abort it)" );
      } catch ( Exception e ) {
        logger.warn( "Schedule \"" + scheduleName + "\": couldn't abort the output for " + where + ": " + e.getMessage() );
      }
    }
  }
}
