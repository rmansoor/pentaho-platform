/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Enumeration;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.After;
import org.junit.Test;

/**
 * CWBA-528: an imported .prpt is checked for its unpacked size before the engine reads it. The files are made here: a
 * test report with entries added.
 */
public class PrptUnpackLimitTest {
  private static final File REPORT = new File( "src/test/resources/SchedulerResourceTest/simpleReport.prpt" );
  private static final int MB = 1024 * 1024;

  @After
  public void clear() {
    System.clearProperty( PrptUnpackLimit.UNPACKED_MB );
    System.clearProperty( PrptUnpackLimit.ENTRIES );
    System.clearProperty( PrptUnpackLimit.RATIO );
  }

  @Test
  public void anOrdinaryReportWithPicturesPasses() throws Exception {
    PrptUnpackLimit.check( read( REPORT ) );
    // 40 MB of pictures: packed already, they unpack to their packed size
    PrptUnpackLimit.check( with( 40, "resources/photo%d.jpg", MB, false, false ) );
  }

  @Test
  public void justUnderAndJustOverTheUnpackedSize() throws Exception {
    System.setProperty( PrptUnpackLimit.UNPACKED_MB, "1" );
    int room = (int) ( MB - unpacked( REPORT ) );
    PrptUnpackLimit.check( with( 1, "resources/fill%d.bin", room, false, false ) );
    PlatformImportException e = assertThrows( PlatformImportException.class,
      () -> PrptUnpackLimit.check( with( 1, "resources/fill%d.bin", room + 1, false, false ) ) );
    assertEquals( "The report is larger than 1 MB unpacked, the most a report may be", e.getMessage() );
  }

  @Test
  public void theSizeIsCountedWhileReading() {
    // deflated entries written as a stream carry their sizes after the data; the check doesn't need them
    System.setProperty( PrptUnpackLimit.UNPACKED_MB, "1" );
    assertThrows( PlatformImportException.class,
      () -> PrptUnpackLimit.check( with( 1, "content%d.xml", 3 * MB / 2, true, true ) ) );
  }

  @Test
  public void justUnderAndJustOverTheNumberOfFiles() throws Exception {
    int have;
    try ( ZipFile z = new ZipFile( REPORT ) ) {
      have = z.size();
    }
    System.setProperty( PrptUnpackLimit.ENTRIES, String.valueOf( have + 3 ) );
    PrptUnpackLimit.check( with( 3, "resources/e%d.txt", 10, false, true ) );
    assertThrows( PlatformImportException.class, () -> PrptUnpackLimit.check( with( 4, "resources/e%d.txt", 10, false, true ) ) );
  }

  @Test
  public void aFileThatGrowsFarMoreThanReportFilesDoIsRefused() throws Exception {
    byte[] tight = with( 1, "content%d.xml", 8 * MB, true, true );
    PlatformImportException e = assertThrows( PlatformImportException.class, () -> PrptUnpackLimit.check( tight ) );
    assertTrue( e.getMessage(), e.getMessage().startsWith( "A file in the report unpacks to more than 100 times" ) );
    System.setProperty( PrptUnpackLimit.RATIO, "100000" );
    PrptUnpackLimit.check( tight );
  }

  @Test
  public void theImportHandlerChecksFirst() {
    System.setProperty( PrptUnpackLimit.UNPACKED_MB, "1" );
    PRPTImportHandler handler = new PRPTImportHandler( java.util.Collections.emptyList() );
    // with the Reporting service present the size is checked before the service reads the file
    try ( org.mockito.MockedStatic<org.pentaho.platform.engine.core.system.PentahoSystem> system =
            org.mockito.Mockito.mockStatic( org.pentaho.platform.engine.core.system.PentahoSystem.class ) ) {
      system.when( () -> org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.helix.engines.reporting.ReportingService.class ) )
        .thenReturn( org.mockito.Mockito.mock( org.pentaho.helix.engines.reporting.ReportingService.class ) );
      PlatformImportException e = assertThrows( PlatformImportException.class,
        () -> handler.extractMetaData( with( 1, "resources/fill%d.bin", 2 * MB, false, false ) ) );
      assertTrue( e.getMessage(), e.getMessage().contains( "MB unpacked" ) );
    }
  }

  @Test
  public void badSettingsFallBackToTheDefaults() {
    System.setProperty( PrptUnpackLimit.UNPACKED_MB, "lots" );
    assertEquals( PrptUnpackLimit.MAX_UNPACKED_MB, PrptUnpackLimit.setting( PrptUnpackLimit.UNPACKED_MB, PrptUnpackLimit.MAX_UNPACKED_MB ) );
    System.setProperty( PrptUnpackLimit.UNPACKED_MB, "0" );
    assertEquals( PrptUnpackLimit.MAX_UNPACKED_MB, PrptUnpackLimit.setting( PrptUnpackLimit.UNPACKED_MB, PrptUnpackLimit.MAX_UNPACKED_MB ) );
  }

  private static byte[] read( File f ) throws Exception {
    return java.nio.file.Files.readAllBytes( f.toPath() );
  }

  private static long unpacked( File f ) throws Exception {
    long n = 0;
    try ( ZipFile z = new ZipFile( f ) ) {
      for ( Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
        n += z.getInputStream( en.nextElement() ).readAllBytes().length;
      }
    }
    return n;
  }

  /** The test report with {@code count} more entries of {@code size} bytes: zeros when {@code zeros}, else random. */
  private static byte[] with( int count, String name, int size, boolean zeros, boolean deflated ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Random random = new Random( 7 );
    try ( ZipOutputStream zo = new ZipOutputStream( out ); ZipFile z = new ZipFile( REPORT ) ) {
      for ( Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
        ZipEntry e = en.nextElement();
        put( zo, e.getName(), z.getInputStream( e ).readAllBytes(), e.getMethod() != ZipEntry.STORED );
      }
      for ( int i = 0; i < count; i++ ) {
        byte[] data = new byte[ size ];
        if ( !zeros ) {
          random.nextBytes( data );
        }
        put( zo, String.format( name, i ), data, deflated );
      }
    }
    return out.toByteArray();
  }

  private static void put( ZipOutputStream zo, String name, byte[] data, boolean deflated ) throws Exception {
    ZipEntry n = new ZipEntry( name );
    if ( !deflated ) {
      n.setMethod( ZipEntry.STORED );
      n.setSize( data.length );
      CRC32 crc = new CRC32();
      crc.update( data );
      n.setCrc( crc.getValue() );
    }
    zo.putNextEntry( n );
    zo.write( data );
    zo.closeEntry();
  }
}
