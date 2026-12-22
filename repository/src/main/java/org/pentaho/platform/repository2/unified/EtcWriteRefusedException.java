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

/** A change under /etc that only administrators and the system may make; its message is for the user. */
public class EtcWriteRefusedException extends UnifiedRepositoryAccessDeniedException {
  private static final long serialVersionUID = 1L;

  public EtcWriteRefusedException( String message ) {
    super( message );
  }
}
