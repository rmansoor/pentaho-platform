/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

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
    try {
      HelixLicense.configure( Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) ) );
      LicenseStatus status = HelixLicense.get().reload();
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
    // nothing held
  }
}
