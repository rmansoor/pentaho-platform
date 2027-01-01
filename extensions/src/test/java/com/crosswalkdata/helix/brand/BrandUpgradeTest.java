/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * CWBA-1504: upgrades and backups keep the brand. The brand is data in one folder (system/helix-brand, or
 * HELIX_BRAND_DIR): the server zip brings no such folder, the folder holds no path of its own so a copy works anywhere,
 * a new server (a new service) on the folder serves the same brand, and a pack this version can't read is kept, not
 * replaced. The end-to-end check is .github/ci-brand-upgrade.sh.
 */
public class BrandUpgradeTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  Path folder;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    folder = tmp.getRoot().toPath().resolve( "system" ).resolve( "helix-brand" );
  }

  BrandService service( Path f ) {
    return new BrandService( f, BrandStore.DEFAULT_TENANT, new BrandServiceTest.TestClock(), new BrandValidator() );
  }

  /** Publishes acme-analytics, then lakeside-health, and leaves a draft. */
  BrandService withHistory( Path f ) throws Exception {
    BrandService s = service( f );
    for ( String sample : BrandContractTest.SAMPLE_NAMES ) {
      s.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( sample ), false ) ), "admin",
        false );
      s.publish( "admin", null );
    }
    s.saveDraft( new com.fasterxml.jackson.databind.ObjectMapper().readTree( "{\"schema\":1,\"name\":\"Next\"}" ),
      "admin" );
    return s;
  }

  static Map<String, byte[]> tree( Path root ) throws IOException {
    Map<String, byte[]> out = new TreeMap<>();
    try ( Stream<Path> files = Files.walk( root ) ) {
      for ( Path p : (Iterable<Path>) files.filter( Files::isRegularFile )::iterator ) {
        out.put( root.relativize( p ).toString().replace( '\\', '/' ), Files.readAllBytes( p ) );
      }
    }
    return out;
  }

  static void copy( Path from, Path to ) throws IOException {
    try ( Stream<Path> files = Files.walk( from ) ) {
      for ( Path p : (Iterable<Path>) files::iterator ) {
        Path target = to.resolve( from.relativize( p ).toString() );
        if ( Files.isDirectory( p ) ) {
          Files.createDirectories( target );
        } else {
          Files.copy( p, target );
        }
      }
    }
  }

  static void assertSameBrand( BrandService a, BrandService b ) throws Exception {
    BrandService.Snapshot x = a.published();
    BrandService.Snapshot y = b.published();
    assertEquals( x.revision(), y.revision() );
    assertEquals( x.hash(), y.hash() );
    assertEquals( x.css(), y.css() );
    assertEquals( x.assets(), y.assets() );
    assertEquals( x.pack().brand(), y.pack().brand() );
    assertEquals( null, y.problem() );
    for ( String name : x.assets().values() ) {
      assertArrayEquals( a.asset( name ).get().bytes(), b.asset( name ).get().bytes() );
    }
    assertEquals( a.revisions().size(), b.revisions().size() );
    assertEquals( a.draft().pack().brand(), b.draft().pack().brand() );
    assertEquals( a.draft().draft(), b.draft().draft() );
  }

  @Test
  public void theServerZipBringsNoBrandFolder() {
    Path system = BrandContractTest.REPO.resolve( "assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );
    assertTrue( system.toString(), Files.isDirectory( system ) );
    assertFalse( "an upgrade would bring it over the customer's", Files.exists( system.resolve( "helix-brand" ) ) );
  }

  @Test
  public void aNewServerOnTheFolderServesTheSameBrand() throws Exception {
    BrandService before = withHistory( folder );
    assertEquals( 2, before.published().revision() );
    Map<String, byte[]> files = tree( folder );
    BrandService after = service( folder );
    assertSameBrand( before, after );
    // reading changes nothing in the folder
    after.status();
    after.revisions();
    assertEquals( files.keySet(), tree( folder ).keySet() );
    tree( folder ).forEach( ( k, v ) -> assertArrayEquals( k, files.get( k ), v ) );
  }

  @Test
  public void aBackupCopiedAnywhereServesTheSameBrand() throws Exception {
    BrandService original = withHistory( folder );
    Path backup = tmp.getRoot().toPath().resolve( "elsewhere" ).resolve( "brand-volume" );
    copy( folder, backup );
    assertSameBrand( original, service( backup ) );
    // and the folder names no path of its own, so the copy doesn't lead back to the original
    String home = folder.toAbsolutePath().toString();
    tree( backup ).forEach( ( k, v ) -> assertFalse( k, new String( v, StandardCharsets.ISO_8859_1 ).contains( home ) ) );
  }

  @Test
  public void theBrandFolderIsTheSettingOrSystemHelixBrand() {
    Path system = tmp.getRoot().toPath().resolve( "system" );
    assertEquals( system.resolve( "helix-brand" ), BrandService.folder( system, Map.of() ) );
    assertEquals( system.resolve( "helix-brand" ), BrandService.folder( system, Map.of( BrandService.ENV, " " ) ) );
    assertEquals( Path.of( "/data/brand" ), BrandService.folder( system, Map.of( BrandService.ENV, " /data/brand " ) ) );
  }

  @Test
  public void aPackThisVersionCantReadIsKeptNotReplaced() throws Exception {
    BrandService s = withHistory( folder );
    // a newer server wrote revision 2 in a later schema; this (older) server runs on the folder again
    Path newer = folder.resolve( "default/revisions/2/brand.json" );
    Files.writeString( newer, "{\"schema\":2,\"name\":\"From the future\"}" );
    Map<String, byte[]> files = tree( folder );
    BrandService older = service( folder );
    assertEquals( BrandService.NEWER_SCHEMA, older.published().problem() );
    assertTrue( older.published().isDefault() );
    older.status();
    older.revisions();
    older.draft();
    assertEquals( files.keySet(), tree( folder ).keySet() );
    tree( folder ).forEach( ( k, v ) -> assertArrayEquals( k, files.get( k ), v ) );
    // and the newer server, back on the folder, finds its pack as it left it
    assertEquals( "From the future",
      new com.fasterxml.jackson.databind.ObjectMapper().readTree( newer.toFile() ).path( "name" ).asText() );
    assertEquals( 2, s.revisions().get( 0 ).path( "revision" ).asInt() );
  }
}
