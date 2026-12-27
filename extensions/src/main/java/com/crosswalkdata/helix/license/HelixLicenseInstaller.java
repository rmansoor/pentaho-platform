/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.Activator;
import com.crosswalkdata.license.LicenseException;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseStatus;
import com.crosswalkdata.license.LicenseValidationResult;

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

  @Override
  public Optional<String> pending() {
    return Activator.pending();
  }

  @Override
  public String request( String licenseKey ) throws LicenseInstallException {
    try {
      return activator().start( licenseKey );
    } catch ( LicenseException e ) {
      throw new LicenseInstallException( e.getMessage(), e );
    }
  }

  @Override
  public Installed activate( String activationCode ) throws LicenseInstallException {
    LicenseValidationResult result;
    try {
      result = activator().complete( activationCode );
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

  /** A new activator each time, so a changed trusted-key file is used at once. Protected for tests. */
  protected Activator activator() throws LicenseException {
    return new Activator();
  }

  /** Protected for tests. */
  protected HelixLicense license() {
    return HelixLicense.get();
  }
}
