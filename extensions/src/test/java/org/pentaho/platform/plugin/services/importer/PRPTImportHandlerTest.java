/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.plugin.services.importer;

import static org.mockito.Mockito.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;

import com.crosswalkdata.helix.reporting.pending.PendingReportInfo;
import org.apache.commons.logging.Log;
import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.platform.api.mimetype.IMimeType;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportingException;
import org.pentaho.helix.engines.reporting.ReportingService;


@RunWith( MockitoJUnitRunner.class )
public class PRPTImportHandlerTest {

  private static final String SAMPLE_USER_PATH = "/home/user/";

  private static final String SAMPLE_SLASH_PATH = "/";

  private static final String SAMPLE_BACKSLASH_PATH = "\\";

  private static final String SAMPLE_STREAM = "stream";

  private static final String SAMPLE_NAME = "name";

  private static MockedStatic<PentahoSystem> pentahoSystemMock;

  private RepositoryFileImportBundle bundle;

  private PRPTImportHandler handler;

  private Log logger;

  @BeforeClass
  public static void beforeAll() {
    pentahoSystemMock = mockStatic( PentahoSystem.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IUnifiedRepository.class ) ).thenReturn( mock( IUnifiedRepository.class ) );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformMimeResolver.class ) ).thenReturn( mock( IPlatformMimeResolver.class ) );
  }

  @AfterClass
  public static void afterAll() {
    pentahoSystemMock.close();
  }

  private static ReportInfo info( String title, String description ) {
    return new ReportInfo( title, description, null, null, null );
  }

  @Before
  public void setUp() throws Exception {
    InputStream stream = new ByteArrayInputStream( SAMPLE_STREAM.getBytes() );
    bundle = mock( RepositoryFileImportBundle.class );
    when( bundle.getName() ).thenReturn( SAMPLE_NAME );
    when( bundle.getInputStream() ).thenReturn( stream );

    logger = mock( Log.class );
    ImportSession session = mock( ImportSession.class );
    doReturn( logger ).when( session ).getLogger();
    IUnifiedRepository repository = mock( IUnifiedRepository.class );

    List<IMimeType> mimeTypes = Collections.singletonList( mock( IMimeType.class ) );
    handler = spy( new PRPTImportHandler( mimeTypes ) );
    doReturn( session ).when( handler ).getImportSession();
    handler.setRepository( repository );
  }

  @Test
  public void testImportFile_validPath() throws Exception {
    when( bundle.getPath() ).thenReturn( SAMPLE_USER_PATH );
    ReportInfo metadata = info( null, null );
    doReturn( metadata ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
  }

  @Test
  public void testImportFile_slashPath() throws Exception {
    when( bundle.getPath() ).thenReturn( SAMPLE_SLASH_PATH );
    ReportInfo metadata = info( null, null );
    doReturn( metadata ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
  }

  @Test
  public void testImportFile_backSlashPath() throws Exception {
    when( bundle.getPath() ).thenReturn( SAMPLE_BACKSLASH_PATH );
    ReportInfo metadata = info( null, null );
    doReturn( metadata ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
  }

  //we should import file if we have description
  @Test
  public void testImportFile_metadataReturnOnlyDescription() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
    when( bundle.getPath() ).thenReturn( SAMPLE_BACKSLASH_PATH );
    ReportInfo metadata = info( null, "description" );
    doReturn( metadata ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
    verify( importer ).importFile( any( IPlatformImportBundle.class ) );
  }

  //we should import file if we have title
  @Test
  public void testImportFile_metadataReturnOnlyTitle() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
    when( bundle.getPath() ).thenReturn( SAMPLE_BACKSLASH_PATH );
    ReportInfo metadata = info( "title", null );
    doReturn( metadata ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
    verify( importer ).importFile( any( IPlatformImportBundle.class ) );
  }

  //we should import file if we have description and title
  @Test
  public void testImportFile_metadataIsCorrect() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
    when( bundle.getPath() ).thenReturn( SAMPLE_BACKSLASH_PATH );
    ReportInfo metadata = info( "title", "description" );
    doReturn( metadata ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
    verify( importer ).importFile( any( IPlatformImportBundle.class ) );
  }

  // ---- the Reporting service (CWBA-876)

  private static void serviceIs( ReportingService service ) {
    pentahoSystemMock.when( () -> PentahoSystem.get( ReportingService.class ) ).thenReturn( service );
  }

  @Test
  public void testExtractMetaData_readsTheReportThroughTheReportingService() throws Exception {
    ReportingService service = mock( ReportingService.class );
    ReportInfo info = info( "Orders", "All orders" );
    byte[][] seen = new byte[1][];
    when( service.describe( any( InputStream.class ) ) ).thenAnswer( call -> {
      seen[0] = ( (InputStream) call.getArgument( 0 ) ).readAllBytes();
      return info;
    } );
    serviceIs( service );
    try {
      assertSame( info, new PRPTImportHandler( Collections.emptyList() ).extractMetaData( new byte[] { 1, 2, 3 } ) );
      assertEquals( 3, seen[0].length );
    } finally {
      serviceIs( null );
    }
  }

  @Test
  public void testExtractMetaData_withoutTheReportingServiceAnswersNullAndSaysSo() throws Exception {
    serviceIs( null );
    assertNull( handler.extractMetaData( new byte[] { 1 } ) );
    verify( logger ).warn( PRPTImportHandler.NEEDS_REPORTING_PLUGIN );
    assertTrue( PRPTImportHandler.NEEDS_REPORTING_PLUGIN, PRPTImportHandler.NEEDS_REPORTING_PLUGIN.contains( "Plugin Manager" ) );
    assertTrue( PRPTImportHandler.NEEDS_REPORTING_PLUGIN.startsWith( "Imported." ) );
  }

  @Test
  public void testImportFile_withoutTheReportingServiceStoresTheFileAndDoesNotFail() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
    serviceIs( null );
    when( bundle.getPath() ).thenReturn( SAMPLE_USER_PATH );
    handler.importFile( bundle );
    // the report is stored under its own name (the file name stays its title), with no locale file next to it
    verify( handler ).copyFileToRepository( any( RepositoryFileImportBundle.class ), eq( "/home/user/name" ), isNull() );
    verify( importer, never() ).importFile( any( IPlatformImportBundle.class ) );
    verify( logger ).warn( PRPTImportHandler.NEEDS_REPORTING_PLUGIN );
  }

  @Test
  public void testExtractMetaData_aRefusedReportKeepsTheServicesMessage() throws Exception {
    ReportingService service = mock( ReportingService.class );
    when( service.describe( any( InputStream.class ) ) ).thenThrow( new ReportingException( 400, "Not a report" ) );
    serviceIs( service );
    try {
      PlatformImportException e = assertThrows( PlatformImportException.class,
        () -> new PRPTImportHandler( Collections.emptyList() ).extractMetaData( new byte[] { 1 } ) );
      assertEquals( "Not a report", e.getMessage() );
    } finally {
      serviceIs( null );
    }
  }

  @Test
  public void testExtractMetaData_theUnpackLimitsOwnErrorIsPassedOn() throws Exception {
    ReportingService service = mock( ReportingService.class );
    PlatformImportException limit = new PlatformImportException( "over the limit", PlatformImportException.PUBLISH_GENERAL_ERROR );
    when( service.describe( any( InputStream.class ) ) ).thenThrow( new ReportingException( 400, "over the limit", limit ) );
    serviceIs( service );
    try {
      assertSame( limit, assertThrows( PlatformImportException.class,
        () -> new PRPTImportHandler( Collections.emptyList() ).extractMetaData( new byte[] { 1 } ) ) );
    } finally {
      serviceIs( null );
    }
  }

  @Test
  public void testImportFile_blankTitleAndDescriptionMakeNoLocaleEntry() throws Exception {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
    when( bundle.getPath() ).thenReturn( SAMPLE_USER_PATH );
    doReturn( info( "   ", "" ) ).when( handler ).extractMetaData( any( byte[].class ) );
    handler.importFile( bundle );
    // the report itself is imported; with nothing to say there is no locale file next to it
    verify( importer, org.mockito.Mockito.never() ).importFile( any( IPlatformImportBundle.class ) );
  }

  @Test( expected = PlatformImportException.class )
  public void testImportFile_ErrorReceivingMetadata() throws Exception {
    // with the Reporting service present, a report it cannot read still fails the import
    ReportingService service = mock( ReportingService.class );
    when( service.describe( any( InputStream.class ) ) ).thenThrow( new ReportingException( 400, "Not a report" ) );
    serviceIs( service );
    try {
      when( bundle.getPath() ).thenReturn( SAMPLE_USER_PATH );
      handler.importFile( bundle );
    } finally {
      serviceIs( null );
    }
  }

  private static final String STORED_ID = "0f8fad5b-d9cb-469f-a165-70867728950e";

  /** CWBA-877: a report stored without the Reporting service is noted, so its title is read when the plugin is there. */
  private PendingReportInfo storedReportIsKnown() {
    IPlatformImporter importer = mock( IPlatformImporter.class );
    pentahoSystemMock.when( () -> PentahoSystem.get( IPlatformImporter.class ) ).thenReturn( importer );
    PendingReportInfo pending = mock( PendingReportInfo.class );
    doReturn( pending ).when( handler ).pendingReportInfo();
    // the import path ends with a separator ("/home/user/"): the stored file is "/home/user/name", not ".../user//name"
    when( bundle.getPath() ).thenReturn( SAMPLE_USER_PATH );
    when( handler.getRepository().getFile( any() ) ).thenAnswer( i ->
      "/home/user/name".equals( i.getArgument( 0 ) ) ? new RepositoryFile.Builder( STORED_ID, "name" ).build() : null );
    return pending;
  }

  @Test
  public void testImportFile_withoutTheReportingServiceNotesTheReportForLater() throws Exception {
    PendingReportInfo pending = storedReportIsKnown();
    serviceIs( null );

    handler.importFile( bundle );

    verify( pending ).record( STORED_ID );
  }

  @Test
  public void testImportFile_withTheReportingServiceNotesNothing() throws Exception {
    PendingReportInfo pending = storedReportIsKnown();
    doReturn( info( "Title", "Description" ) ).when( handler ).extractMetaData( any( byte[].class ) );

    handler.importFile( bundle );

    verify( pending, never() ).record( any() );
  }

  @Test
  public void testImportFile_aFailureNotingTheReportNeverFailsTheImport() throws Exception {
    PendingReportInfo pending = storedReportIsKnown();
    serviceIs( null );
    doThrow( new IllegalStateException( "The repository is not available yet" ) ).when( pending ).record( any() );

    handler.importFile( bundle );

    verify( logger ).warn( startsWith( "The title of name will not be read when the Reporting plugin is installed" ) );
  }

}
