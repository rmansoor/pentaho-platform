/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

/** A license key or activation code that wasn't accepted. The message can be shown; it never holds the code. */
public class LicenseInstallException extends Exception {

  private static final long serialVersionUID = 1L;

  public LicenseInstallException( String message ) {
    super( message );
  }

  public LicenseInstallException( String message, Throwable cause ) {
    super( message, cause );
  }
}
