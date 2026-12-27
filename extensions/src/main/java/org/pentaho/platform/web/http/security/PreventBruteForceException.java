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



package org.pentaho.platform.web.http.security;

import org.springframework.security.core.AuthenticationException;

import java.time.Instant;

public class PreventBruteForceException extends AuthenticationException {

  // CWBA-948: when the lock ends, worked out by the server when it refused the sign-in. Kept in the session with the
  // exception, so the sign-in page can say when to try again; nothing in a link can set it.
  private final transient Instant lockedUntil;

  public PreventBruteForceException( String message ) {
    this( message, (Instant) null );
  }

  public PreventBruteForceException( String message, Throwable throwable ) {
    super( message, throwable );
    this.lockedUntil = null;
  }

  public PreventBruteForceException( String message, Instant lockedUntil ) {
    super( message );
    this.lockedUntil = lockedUntil;
  }

  /** When the lock ends, or null if not known. */
  public Instant getLockedUntil() {
    return lockedUntil;
  }
}
