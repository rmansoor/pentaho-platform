/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.Activator;
import com.crosswalkdata.license.LicenseException;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseStatus;
import com.crosswalkdata.license.LicenseValidationResult;
import com.crosswalkdata.license.LicenseVerifier;

import java.util.Optional;

/**
 * The server's {@link LicenseInstaller} (CWBA-575): the license library's two activation steps ({@link Activator}),
 * against the license file {@link HelixLicense#configure} set, and the keys configuration trusts. After an install
 * the license is read again at once ({@link HelixLicense#reload()}), so the page, the log and the API show it without
 * a restart.
 *
 * <p>The callers ({@code LicenseInstallResource}) pass only codes, never a file name: the library would read a name
 * as the file holding the code.
 */
public class HelixLicenseInstaller implements LicenseInstaller {

  /** Said when no key is trusted, instead of the library's "signed with a key this version does not know". */
  static final String NO_TRUSTED_KEY = "No license signing key is configured on this server, so no license can be"
    + " installed. Put CrossWalk Data's public key in pentaho-solutions/system/helix-license/license-public-key.der (or"
    + " set -Dcrosswalk.license.publicKeyFile), then restart the server.";

  @Override
  public Optional<String> pending() {
    return Activator.pending();
  }

  @Override
  public String request( String licenseKey ) throws LicenseInstallException {
    Activator activator = activator();
    try {
      return activator.start( licenseKey );
    } catch ( LicenseException e ) {
      throw new LicenseInstallException( e.getMessage(), e );
    }
  }

  @Override
  public Installed activate( String activationCode ) throws LicenseInstallException {
    Activator activator = activator();
    LicenseValidationResult result;
    try {
      result = activator.complete( activationCode );
    } catch ( LicenseException e ) {
      throw new LicenseInstallException( e.getMessage(), e );
    }
    if ( !result.isValid() ) {
      // not written: the license in use stays as it was
      throw new LicenseInstallException( result.getMessage() );
    }
    HelixLicense license = license();
    LicenseStatus status = license.reload();
    LicensePayload payload = result.getPayload();
    String id = payload == null || payload.getLicenseId() == null ? null : payload.getLicenseId().toString();
    return new Installed( HelixLicense.toJson( status, license.readAt() ), id );
  }

  @Override
  public void cancel() {
    Activator.cancel();
  }

  /**
   * A new activator each time, so a changed trusted-key file is used at once. Refuses plainly when no key is trusted,
   * and with the library's reason when the configured key file can't be read.
   */
  private Activator activator() throws LicenseInstallException {
    LicenseVerifier verifier;
    try {
      verifier = verifier();
    } catch ( LicenseException e ) {
      throw new LicenseInstallException( e.getMessage(), e );
    }
    if ( verifier.getTrustedKeys().ids().isEmpty() ) {
      throw new LicenseInstallException( NO_TRUSTED_KEY );
    }
    return new Activator( verifier );
  }

  /** The verifier with the keys configuration trusts. Protected for tests. */
  protected LicenseVerifier verifier() throws LicenseException {
    return new LicenseVerifier();
  }

  /** Protected for tests. */
  protected HelixLicense license() {
    return HelixLicense.get();
  }
}
