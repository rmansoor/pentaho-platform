/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
