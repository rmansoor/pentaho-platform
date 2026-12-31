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

import org.apache.logging.log4j.Level;
import org.junit.Test;
import org.pentaho.di.core.exception.KettleMissingPluginsException;
import org.pentaho.di.core.plugins.StepPluginType;
import org.pentaho.platform.api.repository2.unified.ConverterException;
import org.pentaho.platform.api.mimetype.IMimeType;
import org.pentaho.platform.api.repository2.unified.Converter;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.core.mimetype.MimeType;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importexport.IRepositoryImportLogger;
import org.pentaho.platform.plugin.services.importexport.Log4JRepositoryImportLogger;
import org.pentaho.test.platform.utils.TestResourceLocation;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.*;

/**
 * User: nbaker Date: 6/13/12
 */
public class PlatformImporterTest {

  @Test
  public void testNoMatchingMime() throws Exception {

    IPlatformImportHandler mockImportHandler = mock( IPlatformImportHandler.class );
    when( mockImportHandler.getMimeTypes() ).thenReturn( Collections.<IMimeType>emptyList() );
    List<IPlatformImportHandler> handlers = new ArrayList<IPlatformImportHandler>();
    handlers.add( mockImportHandler );

    NameBaseMimeResolver nameResolver = new NameBaseMimeResolver();
    PentahoSystem.registerObject( nameResolver );

    PentahoPlatformImporter importer =
        new PentahoPlatformImporter( handlers, new DefaultRepositoryContentConverterHandler(
            new HashMap<String, Converter>() ) );
    importer.setDefaultHandler( mockImportHandler );

    FileInputStream in = new FileInputStream( new File( TestResourceLocation.TEST_RESOURCES + "/ImportTest/steel-wheels.xmi" ) );

    Log4JRepositoryImportLogger importLogger = new Log4JRepositoryImportLogger();
    ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
    importLogger.startJob( outputStream, "", Level.DEBUG );


    // With custom domain id
    final IPlatformImportBundle bundle1 =
        ( new RepositoryFileImportBundle.Builder().input( in ).charSet( "UTF-8" ).hidden( false ).overwriteFile( true )
            .name( "steel-wheels.xmi" ).comment( "Test Metadata Import" ).withParam( "domain-id",
                "parameterized-domain-id" ) ).build();

    try {
      importer.setRepositoryImportLogger( importLogger );
      importer.getRepositoryImportLogger().setPerformingRestore( false );
      importer.importFile( bundle1 );
      String result = new String( outputStream.toByteArray() );
      assertTrue( result.contains( "Start Import Job" ) ); // Logged at INFO level
      assertTrue( result.contains( "Error computing or retrieving mime-type" ) ); // Logged at ERROR level
    } catch ( PlatformImportException e ) {
      e.printStackTrace();
      return;
    }
    importLogger.endJob();
  }

  @Test
  public void testMatchingMimeAndHandler() throws Exception {

    List<IMimeType> mimeList = Collections.singletonList( (IMimeType) new MimeType( "text/xmi+xml", "xmi" ) );
    IPlatformImportHandler mockImportHandler = mock( IPlatformImportHandler.class );
    when( mockImportHandler.getMimeTypes() ).thenReturn( mimeList );
    List<IPlatformImportHandler> handlers = Collections.singletonList( mockImportHandler );

    NameBaseMimeResolver nameResolver = new NameBaseMimeResolver();
    PentahoSystem.registerObject( nameResolver );

    // mock logger to prevent npe
    IRepositoryImportLogger importLogger = new Log4JRepositoryImportLogger();

    PentahoPlatformImporter importer =
        new PentahoPlatformImporter( handlers, new DefaultRepositoryContentConverterHandler(
            new HashMap<String, Converter>() ) );

    importer.setRepositoryImportLogger( importLogger );

    FileInputStream in = new FileInputStream( new File( TestResourceLocation.TEST_RESOURCES + "/ImportTest/steel-wheels.xmi" ) );

    // With custom domain id
    final IPlatformImportBundle bundle1 =
        ( new RepositoryFileImportBundle.Builder().input( in ).charSet( "UTF-8" ).hidden( false ).mime( "text/xmi+xml" )
            .name( "steel-wheels.xmi" ).comment( "Test Metadata Import" ).withParam( "domain-id",
                "parameterized-domain-id" ) ).build();

    importer.importFile( bundle1 );

    verify( mockImportHandler, times( 1 ) ).importFile( bundle1 );
  }

