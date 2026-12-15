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
package org.pentaho.platform.api.vfs;

/**
 * Why a call to {@link IVfsConnectionService} failed. The message is written for the person who called, never holds a
 * secret, and may name a bucket or a host: show it to administrators and to users who may use the connection, not to
 * anonymous callers. {@link #getKind()} says how to answer (see the HTTP status in each constant).
 */
public class VfsConnectionException extends Exception {
  private static final long serialVersionUID = 1L;

  /** The cause, for a host that maps failures to answers. */
  public enum Kind {
    /** 404: there is no such connection, file or folder. */
    NOT_FOUND,
    /** 403: the acting user has no share that grants the permission the call needs. */
    FORBIDDEN,
    /** 409: a file is already there and the call did not ask to replace it. */
    ALREADY_EXISTS,
    /** 400: the path is not a valid relative path under the connection's root (see the library's VfsPath rules). */
    INVALID_PATH,
    /** 502: the storage refused the connection's own credentials. The user is not at fault; an administrator fixes it. */
    STORAGE_DENIED,
    /** 502: the storage could not be reached, or failed. */
    UNAVAILABLE,
    /** 409: a folder is not empty, so it cannot be deleted. */
    NOT_EMPTY,
    /** 501: the storage type cannot do this (for example server-side copy). */
    UNSUPPORTED,
    /** 500: the server cannot decrypt the connection's stored secrets (another server's key); an administrator re-enters them. */
    SECRETS_UNREADABLE
  }

  private final Kind kind;

  public VfsConnectionException( Kind kind, String message ) {
    super( message );
    this.kind = kind;
  }

  public VfsConnectionException( Kind kind, String message, Throwable cause ) {
    super( message, cause );
    this.kind = kind;
  }

  public Kind getKind() {
    return kind;
  }
}
