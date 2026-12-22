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
package org.pentaho.platform.tray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Test;
import org.pentaho.platform.tray.PipelineReaders.State;
import org.pentaho.platform.tray.PipelineReaders.Use;

public class PipelineReadersTest {

  static byte[] sample( String name ) throws Exception {
    try ( InputStream in = PipelineReadersTest.class.getResourceAsStream( "/pipeline-readers/" + name ) ) {
      return in.readAllBytes();
    }
  }

  static byte[] report( Map<String, String> parts ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out ) ) {
      z.putNextEntry( new ZipEntry( "content.xml" ) );
      z.write( "<report/>".getBytes() );
      for ( var e : parts.entrySet() ) {
        z.putNextEntry( new ZipEntry( e.getKey() ) );
        z.write( e.getValue().getBytes( StandardCharsets.UTF_8 ) );
      }
    }
    return out.toByteArray();
  }

  static final String KETTLE = "xmlns:data=\"http://jfreereport.sourceforge.net/namespaces/datasources/kettle\"";

  @Test
  public void aReportsKettleDataSourcesInEveryForm() throws Exception {
    byte[] prpt = report( Map.of( "datasources/kettle-ds.xml", "<data:kettle-datasource " + KETTLE + ">"
        + "<data:query-file name=\"Q1\" filename=\"../etl/orders.ktr\" step=\"Out\"/>"
        + "<data:query-repository name=\"Q2\" directory=\"/public/etl/\" transformation=\"customers\" step=\"Out\"/>"
        + "<data:query-embedded name=\"Q3\" plugin-id=\"x\"><data:resource>…</data:resource></data:query-embedded>"
        + "<data:query-file name=\"Q4\" filename=\"file:///tmp/x.ktr\" step=\"Out\"/>"
        + "<data:query-file name=\"Q5\" filename=\"${dir}/x.ktr\" step=\"Out\"/></data:kettle-datasource>",
      "subreport0/datasources/kettle-ds1.xml", "<data:kettle-datasource " + KETTLE + "><data:query-file name=\"S\" filename=\"sub.ktr\" step=\"Out\"/>"
        + "</data:kettle-datasource>",
      "datasources/cda-ds.xml", "<data:cda-datasource xmlns:data=\"http://reporting.pentaho.org/namespaces/engine/classic/extensions/cda/1.0\">"
        + "<data:config path=\"/public/cda/sales.cda\" use-local-call=\"true\"/></data:cda-datasource>" ) );
    List<Use> uses = PipelineReaders.uses( "/public/reports/r.prpt", prpt );
    assertTrue( uses.toString(), uses.contains( new Use( "/public/etl/orders.ktr", State.PATH, true, false, null ) ) );
    assertTrue( uses.toString(), uses.contains( new Use( "/public/etl/customers", State.PATH, true, false, null ) ) );
    assertTrue( uses.toString(), uses.contains( new Use( "Q3", State.INSIDE, true, false, null ) ) );
    assertTrue( uses.toString(), uses.contains( new Use( "file:///tmp/x.ktr", State.OUTSIDE, true, false, null ) ) );
    assertTrue( uses.toString(), uses.contains( new Use( "${dir}/x.ktr", State.COMPUTED, true, false, null ) ) );
    assertTrue( uses.toString(), uses.contains( new Use( "/public/reports/sub.ktr", State.PATH, true, false, null ) ) );
    assertTrue( uses.toString(), uses.contains( new Use( "/public/cda/sales.cda", State.PATH, true, false, "cda" ) ) );
    assertEquals( 7, uses.size() );
  }

  @Test
  public void aReportWithoutKettleReadsNothing() throws Exception {
    assertEquals( List.of(), PipelineReaders.uses( "/r.prpt", report( Map.of( "datasources/sql-ds.xml", "<x/>" ) ) ) );
  }

  @Test
  public void cdaSample() throws Exception {
    assertEquals( List.of( new Use( "/public/plugin-samples/cda/cdafiles/sample-trans.ktr", State.PATH, true, false, null ) ),
      PipelineReaders.uses( "/public/plugin-samples/cda/cdafiles/kettle.cda", sample( "kettle.cda" ) ) );
  }

  @Test
  public void actionSequenceSamples() throws Exception {
    assertEquals( List.of( new Use( "/public/Steel Wheels/Data Integration/sample.ktr", State.PATH, true, false, null ) ),
      PipelineReaders.uses( "/public/Steel Wheels/Data Integration/SampleTransformation.xaction", sample( "SampleTransformation.xaction" ) ) );
    // The transformation and its folder come from the request.
    List<Use> computed = PipelineReaders.uses( "/public/plugin-samples/pentaho-cdf/legacy/actions/kettletransformation.xaction",
      sample( "kettletransformation.xaction" ) );
    assertEquals( 1, computed.size() );
    assertEquals( State.COMPUTED, computed.get( 0 ).state() );
    assertTrue( computed.get( 0 ).rows() );
  }

  @Test
  public void resolvingStaysInTheRepository() {
    assertEquals( "/public/a.ktr", PipelineReaders.resolveTarget( "/public/r/x.prpt", "../a.ktr" ) );
    assertEquals( "/a.ktr", PipelineReaders.resolveTarget( "/public/x.prpt", "../../../../a.ktr" ) );
    assertEquals( "/etl/a.ktr", PipelineReaders.resolveTarget( "/public/x.prpt", "solution:etl/a.ktr" ) );
    assertEquals( "/home/a.ktr", PipelineReaders.resolveTarget( "/public/x.prpt", "/home/a.ktr" ) );
  }

  @Test
  public void noDtdsAndNoEntities() {
    byte[] evil = "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><CDADescriptor>&e;</CDADescriptor>".getBytes();
    assertThrows( IllegalArgumentException.class, () -> PipelineReaders.uses( "/x.cda", evil ) );
  }

  static byte[] zipOf( int entries, int bytesEach ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out ) ) {
      byte[] zeros = new byte[ bytesEach ];
      for ( int i = 0; i < entries; i++ ) {
        z.putNextEntry( new ZipEntry( "part" + i ) );
        z.write( zeros );
      }
    }
    return out.toByteArray();
  }

  @Test
  public void tooManyEntriesIsTooLargeToCheck() throws Exception {
    byte[] zip = zipOf( PipelineReaders.MAX_ENTRIES + 1, 1 );
    assertThrows( PipelineReaders.TooLarge.class, () -> PipelineReaders.uses( "/r.prpt", zip ) );
  }

  @Test
  public void tooMuchUnpackedIsTooLargeToCheck() throws Exception {
    // About 60 MB unpacked from well under 1 MB packed.
    byte[] zip = zipOf( 30, 2 * 1024 * 1024 );
    assertTrue( zip.length < 1024 * 1024 );
    assertThrows( PipelineReaders.TooLarge.class, () -> PipelineReaders.uses( "/r.prpt", zip ) );
  }

  @Test
  public void aPartOverItsLimitIsTooLargeToCheck() throws Exception {
    byte[] prpt = report( Map.of( "datasources/kettle-ds.xml", "<x>" + "a".repeat( PipelineReaders.MAX_PART ) + "</x>" ) );
    assertThrows( PipelineReaders.TooLarge.class, () -> PipelineReaders.uses( "/r.prpt", prpt ) );
  }
}
