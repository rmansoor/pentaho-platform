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
 * What a user may do with a VFS connection. A connection is shared with roles and users, and each share carries the
 * permissions it grants. The three are separate: holding one never implies another.
 */
public enum VfsAccess {
  /** List, stat, check for and read files. */
  READ,
  /** Create, replace and delete files and folders, when a person or a pipeline acts. */
  WRITE,
  /**
   * Write the output of a scheduled run (reports, exports). Checked for the schedule's owner when the run happens, not
   * when the schedule is made. It allows {@link IVfsConnectionService#writeOutput} and nothing else.
   */
  SCHEDULED_OUTPUT
}
