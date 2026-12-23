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

/**
 * Why {@link IPipelineRunService#submit} didn't queue a run. The message is for the person who asked: it names the step,
 * connection or file at fault and never holds a password or a parameter's value.
 */
public class PipelineRunRefused extends Exception {
  private static final long serialVersionUID = 1L;

  /** The cause, for a caller that maps it to an answer. */
  public enum Kind {
    /** 403: the user may not run pipelines. */
    NOT_ALLOWED,
    /** 404: there is no such file, or the user may not read it. */
    NOT_FOUND,
    /** 422: the pipeline can't run as it is, for example because a connection or a pipeline it calls isn't there. */
    INVALID,
    /** 429: the user, or the server, has as many runs as it may. */
    TOO_MANY,
    /** 503: no place to run pipelines is set up. */
    NOT_CONFIGURED,
    /** 503: the queue can't be reached. */
    UNREACHABLE,
    /**
     * 409: the pipeline needs an administrator's approval before it may run this way, for example a schedule of a person
     * without administrator rights whose pipeline has script steps. The message says what to ask for.
     */
    APPROVAL_NEEDED,
    /** 409: the user has sent this {@link PipelineRunRequest#requestId()} before, with another file or other values. */
    REQUEST_ID_REUSED
  }

  private final Kind kind;

  public PipelineRunRefused( Kind kind, String message ) {
    super( message );
    this.kind = kind;
  }

  public PipelineRunRefused( Kind kind, String message, Throwable cause ) {
    super( message, cause );
    this.kind = kind;
  }

  public Kind getKind() {
    return kind;
  }
}
