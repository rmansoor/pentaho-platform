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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;

import org.apache.commons.logging.Log;
import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.platform.api.mimetype.IMimeType;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportingException;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.helix.engines.reporting.ReportingUnavailableException;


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

    Log logger = mock( Log.class );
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
  public void testExtractMetaData_withoutTheReportingServiceSaysSo() {
    serviceIs( null );
    PlatformImportException e = assertThrows( PlatformImportException.class,
      () -> new PRPTImportHandler( Collections.emptyList() ).extractMetaData( new byte[] { 1 } ) );
    assertEquals( ReportingUnavailableException.MESSAGE, e.getMessage() );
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
    when( bundle.getPath() ).thenReturn( SAMPLE_USER_PATH );
    handler.importFile( bundle );
  }

}
