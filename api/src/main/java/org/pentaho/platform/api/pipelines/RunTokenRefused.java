/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/**
 * A run's token isn't good for a call. Answer 401 and say no more than this message does: it is the same for a token
 * that is unknown, has ended or lacks the scope.
 */
public class RunTokenRefused extends Exception {
  private static final long serialVersionUID = 1L;

  public RunTokenRefused() {
    super( "This run token isn't valid." );
  }
}