  @Test
  public void testUseDefaultHandler() throws Exception {

    List<IMimeType> mimeList = Collections.singletonList( (IMimeType) new MimeType( "text/html", "html" ) );
    IPlatformImportHandler mockImportHandler = mock( IPlatformImportHandler.class );
    when( mockImportHandler.getMimeTypes() ).thenReturn( mimeList );
    List<IPlatformImportHandler> handlers = Collections.singletonList( mockImportHandler );

    NameBaseMimeResolver nameResolver = new NameBaseMimeResolver();
    PentahoSystem.registerObject( nameResolver );

    // mock logger to prevent npe
    IRepositoryImportLogger importLogger = new Log4JRepositoryImportLogger();

    PentahoPlatformImporter importer =
        new PentahoPlatformImporter( handlers, new DefaultRepositoryContentConverterHandler(
            new HashMap<String, Converter>() ) );


    IPlatformImportHandler mockDefaultImportHandler = mock( IPlatformImportHandler.class );
    importer.setDefaultHandler( mockDefaultImportHandler );
    importer.setRepositoryImportLogger( importLogger );

    FileInputStream in = new FileInputStream( new File( TestResourceLocation.TEST_RESOURCES + "/ImportTest/steel-wheels.xmi" ) );

    // With custom domain id
    final IPlatformImportBundle bundle1 =
        ( new RepositoryFileImportBundle.Builder().input( in ).charSet( "UTF-8" ).hidden( false ).mime( "text/xmi+xml" )
            .name( "steel-wheels.xmi" ).comment( "Test Metadata Import" ).withParam( "domain-id",
                "parameterized-domain-id" ) ).build();

    importer.importFile( bundle1 );

    verify( mockDefaultImportHandler, times( 1 ) ).importFile( bundle1 );
  }

  /** CWBA-991: a transformation using the removed MongoDB steps is refused with words that name them. */
  @Test
  public void aFileWithTheRemovedMongoDbStepsIsRefusedWithAClearMessage() throws Exception {
    IPlatformImportHandler handler = mock( IPlatformImportHandler.class );
    when( handler.getMimeTypes() ).thenReturn(
      Collections.singletonList( (IMimeType) new MimeType( "application/vnd.pentaho.transformation", "ktr" ) ) );
    KettleMissingPluginsException missing = new KettleMissingPluginsException( "missing" );
    missing.addMissingPluginDetails( StepPluginType.class, "MongoDbInput" );
    doThrow( new ConverterException( "convert", missing ) ).when( handler ).importFile( any() );

    PentahoPlatformImporter importer = new PentahoPlatformImporter( Collections.singletonList( handler ),
      new DefaultRepositoryContentConverterHandler( new HashMap<String, Converter>() ) );
    importer.setRepositoryImportLogger( new Log4JRepositoryImportLogger() );
    IPlatformImportBundle bundle = new RepositoryFileImportBundle.Builder()
      .input( new java.io.ByteArrayInputStream( "<transformation/>".getBytes() ) ).charSet( "UTF-8" ).hidden( false )
      .mime( "application/vnd.pentaho.transformation" ).name( "orders.ktr" ).path( "/public" ).build();
    try {
      importer.importFile( bundle );
      fail( "a file using the removed steps is not imported" );
    } catch ( PlatformImportException e ) {
      assertEquals( PlatformImportException.PUBLISH_JOB_OR_TRANS_WITH_MISSING_PLUGINS, e.getErrorStatus() );
      assertTrue( e.getMessage(), e.getMessage().contains( "MongoDbInput" ) );
      assertTrue( e.getMessage(), e.getMessage().contains( "MongoDB connector" ) );
      assertTrue( "CWBA-1416: the refusal is meant for the person importing", e.isForUser() );
    }
  }

