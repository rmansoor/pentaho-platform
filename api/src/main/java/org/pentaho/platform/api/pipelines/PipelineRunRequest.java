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

package org.pentaho.platform.api.pipelines;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What to run and how. Made with {@link #ofFile} or {@link #ofContent}.
 *
 * <p>{@link #toString()} leaves out the content and the values of parameters, variables and arguments, because they can
 * be confidential. Don't log them either.
 */
public final class PipelineRunRequest {

  private final String path;
  private final PipelineKind kind;
  private final String content;
  private final PipelineRunOrigin origin;
  private final String originId;
  private final String originName;
  private final String requestId;
  private final Map<String, String> parameters;
  private final Map<String, String> variables;
  private final List<String> arguments;
  private final String logLevel;
  private final boolean safeMode;
  private final boolean gatherMetrics;
  private final String startEntry;
  private final boolean skipIfUnfinished;
  private final String previewStep;
  private final int previewRows;
  private final Duration waitLimit;
  private final Duration runLimit;
  private final int attempts;
  private final String endListener;
  private final Map<String, String> endContext;

  private PipelineRunRequest( Builder b ) {
    path = b.path;
    kind = b.kind;
    content = b.content;
    origin = b.origin;
    originId = b.originId;
    originName = b.originName;
    requestId = b.requestId;
    parameters = Map.copyOf( b.parameters );
    variables = Map.copyOf( b.variables );
    arguments = List.copyOf( b.arguments );
    logLevel = b.logLevel;
    safeMode = b.safeMode;
    gatherMetrics = b.gatherMetrics;
    startEntry = b.startEntry;
    skipIfUnfinished = b.skipIfUnfinished;
    previewStep = b.previewStep;
    previewRows = b.previewRows;
    waitLimit = b.waitLimit;
    runLimit = b.runLimit;
    attempts = b.attempts;
    endListener = b.endListener;
    endContext = Map.copyOf( b.endContext );
  }

  /** Runs the saved version of a file. {@code path} is its repository path, ending in .ktr or .kjb. */
  public static Builder ofFile( String path, PipelineRunOrigin origin ) {
    String p = Objects.requireNonNull( path, "path" ).toLowerCase( java.util.Locale.ROOT );
    if ( !p.startsWith( "/" ) || !( p.endsWith( ".ktr" ) || p.endsWith( ".kjb" ) ) ) {
      throw new IllegalArgumentException( "path must be the repository path of a .ktr or .kjb file" );
    }
    Builder b = new Builder( origin );
    b.path = path;
    b.kind = p.endsWith( ".kjb" ) ? PipelineKind.JOB : PipelineKind.TRANSFORMATION;
    return b;
  }

  /**
   * Runs content that isn't saved, or not yet.
   *
   * @param content the transformation's or job's XML
   * @param path    the repository path it belongs to, for names relative to it; null when it has none
   */
  public static Builder ofContent( PipelineKind kind, String content, String path, PipelineRunOrigin origin ) {
    Builder b = new Builder( origin );
    b.kind = Objects.requireNonNull( kind, "kind" );
    b.content = Objects.requireNonNull( content, "content" );
    b.path = path;
    return b;
  }

  /** The repository path; null for content that has none. */
  public String path() {
    return path;
  }

  public PipelineKind kind() {
    return kind;
  }

  /** The XML to run; null when the saved version of {@link #path()} runs. */
  public String content() {
    return content;
  }

  public PipelineRunOrigin origin() {
    return origin;
  }

  /** What started it, such as the schedule's job id; for {@link IPipelineRunService#unfinished}. May be null. */
  public String originId() {
    return originId;
  }

  /** What started it, as people know it, such as the schedule's name; for lists only. May be null. */
  public String originName() {
    return originName;
  }

  /**
   * The same id submitted twice by one user gives the first run again instead of a second one, so a caller that got no
   * answer can repeat its call. Null when the caller doesn't repeat.
   * The same id with another file or other values is refused as
   * {@link PipelineRunRefused.Kind#REQUEST_ID_REUSED}.
   */
  public String requestId() {
    return requestId;
  }

  public Map<String, String> parameters() {
    return parameters;
  }

  public Map<String, String> variables() {
    return variables;
  }

  public List<String> arguments() {
    return arguments;
  }

  /** Kettle's code for the level, such as {@code Basic} (the default) or {@code Detailed}. */
  public String logLevel() {
    return logLevel;
  }

  public boolean safeMode() {
    return safeMode;
  }

  /** Whether Kettle gathers its performance metrics during the run. */
  public boolean gatherMetrics() {
    return gatherMetrics;
  }

  /** The name of the entry a job starts at; null for its start entry. */
  public String startEntry() {
    return startEntry;
  }

  /** Whether nothing is to be queued while an earlier run with this origin and {@link #originId()} hasn't ended. */
  public boolean skipIfUnfinished() {
    return skipIfUnfinished;
  }

  /** For a preview, the step whose rows are wanted: only this step and those that feed it run. Null for a full run. */
  public String previewStep() {
    return previewStep;
  }

  /** For a preview, the most rows to keep for each step; 0 for a full run. */
  public int previewRows() {
    return previewRows;
  }

  public boolean isPreview() {
    return previewRows > 0;
  }

  /** How long the run may wait for a worker; null for the server's limit for this origin. */
  public Duration waitLimit() {
    return waitLimit;
  }

  /** How long the run may take; null for the server's limit. */
  public Duration runLimit() {
    return runLimit;
  }

  /** How often the run may start when its worker is lost; 1 (the default) means never again. */
  public int attempts() {
    return attempts;
  }

  /** The {@link IPipelineRunEndListener#id() id} of the listener to tell about the end; null for none. */
  public String endListener() {
    return endListener;
  }

  /** What the end listener gets back with the run. */
  public Map<String, String> endContext() {
    return endContext;
  }

  @Override
  public String toString() {
    return "PipelineRunRequest[" + kind + " " + ( path == null ? "without a path" : path ) + ( content == null ? "" : ", content given" )
      + ", origin=" + origin + ( originId == null ? "" : " " + originId ) + ( isPreview() ? ", preview" : "" ) + "]";
  }

  public static final class Builder {
    private final PipelineRunOrigin origin;
    private String path;
    private PipelineKind kind;
    private String content;
    private String originId;
    private String originName;
    private String requestId;
    private Map<String, String> parameters = Map.of();
    private Map<String, String> variables = Map.of();
    private List<String> arguments = List.of();
    private String logLevel = "Basic";
    private boolean safeMode;
    private boolean gatherMetrics;
    private String startEntry;
    private boolean skipIfUnfinished;
    private String previewStep;
    private int previewRows;
    private Duration waitLimit;
    private Duration runLimit;
    private int attempts = 1;
    private String endListener;
    private Map<String, String> endContext = Map.of();

    private Builder( PipelineRunOrigin origin ) {
      this.origin = Objects.requireNonNull( origin, "origin" );
    }

    /** What started the run: its id, and its name for lists. Either may be null. */
    public Builder startedBy( String id, String name ) {
      this.originId = id;
      this.originName = name;
      return this;
    }

    public Builder requestId( String id ) {
      this.requestId = id;
      return this;
    }

    public Builder parameters( Map<String, String> values ) {
      this.parameters = Objects.requireNonNull( values, "parameters" );
      return this;
    }

    public Builder variables( Map<String, String> values ) {
      this.variables = Objects.requireNonNull( values, "variables" );
      return this;
    }

    public Builder arguments( List<String> values ) {
      this.arguments = Objects.requireNonNull( values, "arguments" );
      return this;
    }

    /** Null keeps the default, {@code Basic}. */
    public Builder logLevel( String code ) {
      this.logLevel = code == null ? "Basic" : code;
      return this;
    }

    public Builder safeMode( boolean on ) {
      this.safeMode = on;
      return this;
    }

    public Builder gatherMetrics( boolean on ) {
      this.gatherMetrics = on;
      return this;
    }

    /** Starts a job at this entry; null for its start entry. Only for jobs. */
    public Builder startEntry( String name ) {
      if ( name != null && kind != PipelineKind.JOB ) {
        throw new IllegalArgumentException( "only a job can start at an entry" );
      }
      this.startEntry = name;
      return this;
    }

    /**
     * Queues nothing while an earlier run of the current user with the same origin and id ({@link #startedBy}) hasn't
     * ended; {@link IPipelineRunService#submit} then returns that run as
     * {@link PipelineRunSubmission.Outcome#SKIPPED}. Needs an id.
     */
    public Builder skipIfUnfinished() {
      this.skipIfUnfinished = true;
      return this;
    }

    /**
     * Makes it a preview.
     *
     * @param step run only this step and those that feed it; null for the whole pipeline
     * @param rows the most rows to keep for each step, at least 1; the server may keep fewer
     */
    public Builder preview( String step, int rows ) {
      if ( rows < 1 ) {
        throw new IllegalArgumentException( "a preview keeps at least 1 row" );
      }
      this.previewStep = step;
      this.previewRows = rows;
      return this;
    }

    public Builder waitLimit( Duration limit ) {
      this.waitLimit = positive( limit, "waitLimit" );
      return this;
    }

    public Builder runLimit( Duration limit ) {
      this.runLimit = positive( limit, "runLimit" );
      return this;
    }

    public Builder attempts( int most ) {
      if ( most < 1 ) {
        throw new IllegalArgumentException( "attempts must be at least 1" );
      }
      this.attempts = most;
      return this;
    }

    /**
     * Tells a listener when the run ends, also after a restart of the server. It is part of the request, so a run is
     * never queued without its listener.
     *
     * @param listenerId the {@link IPipelineRunEndListener#id()}
     * @param context    what the listener needs to know; stored with the run, so nothing confidential
     */
    public Builder onEnd( String listenerId, Map<String, String> context ) {
      this.endListener = Objects.requireNonNull( listenerId, "listenerId" );
      this.endContext = Objects.requireNonNull( context, "context" );
      return this;
    }

    public PipelineRunRequest build() {
      if ( skipIfUnfinished && originId == null ) {
        throw new IllegalArgumentException( "skipIfUnfinished needs the id of what started the run" );
      }
      return new PipelineRunRequest( this );
    }

    private static Duration positive( Duration d, String name ) {
      if ( d != null && ( d.isZero() || d.isNegative() ) ) {
        throw new IllegalArgumentException( name + " must be positive" );
      }
      return d;
    }
  }
}
