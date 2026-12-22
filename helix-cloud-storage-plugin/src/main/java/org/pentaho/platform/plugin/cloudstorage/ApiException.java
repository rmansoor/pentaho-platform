/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.plugin.cloudstorage;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * A refused request to the connections API, answered as {@code {code, message, path?, problems?}} with the code's
 * status: the same JSON the connections API answered with while it was in data-access, so the console reads both.
 */
public class ApiException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** The codes this API uses, each with its HTTP status. */
  public enum Code {
    INVALID_REQUEST( 400 ),
    FORBIDDEN( 403 ),
    NOT_FOUND( 404 ),
    CONFLICT( 409 ),
    IN_USE( 409 ),
    VALIDATION_FAILED( 422 ),
    SOURCE_FAILED( 422 ),
    INTERNAL( 500 );

    private final int status;

    Code( int status ) {
      this.status = status;
    }

    public int getStatus() {
      return status;
    }

    /** "IN_USE" -> "in-use", the form used in JSON. */
    public String wire() {
      return name().toLowerCase( Locale.ROOT ).replace( '_', '-' );
    }
  }

  /** One field at fault: its path ("settings.region") and what is wrong. */
  public record Problem( String path, String message ) {
    public String getPath() {
      return path;
    }

    public String getMessage() {
      return message;
    }
  }

  private final Code code;
  private final String path;
  private final transient List<Problem> problems;

  public ApiException( Code code, String message ) {
    this( code, "", message, Collections.emptyList(), null );
  }

  public ApiException( Code code, String path, String message, List<Problem> problems, Throwable cause ) {
    super( message, cause );
    this.code = code;
    this.path = path == null ? "" : path;
    this.problems = problems == null ? Collections.emptyList() : Collections.unmodifiableList( problems );
  }

  public Code getCode() {
    return code;
  }

  public String getPath() {
    return path;
  }

  public List<Problem> getProblems() {
    return problems;
  }
}
