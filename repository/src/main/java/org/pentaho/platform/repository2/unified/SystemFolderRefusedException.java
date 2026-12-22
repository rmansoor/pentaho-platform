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
package org.pentaho.platform.repository2.unified;

import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

/** A user's call to a folder that only the system and administrators use; its message is for the user. */
public class SystemFolderRefusedException extends UnifiedRepositoryAccessDeniedException {
  private static final long serialVersionUID = 1L;

  public SystemFolderRefusedException( String message ) {
    super( message );
  }
}
