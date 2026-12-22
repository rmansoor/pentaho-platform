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

package org.pentaho.platform.api.engine.security;

import java.io.IOException;
import java.util.Optional;

/**
 * One plugin's encrypted settings file, kept in the server's repository in a folder only administrators can read
 * (CWBA-573). Get a handle with {@link ISecureSettingsProvider#forPlugin}: the server decides which plugins get one and
 * which file each handle reaches; a plugin can't choose its file, and gets no handle when it isn't granted one.
 *
 * <p>The file's content is the plugin's own (for example a JSON list of connections). Secret values inside it are sealed
 * with the server's key, bound to the entry and field they belong to, through {@link #seal}. {@link #open} decrypts a
 * value <b>stored in this handle's own file</b> under that entry and field; it takes no ciphertext from the caller, so a
 * handle can't decrypt values kept anywhere else. The key never leaves the implementation.
 *
 * <p>Server plugins are signed and run in the server's JVM. A handle narrows what each plugin is given and guards
 * against mistakes; it does not stop hostile code running in the same process.
 */
public interface ISecureSettings {

  /** The plugin this handle was granted to. */
  String pluginId();

  /** The file's content; empty when there is no file yet. */
  Optional<byte[]> read() throws IOException;

  /** Replaces the file's content (made with the administrators-only permissions when new). */
  void write( byte[] content ) throws IOException;

  /** Deletes the file; false when there was none. The server's key is never deleted. */
  boolean delete() throws IOException;

  /**
   * {@code plain} encrypted with the server's key, bound to {@code entryId} and {@code field}: store it under that
   * entry and field in this handle's file. Null and empty stay as they are.
   */
  String seal( String entryId, String field, String plain );

  /**
   * The value stored under {@code entryId} and {@code field} in this handle's file, decrypted; empty when there is no
   * such value.
   *
   * @throws IOException           when the file can't be read
   * @throws IllegalStateException when the stored value can't be decrypted (no key, another server's key, or a value
   *                               that was changed); the message holds no secret
   */
  Optional<String> open( String entryId, String field ) throws IOException;
}
