/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import java.util.Map;
import java.util.Optional;

/**
 * Installing and renewing Helix's license (CWBA-575): the two activation steps of the crosswalk-license library, for
 * {@code /api/license/pending}, {@code /request} and {@code /activation}.
 *
 * <p>Step 1 takes the license key and keeps this machine's request code, which the person sends to CrossWalk Data.
 * Step 2 takes the activation code that comes back, verifies it for this machine, writes it to the license file and
 * reads the license again (no restart). A renewal is an activation code alone: step 2 without step 1.
 *
 * <p>No key or code is ever logged or kept anywhere but the license folder.
 */
public interface LicenseInstaller {

  /** The request code waiting for its activation code, if step 1 was done and step 2 not yet. */
  Optional<String> pending();

  /**
   * Step 1: checks the license key and returns this machine's request code, kept as pending.
   *
   * @throws LicenseInstallException when the key can't be used here; its message can be shown
   */
  String request( String licenseKey ) throws LicenseInstallException;

  /**
   * Step 2: verifies the activation code for this machine, installs it and reads the license again.
   *
   * @throws LicenseInstallException when it isn't installed; its message can be shown
   */
  Installed activate( String activationCode ) throws LicenseInstallException;

  /** Forgets the waiting request (to start over with another key). */
  void cancel();

  /**
   * What an activation installed.
   *
   * @param status the body of {@code GET /api/license} after the install
   * @param licenseId the installed license's id, for the audit trail
   */
  record Installed( Map<String, Object> status, String licenseId ) {
  }
}
