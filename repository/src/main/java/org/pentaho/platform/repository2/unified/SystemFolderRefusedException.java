/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified;

import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

/** A user's call to a folder that only the system and administrators use; its message is for the user. */
public class SystemFolderRefusedException extends UnifiedRepositoryAccessDeniedException {
  private static final long serialVersionUID = 1L;

  public SystemFolderRefusedException( String message ) {
    super( message );
  }
}
