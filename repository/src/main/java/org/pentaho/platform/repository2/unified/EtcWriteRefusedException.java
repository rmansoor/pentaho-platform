/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified;

import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

/** A change under /etc that only administrators and the system may make; its message is for the user. */
public class EtcWriteRefusedException extends UnifiedRepositoryAccessDeniedException {
  private static final long serialVersionUID = 1L;

  public EtcWriteRefusedException( String message ) {
    super( message );
  }
}
