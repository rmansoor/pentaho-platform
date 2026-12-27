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

package com.crosswalkdata.helix.reporting.pending;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importer.IPlatformImporter;
import org.pentaho.platform.plugin.services.importer.LocaleFilesProcessor;
import org.pentaho.platform.security.tokens.SystemRunner;

import java.io.ByteArrayInputStream;

/**
 * At start-up, when the Reporting plugin is there, reads the reports that were imported without it for their title and
 * description (CWBA-877, design rule 8): up to {@link PendingReportInfo#LIMIT} per start, and logs how many were read
 * and how many are still waiting. It is listed after the plugin manager's listener in systemListeners.xml, so the
 * plugins, and with them the Reporting service, are loaded when it runs.
 *
 * <p>It never stops the server from starting. A Reporting plugin that is installed while the server runs is not
 * noticed until the next start.
 */
public class PendingReportInfoSystemListener implements IPentahoSystemListener {

  private static final Log logger = LogFactory.getLog( PendingReportInfoSystemListener.class );

  @Override
  public boolean startup( IPentahoSession session ) {
    try {
      ReportingService service = PentahoSystem.get( ReportingService.class );
      if ( service == null ) {
        return true; // no Reporting plugin: the reports keep waiting
      }
      PendingReportInfo.Result result = pending().process( service, importerWriter(), PendingReportInfo.LIMIT );
      if ( result.read() + result.dropped() + result.pending() > 0 ) {
        logger.info( "Reports imported without the Reporting plugin: " + result );
      }
    } catch ( Exception e ) {
      logger.warn( "Could not read the titles of the reports imported without the Reporting plugin: " + e.getMessage(), e );
    }
    return true;
  }

  @Override
  public void shutdown() {
    // nothing to do
  }

  /** The pending list, in the server's repository, as the system user. */
  public static PendingReportInfo pending() {
    return new PendingReportInfo( () -> PentahoSystem.get( IUnifiedRepository.class ), SystemRunner.platform(),
      () -> PentahoSystem.get( String.class, "singleTenantAdminAuthorityName", null ) );
  }

  /** Writes the title and description the way the importer does: a locale entry next to the report. */
  static PendingReportInfo.Writer importerWriter() {
    return ( report, title, description ) -> {
      String path = report.getPath();
      int slash = path.lastIndexOf( '/' );
      String folder = slash <= 0 ? "" : path.substring( 0, slash );
      LocaleFilesProcessor locales = new LocaleFilesProcessor();
      locales.createLocaleEntry( folder, report.getName(), title, description, report,
        new ByteArrayInputStream( "".getBytes() ) );
      locales.processLocaleFiles( PentahoSystem.get( IPlatformImporter.class ) );
    };
  }
}