  private static PentahoPlatformImporter importerFailingWith( Exception failure ) throws Exception {
    PentahoSystem.registerObject( new NameBaseMimeResolver() ); // whatever order the tests run in
    IPlatformImportHandler handler = mock( IPlatformImportHandler.class );
    when( handler.getMimeTypes() ).thenReturn(
      Collections.singletonList( (IMimeType) new MimeType( "application/vnd.pentaho.transformation", "ktr" ) ) );
    doThrow( failure ).when( handler ).importFile( any() );
    PentahoPlatformImporter importer = new PentahoPlatformImporter( Collections.singletonList( handler ),
      new DefaultRepositoryContentConverterHandler( new HashMap<String, Converter>() ) );
    importer.setRepositoryImportLogger( new Log4JRepositoryImportLogger() );
    return importer;
  }

  private static IPlatformImportBundle ktr( String name ) {
    return new RepositoryFileImportBundle.Builder()
      .input( new java.io.ByteArrayInputStream( "<transformation/>".getBytes() ) ).charSet( "UTF-8" ).hidden( false )
      .mime( "application/vnd.pentaho.transformation" ).name( name ).path( "/public" ).build();
  }

  /**
   * CWBA-1416: in an upload the refusal goes to the import log, not to the caller. The log marks its sentence as one
   * for the user, so the console can show it in place of "the file may be damaged".
   */
  @Test
  public void theImportLogMarksTheRemovedStepsRefusalForTheConsole() throws Exception {
    KettleMissingPluginsException missing = new KettleMissingPluginsException( "missing" );
    missing.addMissingPluginDetails( StepPluginType.class, "MongoDbInput" );
    PentahoPlatformImporter importer = importerFailingWith( new ConverterException( "convert", missing ) );
    java.io.ByteArrayOutputStream log = new java.io.ByteArrayOutputStream();
    importer.getRepositoryImportLogger().startJob( log, "/public", org.apache.logging.log4j.Level.ERROR );
    try {
      importer.importFile( ktr( "orders.ktr" ) );
    } finally {
      importer.getRepositoryImportLogger().endJob();
    }
    String html = log.toString( "UTF-8" );
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "<td title=\"Message\" class=\"import-refusal\">([^<]*)</td>" ).matcher( html );
    assertTrue( html, m.find() );
    assertTrue( m.group( 1 ), m.group( 1 ).contains( "MongoDB steps MongoDbInput" ) );
    assertTrue( m.group( 1 ), m.group( 1 ).contains( "MongoDB connector" ) );
  }

  /** CWBA-1416: an internal error is logged as before, without the mark: the console keeps its own message. */
  @Test
  public void anInternalErrorIsNotMarked() throws Exception {
    PentahoPlatformImporter importer = importerFailingWith( new IllegalStateException( "boom" ) );
    java.io.ByteArrayOutputStream log = new java.io.ByteArrayOutputStream();
    importer.getRepositoryImportLogger().startJob( log, "/public", org.apache.logging.log4j.Level.ERROR );
    try {
      importer.importFile( ktr( "broken.ktr" ) );
    } finally {
      importer.getRepositoryImportLogger().endJob();
    }
    String html = log.toString( "UTF-8" );
    assertTrue( html, html.contains( "boom" ) );
    assertFalse( html, html.contains( "import-refusal" ) );
  }

  /** CWBA-1416: other missing plugins: the usual words, also meant for the user. */
  @Test
  public void otherMissingPluginsAreMeantForTheUserToo() throws Exception {
    KettleMissingPluginsException missing = new KettleMissingPluginsException( "missing" );
    missing.addMissingPluginDetails( StepPluginType.class, "SomeVendorStep" );
    try {
      importerFailingWith( new ConverterException( "convert", missing ) ).importFile( ktr( "vendor.ktr" ) );
      fail( "a file with missing plugins is not imported" );
    } catch ( PlatformImportException e ) {
      assertEquals( PlatformImportException.PUBLISH_JOB_OR_TRANS_WITH_MISSING_PLUGINS, e.getErrorStatus() );
      assertTrue( e.isForUser() );
    }
  }
}
