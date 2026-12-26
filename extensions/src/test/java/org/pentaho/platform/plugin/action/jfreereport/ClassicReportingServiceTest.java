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



package org.pentaho.platform.plugin.action.jfreereport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportSource;
import org.pentaho.helix.engines.reporting.ReportingException;
import org.pentaho.helix.engines.reporting.RenderRequest;
import org.pentaho.helix.engines.reporting.ReportFormat;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The engine's Reporting service while the engine is part of the server (CWBA-876): reading what a report says about
 * itself, with the importer's unpack limits, and the calls that are not available yet.
 */
public class ClassicReportingServiceTest {

  private static final String SAMPLE = "/SchedulerResourceTest/simpleReport.prpt";

  private final ClassicReportingService service = new ClassicReportingService();

  @BeforeClass
  public static void bootTheEngine() {
    ClassicEngineBoot.getInstance().start();
  }

  /** The sample report with its meta.xml replaced. */
  private static byte[] sampleWithMeta( String metaXml ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( InputStream in = ClassicReportingServiceTest.class.getResourceAsStream( SAMPLE );
          ZipInputStream zip = new ZipInputStream( in );
          ZipOutputStream result = new ZipOutputStream( out ) ) {
      for ( ZipEntry e; ( e = zip.getNextEntry() ) != null; ) {
        if ( e.isDirectory() ) {
          continue;
        }
        byte[] bytes = e.getName().equals( "meta.xml" ) ? metaXml.getBytes( StandardCharsets.UTF_8 ) : zip.readAllBytes();
        // the file type marker must be the first entry and stored: the sample keeps its own order, so copy as it comes
        ZipEntry copy = new ZipEntry( e.getName() );
        if ( e.getName().equals( "mimetype" ) ) {
          copy.setMethod( ZipEntry.STORED );
          copy.setSize( bytes.length );
          copy.setCompressedSize( bytes.length );
          java.util.zip.CRC32 crc = new java.util.zip.CRC32();
          crc.update( bytes );
          copy.setCrc( crc.getValue() );
        }
        result.putNextEntry( copy );
        result.write( bytes );
        result.closeEntry();
      }
    }
    return out.toByteArray();
  }

  private static String meta( String title, String description, String creator, String language ) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
      + "<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
      + " xmlns:meta=\"urn:oasis:names:tc:opendocument:xmlns:meta:1.0\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
      + "<office:meta>"
      + ( title == null ? "" : "<dc:title>" + title + "</dc:title>" )
      + ( description == null ? "" : "<dc:description>" + description + "</dc:description>" )
      + ( creator == null ? "" : "<dc:creator>" + creator + "</dc:creator>" )
      + ( language == null ? "" : "<dc:language>" + language + "</dc:language>" )
      + "</office:meta></office:document-meta>";
  }

  @Test
  public void describeReadsTitleDescriptionAuthorAndLanguage() throws Exception {
    byte[] report = sampleWithMeta( meta( "Orders", "All orders by region", "Pat", "en-US" ) );
    ReportInfo info = service.describe( new ByteArrayInputStream( report ) );
    assertEquals( "Orders", info.title() );
    assertEquals( "All orders by region", info.description() );
    assertEquals( "Pat", info.author() );
    assertEquals( "en-US", info.locale() );
    // the sample report declares one parameter
    assertEquals( List.of( "PARAMETER_TITLE" ), info.parameterNames() );
  }

  @Test
  public void describeAnswersNullForWhatTheReportDoesNotSay() throws Exception {
    ReportInfo info = service.describe( new ByteArrayInputStream( sampleWithMeta( meta( "Only a title", null, null, null ) ) ) );
    assertEquals( "Only a title", info.title() );
    assertNull( info.description() );
    assertNull( info.author() );
    assertNull( info.locale() );
  }

  @Test
  public void describeLeavesBlankTextAsItIsForTheCallerToDecide() throws Exception {
    ReportInfo info = service.describe( new ByteArrayInputStream( sampleWithMeta( meta( "  ", "", null, null ) ) ) );
    assertEquals( "  ", info.title() );
    assertEquals( "", info.description() );
  }

  @Test
  public void describeRefusesAFileThatIsNotAReportWithStatus400() throws Exception {
    try {
      service.describe( new ByteArrayInputStream( "this is not a zip file".getBytes( StandardCharsets.UTF_8 ) ) );
      fail( "not a report" );
    } catch ( ReportingException e ) {
      assertEquals( 400, e.status() );
    }
  }

  @Test
  public void describeRefusesAReportOverTheUnpackLimitWithStatus400() throws Exception {
    String key = org.pentaho.platform.plugin.services.importer.PrptUnpackLimit.ENTRIES;
    String before = System.getProperty( key );
    System.setProperty( key, "2" );
    try {
      service.describe( new ByteArrayInputStream( sampleWithMeta( meta( "t", null, null, null ) ) ) );
      fail( "the sample has more than 2 files" );
    } catch ( ReportingException e ) {
      assertEquals( 400, e.status() );
      assertTrue( e.getMessage(), e.getMessage().length() > 0 );
      assertTrue( e.getCause() instanceof org.pentaho.platform.plugin.services.importer.PlatformImportException );
    } finally {
      if ( before == null ) {
        System.clearProperty( key );
      } else {
        System.setProperty( key, before );
      }
    }
  }

  @Test
  public void parameterNamesComeInTheOrderTheReportDeclaresThem() {
    MasterReport report = new MasterReport();
    DefaultParameterDefinition definition = new DefaultParameterDefinition();
    definition.addParameterDefinition( new PlainParameter( "region", String.class ) );
    definition.addParameterDefinition( new PlainParameter( "year", Integer.class ) );
    report.setParameterDefinition( definition );
    assertEquals( List.of( "region", "year" ), ClassicReportingService.parameterNames( report ) );
  }

  @Test
  public void aReportWithoutParametersHasNoParameterNames() {
    assertTrue( ClassicReportingService.parameterNames( new MasterReport() ).isEmpty() );
  }

  @Test
  public void theEngineVersionIsStated() {
    assertTrue( service.engineVersion(), service.engineVersion() != null && !service.engineVersion().isBlank() );
  }

  @Test
  public void runningAReportIsNotAvailableYet() throws Exception {
    assertTrue( service.formats().isEmpty() );
    try {
      service.render( RenderRequest.of( ReportSource.ofPath( "/public/a.prpt" ), ReportFormat.PDF ), new ByteArrayOutputStream() );
      fail( "not yet" );
    } catch ( ReportingException e ) {
      assertEquals( 501, e.status() );
    }
    try {
      service.parameters( ReportSource.ofPath( "/public/a.prpt" ), java.util.Map.of(), null );
      fail( "not yet" );
    } catch ( ReportingException e ) {
      assertEquals( 501, e.status() );
    }
  }
}
