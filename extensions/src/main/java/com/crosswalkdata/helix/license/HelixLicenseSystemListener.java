/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicenseStatus;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Paths;
import java.util.Map;

/**
 * Reads Helix's license at start-up and logs it (CWBA-574). Never stops the start: no license, an unreadable one or a
 * clock set back is logged, and nothing is blocked.
 */
public class HelixLicenseSystemListener implements IPentahoSystemListener {

  private static final Logger log = LoggerFactory.getLogger( HelixLicenseSystemListener.class );

  @Override
  public boolean startup( IPentahoSession session ) {
    // server-safe mode first, before anything can check the license; HelixLicense.configure sets it as well
    LicenseEnforcement.setServerSafe( true );
    try {
      java.nio.file.Path system = Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
      HelixLicense.configure( system );
      LicenseStatus status = HelixLicense.get().reload();
      // CWDI-536: a server linked to the portal fetches newer revisions of its activation
      HelixLicenseUpdates.configure( system );
      HelixLicenseUpdates.startSchedule( system );
      log.info( HelixLicense.logLine( status ) );
      for ( Map<String, String> w : HelixLicense.warnings( status ) ) {
        log.warn( "Helix license: {}", w.get( "text" ) );
      }
    } catch ( RuntimeException | LinkageError e ) {
      log.error( "Helix license: could not be read; nothing is blocked", e );
    }
    return true;
  }

  @Override
  public void shutdown() {
    HelixLicenseUpdates.stopSchedule();
  }
}
