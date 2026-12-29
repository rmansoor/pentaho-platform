/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.reporting.pending;

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importer.IPlatformImporter;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-877: the start-up listener that reads the pending reports' titles when the Reporting plugin is there.
 */
public class PendingReportInfoSystemListenerTest {

  @Test
  public void withoutTheReportingServiceTheReportsKeepWaitingAndNothingIsTouched() {
    try ( MockedStatic<PentahoSystem> system = mockStatic( PentahoSystem.class ) ) {
      system.when( () -> PentahoSystem.get( ReportingService.class ) ).thenReturn( null );

      assertTrue( "the server starts", new PendingReportInfoSystemListener().startup( null ) );

      system.verify( () -> PentahoSystem.get( IUnifiedRepository.class ), never() );
    }
  }

  @Test
  public void aFailureNeverStopsTheServerFromStarting() {
    try ( MockedStatic<PentahoSystem> system = mockStatic( PentahoSystem.class ) ) {
      system.when( () -> PentahoSystem.get( ReportingService.class ) ).thenThrow( new IllegalStateException( "boom" ) );

      assertTrue( new PendingReportInfoSystemListener().startup( null ) );
    }
  }

  @Test
  public void theWriterGivesTheReportItsTitleAndDescriptionThroughTheImportersLocaleEntry() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    IPlatformMimeResolver mimes = mock( IPlatformMimeResolver.class );
    when( mimes.resolveMimeForFileName( any() ) ).thenReturn( "text/locale" );
    RepositoryFile report = new RepositoryFile.Builder( "id-1", "sales.prpt" ).path( "/public/finance/sales.prpt" ).build();
    try ( MockedStatic<PentahoSystem> system = mockStatic( PentahoSystem.class ) ) {
      system.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
      system.when( () -> PentahoSystem.get( IPlatformMimeResolver.class ) ).thenReturn( mimes );

      PendingReportInfoSystemListener.importerWriter().write( report, "Sales", "By region" );
    }

    ArgumentCaptor<IPlatformImportBundle> bundle = ArgumentCaptor.forClass( IPlatformImportBundle.class );
    verify( importer ).importFile( bundle.capture() );
    assertEquals( "the locale entry is named by the title, as at import", "Sales", bundle.getValue().getName() );
    assertEquals( "/public/finance", bundle.getValue().getPath() );
  }

  @Test
  public void aReportAtTheRootGetsItsEntryAtTheRoot() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    IPlatformMimeResolver mimes = mock( IPlatformMimeResolver.class );
    when( mimes.resolveMimeForFileName( any() ) ).thenReturn( "text/locale" );
    RepositoryFile report = new RepositoryFile.Builder( "id-2", "top.prpt" ).path( "/top.prpt" ).build();
    try ( MockedStatic<PentahoSystem> system = mockStatic( PentahoSystem.class ) ) {
      system.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
      system.when( () -> PentahoSystem.get( IPlatformMimeResolver.class ) ).thenReturn( mimes );

      PendingReportInfoSystemListener.importerWriter().write( report, "Top", null );
    }

    ArgumentCaptor<IPlatformImportBundle> bundle = ArgumentCaptor.forClass( IPlatformImportBundle.class );
    verify( importer ).importFile( bundle.capture() );
    assertEquals( "", bundle.getValue().getPath() );
  }
}
