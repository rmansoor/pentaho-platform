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

import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The server's VFS connections: named, shared connections to file storage (Amazon S3 and S3-compatible stores, Azure
 * Storage, Google Cloud Storage, and others as providers are added) that plugins read and write through, without ever
 * seeing a secret, a provider or a storage client. One implementation runs in the server and registers itself in
 * {@code PentahoSystem}; get it with {@code PentahoSystem.get( IVfsConnectionService.class )}.
 *
 * <h2>The acting user</h2>
 * Every method takes {@code actingUser} first: the user the call is made for. It is <b>the caller</b> when a person
 * acts, and <b>the schedule's owner</b> when a scheduled run acts. The service decides on that user alone: it reads
 * the user's roles from the platform's user and role service <i>on every call</i>, never from a session, a token or a
 * cache, so removing a role or a share stops the very next call. (A call already reading a stream is not interrupted.)
 * Callers pass a name that comes from the server's own authenticated session or from a stored owner. A name taken from
 * a request parameter would let one user act as another, and it is the caller's job to refuse that.
 *
 * <h2>Permissions</h2>
 * A connection is shared with roles and users, each share granting {@link VfsAccess#READ}, {@link VfsAccess#WRITE} and
 * {@link VfsAccess#SCHEDULED_OUTPUT} separately. Administrators (the Administrator role) can read every connection and
 * manage them; they write only where they are shared with, like anyone else. A user's permissions are the union of the
 * shares that name the user and the shares that name any of the user's current roles.
 *
 * <h2>Paths</h2>
 * Paths are relative to the connection's root (its bucket or container plus an optional prefix) and confined to it.
 * They follow one set of rules for every provider: no {@code ..}, no leading slash, no backslash, no {@code %}
 * encodings, no control characters, at most 1,024 characters. A path that breaks them fails with
 * {@link VfsConnectionException.Kind#INVALID_PATH} before any storage is reached.
 *
 * <h2>Secrets, errors and audit</h2>
 * No method returns or accepts a secret, and no message or log line holds one. Every call, allowed or refused, writes
 * one line on the logger {@code org.pentaho.platform.vfs.audit} at INFO: the acting user, the connection, the
 * operation, the path and the result, never content. Failures are {@link VfsConnectionException}s whose
 * {@link VfsConnectionException#getKind() kind} says how to answer.
 *
 * <p>The service is thread-safe. Connections are made and shared by administrators in the console (Administration ›
 * VFS connections); that screen is the implementation's own REST API and is not part of this interface.
 */
public interface IVfsConnectionService {

  // ------------------------------------------------------------------------------------------------
  // Finding connections

  /**
   * The connections {@code actingUser} may use for {@code needs}, sorted by name. {@code needs} null means any
   * permission. Administrators see every connection for {@link VfsAccess#READ} only.
   */
  List<VfsConnectionSummary> usable( String actingUser, VfsAccess needs );

  /**
   * The connection with this name (ignoring case), when {@code actingUser} has at least one permission on it. A
   * connection the user has no permission on is reported as absent: this does not tell a user which names exist.
   */
  Optional<VfsConnectionSummary> find( String actingUser, String name );

  /**
   * What {@code actingUser} may do with the connection right now; empty when the connection does not exist or is not
   * shared with the user. Never throws for those two cases.
   */
  Set<VfsAccess> accessOf( String actingUser, String connectionId );

  /** A connection setting: {@code N} keeps the connection on the server, out of worker runs (CWBA-741). */
  String USABLE_BY_WORKERS = "HELIX_USABLE_BY_WORKERS";

  /**
   * Whether a worker run of {@code actingUser}'s may use the connection through its run grant (CWBA-741): on unless the
   * connection's {@link #USABLE_BY_WORKERS} setting is {@code N}, as for connector connections. False when the
   * connection does not exist or is not shared with the user.
   */
  default boolean usableByWorkers( String actingUser, String connectionId ) {
    return !accessOf( actingUser, connectionId ).isEmpty();
  }

  // ------------------------------------------------------------------------------------------------
  // Reading: needs READ

  /**
   * One page of the folder's entries, folders and files, optionally only names matching {@code glob} ({@code *} and
   * {@code ?}; null or blank for all).
   *
   * @param folder    relative to the root; "" for the root
   * @param limit     at most this many entries; 0 or less means the most the provider returns (1,000)
   * @param pageToken null for the first page, else the {@code nextToken} of the page before
   */
  VfsListing list( String actingUser, String connectionId, String folder, String glob, int limit, String pageToken )
    throws VfsConnectionException;

  /** The entry at the path; {@link VfsConnectionException.Kind#NOT_FOUND} when there is none. */
  VfsEntryInfo stat( String actingUser, String connectionId, String path ) throws VfsConnectionException;

  /** Whether a file or folder is at the path. */
  boolean exists( String actingUser, String connectionId, String path ) throws VfsConnectionException;

  /**
   * The content of a file. <b>The caller closes the stream</b>, which also releases the storage client behind it. A
   * permission is checked when this is called, not while the stream is read.
   */
  InputStream read( String actingUser, String connectionId, String file ) throws VfsConnectionException;

  // ------------------------------------------------------------------------------------------------
  // Writing: needs WRITE

  /**
   * Writes a file, replacing one that is there only when {@code overwrite}; otherwise a file already there fails with
   * {@link VfsConnectionException.Kind#ALREADY_EXISTS}, checked by the storage where it can (a conditional create),
   * else best effort. The service reads {@code content} and does not close it.
   *
   * @param length      the number of bytes in {@code content}, or -1 when not known (the provider may then buffer)
   * @param contentType the media type, or null
   */
  VfsEntryInfo write( String actingUser, String connectionId, String file, InputStream content, long length, String contentType,
                      boolean overwrite ) throws VfsConnectionException;

  /** Makes a folder (and, on stores with real folders, its parents); nothing happens when it exists. */
  void mkdir( String actingUser, String connectionId, String folder ) throws VfsConnectionException;

  /** Deletes a file, or an empty folder. */
  void delete( String actingUser, String connectionId, String path ) throws VfsConnectionException;

  // ------------------------------------------------------------------------------------------------
  // Scheduled output: needs SCHEDULED_OUTPUT (and not WRITE)

  /**
   * Whether {@code actingUser} may send scheduled output to {@code folder} of the connection. A schedule calls this
   * when it is made, to warn, and {@link #writeOutput} calls it again when the run happens.
   */
  VfsOutputCheck checkOutput( String actingUser, String connectionId, String folder );

  /** The subfolders (names only) of a folder the user may send output to, for the schedule's folder picker. */
  List<String> outputFolders( String actingUser, String connectionId, String folder ) throws VfsConnectionException;

  /** Whether {@code file} is already there, so a run that must not replace output can stop before it renders. */
  boolean outputExists( String actingUser, String connectionId, String file ) throws VfsConnectionException;

  /**
   * Writes a run's output after checking again, with {@code actingUser} the schedule's owner. The audit line names the
   * schedule. A file already there fails with {@link VfsConnectionException.Kind#ALREADY_EXISTS} unless
   * {@code overwrite}.
   *
   * @param schedule the schedule's name, for the audit line only (may be null)
   */
  VfsEntryInfo writeOutput( String actingUser, String connectionId, String file, InputStream content, long length, String contentType,
                            boolean overwrite, String schedule ) throws VfsConnectionException;
}
