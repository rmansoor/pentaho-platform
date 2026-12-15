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

/** The answer of {@link IVfsConnectionService#checkOutput}: whether a user may send scheduled output to a folder. */
public enum VfsOutputCheck {
  OK,
  /** No connection has this id (it may have been deleted). */
  NO_CONNECTION,
  /** The connection is not shared with the user at all. */
  NOT_SHARED,
  /** The connection is shared with the user, without {@link VfsAccess#SCHEDULED_OUTPUT}. */
  OUTPUT_NOT_ALLOWED,
  /** The folder is not a valid relative path under the connection's root. */
  BAD_PATH
}
