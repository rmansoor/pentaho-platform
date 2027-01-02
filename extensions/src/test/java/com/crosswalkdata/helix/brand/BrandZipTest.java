/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.BeforeClass;
import org.junit.Test;

/** brand-pack.zip (CWBA-1481): zip-slip, bombs, size and entry limits, nested archives, unknown files, round trip. */
public class BrandZipTest {

  @BeforeClass
  public static void load() throws Exception {
    BrandContractTest.load();
  }

  /** The files of a sample folder, by their path in the pack. */
  static Map<String, byte[]> sampleEntries( String sample ) throws Exception {
    Path dir = BrandContractTest.SAMPLES.resolve( sample );
    Map<String, byte[]> out = new LinkedHashMap<>();
    out.put( "brand.json", Files.readAllBytes( dir.resolve( "brand.json" ) ) );
    try ( Stream<Path> files = Files.walk( dir ) ) {
      for ( Path p : (Iterable<Path>) files.filter( Files::isRegularFile ).sorted()::iterator ) {
        String name = dir.relativize( p ).toString().replace( '\\', '/' );
        if ( !"brand.json".equals( name ) ) {
          out.put( name, Files.readAllBytes( p ) );
        }
      }
    }
    return out;
  }

  static byte[] zip( Map<String, byte[]> entries, boolean stored ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out ) ) {
      for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
        ZipEntry ze = new ZipEntry( e.getKey() );
        if ( stored ) {
          CRC32 crc = new CRC32();
          crc.update( e.getValue() );
          ze.setMethod( ZipEntry.STORED );
          ze.setSize( e.getValue().length );
          ze.setCompressedSize( e.getValue().length );
          ze.setCrc( crc.getValue() );
        }
        z.putNextEntry( ze );
        z.write( e.getValue() );
        z.closeEntry();
      }
    }
    return out.toByteArray();
  }

  static BrandZip.Result read( Map<String, byte[]> entries ) throws Exception {
    return BrandZip.read( new ByteArrayInputStream( zip( entries, false ) ) );
  }

  static String refused( BrandZip.Result r ) {
    assertFalse( r.ok() );
    assertNull( r.pack() );
    return r.problems().get( 0 ).rule();
  }

  static Map<String, byte[]> with( String name, byte[] bytes ) throws Exception {
    Map<String, byte[]> m = sampleEntries( "lakeside-health" );
    m.put( name, bytes );
    return m;
  }

  @Test
  public void bothSamplesImportWithImagesReEncoded() throws Exception {
    for ( String s : BrandContractTest.SAMPLE_NAMES ) {
      BrandZip.Result r = read( sampleEntries( s ) );
      assertTrue( s + " " + r.problems(), r.ok() );
      assertEquals( BrandContractTest.sample( s ).path( "name" ), r.pack().brand().path( "name" ) );
      r.pack().files().forEach( ( p, b ) -> assertEquals( p, "png", BrandPack.type( b ) ) );
      assertEquals( r.pack().namedFiles().size(), r.pack().files().size() );
    }
  }

  @Test
  public void aZipOfTheFolderItselfIsReadAsIfMadeInside() throws Exception {
    Map<String, byte[]> nested = new LinkedHashMap<>();
    sampleEntries( "lakeside-health" ).forEach( ( k, v ) -> nested.put( "lakeside-health/" + k, v ) );
    nested.put( "__MACOSX/lakeside-health/._brand.json", new byte[] { 0, 5, 22, 7 } );
    nested.put( "lakeside-health/.DS_Store", new byte[] { 0, 0, 0, 1 } );
    BrandZip.Result r = read( nested );
    assertTrue( r.problems().toString(), r.ok() );
    assertEquals( List.of( "logos/favicon.png", "logos/mark.png" ), List.copyOf( r.pack().files().keySet() ) );
  }

  @Test
  public void pathsOutsideThePackAreRefused() throws Exception {
    byte[] png = BrandImagesTest.png( 8, 8 );
    for ( String bad : List.of( "../evil.png", "logos/../../evil.png", "/etc/evil.png", "logos\\evil.png",
      "C:/evil.png", "logos/..", "../../../../tmp/x" ) ) {
      assertEquals( bad, "ZIP_PATH", refused( read( with( bad, png ) ) ) );
    }
  }

  @Test
  public void moreThan50EntriesAreRefused() throws Exception {
    Map<String, byte[]> m = sampleEntries( "lakeside-health" );
    for ( int i = 0; i < 50; i++ ) {
      m.put( "logos/x" + i + ".png", new byte[] { 1 } );
    }
    assertEquals( "ZIP_ENTRIES", refused( read( m ) ) );
  }

  @Test
  public void moreThan5MbIsRefusedWhileReading() throws Exception {
    Map<String, byte[]> m = sampleEntries( "lakeside-health" );
    Random rnd = new Random( 3 );
    for ( int i = 0; i < 11; i++ ) {
      byte[] b = new byte[ 500 * 1024 ];
      rnd.nextBytes( b );
      m.put( "logos/noise-" + i + ".png", b );
    }
    byte[] z = zip( m, true );
    assertTrue( z.length > BrandZip.MAX_ZIP );
    assertEquals( "ZIP_SIZE", refused( BrandZip.read( new ByteArrayInputStream( z ) ) ) );
  }

  @Test
  public void aBombIsStoppedAtThePerFileLimit() throws Exception {
    byte[] zeros = new byte[ 50 * 1024 * 1024 ];
    byte[] z = zip( with( "logos/mark.png", zeros ), false );
    assertTrue( "50 MB of zeros packs small: " + z.length, z.length < 200_000 );
    BrandZip.Result r = BrandZip.read( new ByteArrayInputStream( z ) );
    assertEquals( "ZIP_SIZE", refused( r ) );
    assertTrue( r.problems().get( 0 ).message().contains( "512 KB" ) );
    assertEquals( "ZIP_SIZE", refused( read( with( "brand.json", new byte[ 100 * 1024 ] ) ) ) );
  }

  @Test
  public void aBombOfManySmallFilesIsStoppedAtTheTotal() throws Exception {
    Map<String, byte[]> m = sampleEntries( "lakeside-health" );
    for ( int i = 0; i < 20; i++ ) {
      m.put( "logos/zeros-" + i + ".png", new byte[ 500 * 1024 ] );
    }
    byte[] z = zip( m, false );
    assertTrue( z.length < BrandZip.MAX_ZIP );
    BrandZip.Result r = BrandZip.read( new ByteArrayInputStream( z ) );
    assertEquals( "ZIP_SIZE", refused( r ) );
    assertTrue( r.problems().get( 0 ).message().contains( "8 MB" ) );
  }

  @Test
  public void nestedArchivesAreRefusedByNameAndByContent() throws Exception {
    byte[] inner = zip( Map.of( "a.txt", new byte[] { 1 } ), false );
    assertEquals( "ZIP_NESTED", refused( read( with( "logos/inner.zip", inner ) ) ) );
    assertEquals( "ZIP_NESTED", refused( read( with( "plugin.jar", inner ) ) ) );
    assertEquals( "ZIP_NESTED", refused( read( with( "logos/mark.png", inner ) ) ) );
  }

  @Test
  public void filesBrandJsonDoesntNameAreRefused() throws Exception {
    assertEquals( "ZIP_UNKNOWN_FILE", refused( read( with( "logos/extra.png", BrandImagesTest.png( 8, 8 ) ) ) ) );
    assertEquals( "ZIP_UNKNOWN_FILE", refused( read( with( "README.txt", "hi".getBytes( StandardCharsets.UTF_8 ) ) ) ) );
    assertEquals( "ZIP_UNKNOWN_FILE", refused( read( with( "logos/run.sh", "x".getBytes( StandardCharsets.UTF_8 ) ) ) ) );
  }

  @Test
  public void aNamedFileThatIsMissingOrNotAnImageIsRefused() throws Exception {
    Map<String, byte[]> m = sampleEntries( "lakeside-health" );
    m.remove( "logos/favicon.png" );
    assertEquals( "MISSING_FILE", refused( read( m ) ) );
    assertEquals( "IMAGE_TYPE", refused( read( with( "logos/mark.png", "<svg/>".getBytes( StandardCharsets.UTF_8 ) ) ) ) );
  }

  @Test
  public void brandJsonMustBeThereAndFitTheSchema() throws Exception {
    Map<String, byte[]> m = sampleEntries( "lakeside-health" );
    m.remove( "brand.json" );
    assertEquals( "SCHEMA", refused( read( m ) ) );
    assertEquals( "SCHEMA", refused( read( with( "brand.json", "{not json".getBytes( StandardCharsets.UTF_8 ) ) ) ) );
    BrandZip.Result newer = read( with( "brand.json", "{\"schema\":2}".getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( "SCHEMA", refused( newer ) );
    assertTrue( newer.problems().get( 0 ).message().contains( "schema 2" ) );
    assertEquals( "SCHEMA", refused( read( with( "brand.json",
      "{\"schema\":1,\"name\":\"<b>x</b>\"}".getBytes( StandardCharsets.UTF_8 ) ) ) ) );
  }

  @Test
  public void somethingThatIsNotAZipIsRefused() {
    BrandZip.Result r = BrandZip.read( new ByteArrayInputStream( "not a zip".getBytes( StandardCharsets.UTF_8 ) ) );
    assertFalse( r.ok() );
  }

  @Test
  public void anExportImportsAgainUnchanged() throws Exception {
    BrandPack pack = read( sampleEntries( "acme-analytics" ) ).pack();
    byte[] exported = BrandZip.write( pack );
    BrandZip.Result again = BrandZip.read( new ByteArrayInputStream( exported ) );
    assertTrue( again.problems().toString(), again.ok() );
    assertEquals( pack.brand(), again.pack().brand() );
    assertEquals( pack.files().keySet(), again.pack().files().keySet() );
    assertTrue( BrandDiff.changes( pack, again.pack() ).stream()
      .allMatch( c -> c.get( "field" ).toString().startsWith( "files." ) ) );
  }

  @Test
  public void theRevisionOfAnImportedPackIsDropped() throws Exception {
    byte[] json = "{\"schema\":1,\"revision\":42,\"name\":\"X\"}".getBytes( StandardCharsets.UTF_8 );
    BrandZip.Result r = read( Map.of( "brand.json", json ) );
    assertTrue( r.problems().toString(), r.ok() );
    assertFalse( r.pack().brand().has( "revision" ) );
  }
}
