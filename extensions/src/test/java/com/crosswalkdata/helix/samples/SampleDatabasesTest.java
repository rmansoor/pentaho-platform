/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The sample databases of the installed samples packages (CWBA-1122), on packages made here: which are served, the seed
 * unzipped only when it changed, the turned-off and refused ones kept but not served, and the renames when a package no
 * longer declares its database, or has left the Plugin Manager and the importer has decided (CWBA-1468): a second time
 * too. Nothing is deleted.
 */
public class SampleDatabasesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-28T18:30:05Z" ), ZoneOffset.UTC );
  private static final String SEED = "CREATE TABLE T(A INT PRIMARY KEY)\nINSERT INTO T VALUES(1)\n";

  private Path packages;
  private Path seeds;
  private Path data;
  /** The Plugin Manager's checksums, by package folder: what it installed. */
  private final Map<Path, Map<String, String>> installed = new HashMap<>();
  private final SampleDatabases.Checksums sums = folder -> Optional.ofNullable( installed.get( folder ) );

  @Before
  public void folders() throws IOException {
    packages = tmp.newFolder( "system" ).toPath();
    seeds = tmp.newFolder( "seeds" ).toPath();
    data = tmp.newFolder( "data" ).toPath();
  }

  static byte[] gzip( String s ) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try ( GZIPOutputStream z = new GZIPOutputStream( b ) ) {
      z.write( s.getBytes( StandardCharsets.UTF_8 ) );
    }
    return b.toByteArray();
  }

  /** A package as the Plugin Manager installs it, its database declared as given (null: none). */
  SampleDatabases.Pkg pkg( String id, String version, String name, String seed, boolean off ) throws IOException {
    Path folder = packages.resolve( id );
    Path samples = folder.resolve( "samples" );
    Files.createDirectories( samples.resolve( "database" ) );
    Map<String, String> files = new HashMap<>();
    String db = "";
    if ( name != null ) {
      byte[] gz = gzip( seed );
      String path = "database/" + name + ".script.gz";
      Files.write( samples.resolve( path ), gz );
      files.put( "samples/" + path, SamplePackages.sha256( gz ) );
      db = ", \"database\": {\"name\": \"" + name + "\", \"seed\": \"" + path + "\", \"sha256\": \""
        + SamplePackages.sha256( gz ) + "\"}";
    }
    byte[] index = ( "{\"formatVersion\": 1, \"id\": \"" + id + "\"" + db + "}" ).getBytes( StandardCharsets.UTF_8 );
    Files.write( samples.resolve( "samples.json" ), index );
    files.put( "samples/samples.json", SamplePackages.sha256( index ) );
    installed.put( folder, files );
    return new SampleDatabases.Pkg( id, version, folder, off );
  }

  SampleDatabases.Pkg retail() throws IOException {
    return pkg( "samples-retail", "1.0.0", "retail", SEED, false );
  }

  SampleDatabases.Result start( SampleDatabases.Pkg... pkgs ) {
    return SampleDatabases.prepare( List.of( pkgs ), sums, seeds, data, CLOCK );
  }

  /** The files HSQLDB would have written for a database. */
  void databaseFiles( String name ) throws IOException {
    for ( String ext : List.of( "properties", "script", "log" ) ) {
      Files.writeString( data.resolve( name + "db." + ext ), "user data " + ext );
    }
  }

  TreeSet<String> dataFiles() throws IOException {
    try ( Stream<Path> s = Files.list( data ) ) {
      return s.map( p -> p.getFileName().toString() ).collect( Collectors.toCollection( TreeSet::new ) );
    }
  }

  /** The databases {@code decide} was asked to stop serving, in order. */
  private final java.util.List<String> stopped = new java.util.ArrayList<>();

  /** The importer's decision for a database of a package that left. */
  List<String> decide( String name, boolean keep ) throws IOException {
    return SampleDatabases.decide( data, name, keep, CLOCK, stopped::add );
  }

  JsonNode record() throws IOException {
    return JSON.readTree( data.resolve( SampleDatabases.RECORD ).toFile() ).path( "databases" );
  }

  @Test
  public void anInstalledPackagesDatabaseIsServedAndItsSeedUnzipped() throws Exception {
    SampleDatabases.Result r = start( retail() );
    assertEquals( List.of( new SampleDatabases.Started( "retail", "file:./data/hsqldb/retaildb", "samples-retail", "1.0.0" ) ),
      r.started() );
    assertTrue( r.withheld().isEmpty() );
    assertEquals( SEED, Files.readString( seeds.resolve( "retail.script" ) ) );
    assertEquals( "samples-retail", record().path( "retail" ).path( "package" ).asText() );
    assertEquals( "1.0.0", record().path( "retail" ).path( "version" ).asText() );
    // written through a temporary file, none left
    assertEquals( new TreeSet<>( List.of( SampleDatabases.RECORD ) ), dataFiles() );
  }

  @Test
  public void theSeedIsUnzippedOnlyWhenItChanged() throws Exception {
    start( retail() );
    Files.writeString( seeds.resolve( "retail.script" ), "not rewritten" );
    start( retail() );
    assertEquals( "not rewritten", Files.readString( seeds.resolve( "retail.script" ) ) );
    // an upgrade with a new seed
    String v2 = SEED + "INSERT INTO T VALUES(2)\n";
    start( pkg( "samples-retail", "1.1.0", "retail", v2, false ) );
    assertEquals( v2, Files.readString( seeds.resolve( "retail.script" ) ) );
    assertEquals( "1.1.0", record().path( "retail" ).path( "version" ).asText() );
    // the seed gone from the seed folder: written again
    Files.delete( seeds.resolve( "retail.script" ) );
    start( pkg( "samples-retail", "1.1.0", "retail", v2, false ) );
    assertEquals( v2, Files.readString( seeds.resolve( "retail.script" ) ) );
  }

  @Test
  public void aPackageWithNoDatabaseServesNone() throws Exception {
    SampleDatabases.Result r = start( pkg( "samples-retail", "1.0.0", null, null, false ) );
    assertTrue( r.started().isEmpty() );
    assertFalse( Files.exists( data.resolve( SampleDatabases.RECORD ) ) );
  }

  @Test
  public void aTurnedOffPackagesDatabaseIsNotServedAndKeepsItsFiles() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    SampleDatabases.Result r = start( pkg( "samples-retail", "1.0.0", "retail", SEED, true ) );
    assertTrue( r.started().isEmpty() );
    assertEquals( List.of( "retail" ), List.copyOf( r.withheld() ) );
    assertTrue( r.renamed().isEmpty() );
    assertTrue( Files.exists( data.resolve( "retaildb.script" ) ) );
    assertEquals( "samples-retail", record().path( "retail" ).path( "package" ).asText() );
    // on again: served, the same files
    assertEquals( 1, start( retail() ).started().size() );
    assertEquals( "user data script", Files.readString( data.resolve( "retaildb.script" ) ) );
  }

  @Test
  public void badAndReservedNamesAreRefused() throws Exception {
    for ( String name : List.of( "Retail", "1retail", "retail-db", "a234567890123456789012345678901x", "hibernate",
      "quartz", "jackrabbit", "datasets", "sampledata" ) ) {
      SampleDatabases.Result r = start( pkg( "samples-retail", "1.0.0", name, SEED, false ) );
      assertTrue( name, r.started().isEmpty() );
      assertFalse( name, Files.exists( seeds.resolve( name + ".script" ) ) );
    }
    // the longest name taken: 31 characters
    assertEquals( 1, start( pkg( "samples-retail", "1.0.0", "a23456789012345678901234567890x", SEED, false ) )
      .started().size() );
  }

  @Test
  public void aNameTwoPackagesDeclareIsRefusedForBoth() throws Exception {
    SampleDatabases.Result r = start( retail(), pkg( "samples-other", "1.0.0", "retail", SEED, false ),
      pkg( "samples-meridian-health", "1.0.0", "healthcare", SEED, false ) );
    assertEquals( List.of( "healthcare" ), r.started().stream().map( SampleDatabases.Started::name ).toList() );
    assertEquals( List.of( "retail" ), List.copyOf( r.withheld() ) );
    assertFalse( Files.exists( seeds.resolve( "retail.script" ) ) );
  }

  @Test
  public void aSeedChangedAfterTheInstallIsRefused() throws Exception {
    SampleDatabases.Pkg p = retail();
    Files.write( p.folder().resolve( "samples/database/retail.script.gz" ), gzip( "DROP TABLE T\n" ) );
    SampleDatabases.Result r = start( p );
    assertTrue( r.started().isEmpty() );
    assertEquals( List.of( "retail" ), List.copyOf( r.withheld() ) );
    assertFalse( Files.exists( seeds.resolve( "retail.script" ) ) );
  }

  @Test
  public void aSeedThatDoesNotMatchSamplesJsonIsRefused() throws Exception {
    SampleDatabases.Pkg p = retail();
    // the Plugin Manager installed it like that, but samples.json names another seed
    Path gz = p.folder().resolve( "samples/database/retail.script.gz" );
    byte[] other = gzip( "other" );
    Files.write( gz, other );
    installed.get( p.folder() ).put( "samples/database/retail.script.gz", SamplePackages.sha256( other ) );
    assertTrue( start( p ).started().isEmpty() );
  }

  @Test
  public void aSeedElsewhereOrNoChecksumsIsRefused() throws Exception {
    SampleDatabases.Pkg p = retail();
    Path index = p.folder().resolve( "samples/samples.json" );
    byte[] moved = Files.readString( index ).replace( "database/retail.script.gz", "../../retail.script.gz" )
      .getBytes( StandardCharsets.UTF_8 );
    Files.write( index, moved );
    installed.get( p.folder() ).put( "samples/samples.json", SamplePackages.sha256( moved ) );
    assertTrue( start( p ).started().isEmpty() );

    SampleDatabases.Pkg q = retail();
    installed.remove( q.folder() );                     // copied in by hand: no checksums
    assertTrue( start( q ).started().isEmpty() );
  }

  @Test
  public void aRemovedPackagesDatabaseStaysServedUntilTheImporterDecides() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    for ( int starts = 0; starts < 2; starts++ ) {
      SampleDatabases.Result r = start();
      assertEquals( List.of( new SampleDatabases.Started( "retail", "file:./data/hsqldb/retaildb", "samples-retail", "1.0.0" ) ),
        r.started() );
      assertEquals( List.of( "retail" ), r.retiring() );
      assertTrue( r.renamed().isEmpty() );
      assertEquals( new TreeSet<>( List.of( SampleDatabases.RECORD, "retaildb.log", "retaildb.properties", "retaildb.script" ) ),
        dataFiles() );
      assertTrue( record().path( "retail" ).path( "retiring" ).asBoolean() );
      assertEquals( "samples-retail", record().path( "retail" ).path( "package" ).asText() );
    }
    assertEquals( java.util.Map.of( "retail", "samples-retail" ), SampleDatabases.retiringIn( data ) );
  }

  @Test
  public void whenTheConnectionIsGoneTheDecisionRenamesTheDatabaseNeverDeletesIt() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    start();
    assertEquals( List.of( "retaildb.log.removed", "retaildb.properties.removed", "retaildb.script.removed" ),
      decide( "retail", false ) );
    assertEquals( List.of( "retail" ), stopped );                 // stopped first, then renamed
    assertEquals( new TreeSet<>( List.of( SampleDatabases.RECORD, "retaildb.log.removed", "retaildb.properties.removed",
      "retaildb.script.removed" ) ), dataFiles() );
    assertEquals( "user data script", Files.readString( data.resolve( "retaildb.script.removed" ) ) );
    assertTrue( record().path( "retail" ).isMissingNode() );
    assertTrue( Files.exists( seeds.resolve( "retail.script" ) ) );     // the seed stays too
    // once only
    assertEquals( List.of(), decide( "retail", false ) );
    SampleDatabases.Result r = start();
    assertTrue( r.started().isEmpty() );
    assertTrue( r.retiring().isEmpty() );
    assertTrue( r.renamed().isEmpty() );
  }

  @Test
  public void whenTheConnectionStaysTheFilesStayAndTheEntryIsDropped() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    start();
    assertEquals( List.of(), decide( "retail", true ) );
    assertTrue( stopped.isEmpty() );                              // still served: its reports keep their data
    assertEquals( new TreeSet<>( List.of( SampleDatabases.RECORD, "retaildb.log", "retaildb.properties", "retaildb.script" ) ),
      dataFiles() );
    assertTrue( record().path( "retail" ).isMissingNode() );
    // from the next start the legacy databases list serves it (healthcare, saas and retail), not this class
    SampleDatabases.Result r = start();
    assertTrue( r.started().isEmpty() );
    assertTrue( r.renamed().isEmpty() );
    assertTrue( Files.exists( data.resolve( "retaildb.script" ) ) );
  }

  @Test
  public void aDecisionForADatabaseNotWaitingForOneChangesNothing() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    assertEquals( List.of(), decide( "retail", false ) );         // its package is installed
    assertEquals( List.of(), decide( "nosuch", false ) );
    assertEquals( List.of(), decide( "hibernate", false ) );
    assertTrue( stopped.isEmpty() );
    assertTrue( Files.exists( data.resolve( "retaildb.script" ) ) );
    assertEquals( "samples-retail", record().path( "retail" ).path( "package" ).asText() );
  }

  @Test
  public void aPackageInstalledAgainBeforeTheDecisionTakesItsDatabaseOver() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    start();
    SampleDatabases.Result r = start( retail() );
    assertEquals( List.of( new SampleDatabases.Started( "retail", "file:./data/hsqldb/retaildb", "samples-retail", "1.0.0" ) ),
      r.started() );
    assertTrue( r.retiring().isEmpty() );
    assertFalse( record().path( "retail" ).has( "retiring" ) );
    assertEquals( List.of(), decide( "retail", false ) );         // nothing is waiting for one any more
    assertTrue( Files.exists( data.resolve( "retaildb.script" ) ) );
  }

  @Test
  public void twoPackagesGoneOneDecidedEachWay() throws Exception {
    start( retail(), pkg( "samples-saas", "1.0.0", "saas", SEED, false ) );
    databaseFiles( "retail" );
    databaseFiles( "saas" );
    SampleDatabases.Result r = start();
    assertEquals( List.of( "retail", "saas" ), r.retiring().stream().sorted().toList() );
    decide( "retail", true );
    decide( "saas", false );
    assertTrue( dataFiles().containsAll( List.of( "retaildb.script", "saasdb.script.removed" ) ) );
    assertFalse( dataFiles().contains( "saasdb.script" ) );
    assertTrue( record().path( "retail" ).isMissingNode() );
    assertTrue( record().path( "saas" ).isMissingNode() );
  }

  @Test
  public void aGonePackagesDatabaseWithoutFilesIsDroppedAtOnce() throws Exception {
    start( retail() );                                            // never written: the server didn't get to make it
    SampleDatabases.Result r = start();
    assertTrue( r.started().isEmpty() );
    assertEquals( List.of( "retail" ), r.renamed() );
    assertTrue( record().path( "retail" ).isMissingNode() );
  }

  @Test
  public void aSecondRemovalKeepsTheFirstRemovedSet() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    start();
    decide( "retail", false );
    start( retail() );
    databaseFiles( "retail" );
    start();
    decide( "retail", false );
    assertTrue( dataFiles().containsAll( List.of( "retaildb.script.removed", "retaildb.script.removed-20261228-183005",
      "retaildb.properties.removed-20261228-183005", "retaildb.log.removed-20261228-183005" ) ) );
  }

  @Test
  public void aPackageNoLongerDeclaringItsDatabaseRetiresIt() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    SampleDatabases.Result r = start( pkg( "samples-retail", "2.0.0", null, null, false ) );
    assertEquals( List.of( "retail" ), r.renamed() );
    assertTrue( Files.exists( data.resolve( "retaildb.script.removed" ) ) );
  }

  @Test
  public void aRefusedPackageKeepsTheDatabaseItHad() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    // samples.json changed after the install: which database it means can't be trusted
    SampleDatabases.Pkg p = retail();
    Files.writeString( p.folder().resolve( "samples/samples.json" ), "{\"database\": {\"name\": \"saas\"}}" );
    SampleDatabases.Result r = start( p );
    assertTrue( r.started().isEmpty() );
    assertTrue( r.renamed().isEmpty() );
    assertEquals( List.of( "retail" ), List.copyOf( r.withheld() ) );
    assertTrue( Files.exists( data.resolve( "retaildb.script" ) ) );
    assertEquals( "samples-retail", record().path( "retail" ).path( "package" ).asText() );
  }

  @Test
  public void otherFilesAreLeftAlone() throws Exception {
    start( retail() );
    databaseFiles( "retail" );
    databaseFiles( "retailx" );
    Files.writeString( data.resolve( "retail.script" ), "a seed, not the database" );
    start();
    decide( "retail", false );
    assertTrue( dataFiles().containsAll( List.of( "retailxdb.script", "retail.script" ) ) );
  }

  @Test
  public void theServersOwnDatabasesAreNeverRenamed() throws Exception {
    // a record naming one (edited by hand, or damaged): its files stay, the entry is dropped
    databaseFiles( "hibernate" );
    Files.writeString( data.resolve( SampleDatabases.RECORD ),
      "{\"databases\": {\"hibernate\": {\"package\": \"samples-x\"}, \"../x\": {\"package\": \"samples-x\"}}}" );
    SampleDatabases.Result r = start();
    assertTrue( r.renamed().isEmpty() );
    assertTrue( Files.exists( data.resolve( "hibernatedb.script" ) ) );
    assertTrue( record().path( "hibernate" ).isMissingNode() );
  }

  @Test
  public void anUnreadableRecordRenamesNothing() throws Exception {
    databaseFiles( "retail" );
    Files.writeString( data.resolve( SampleDatabases.RECORD ), "{not json" );
    SampleDatabases.Result r = start();
    assertTrue( r.renamed().isEmpty() );
    assertTrue( Files.exists( data.resolve( "retaildb.script" ) ) );
  }

  @Test
  public void aSeedThatIsNotGzipLeavesNothing() throws Exception {
    Path script = seeds.resolve( "x.script" );
    try {
      SampleDatabases.unzip( "not gzip".getBytes( StandardCharsets.UTF_8 ), script );
      org.junit.Assert.fail( "not gzip" );
    } catch ( IOException expected ) {
      // refused
    }
    assertFalse( Files.exists( script ) );
    try {
      SampleDatabases.unzip( gzip( "x".repeat( 100 ) ), script, 99 );
      org.junit.Assert.fail( "too large" );
    } catch ( IOException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "unzips to more than" ) );
    }
    SampleDatabases.unzip( gzip( "x".repeat( 99 ) ), script, 99 );
    assertEquals( 99, Files.size( script ) );
    Files.delete( script );
    try ( Stream<Path> s = Files.list( seeds ) ) {
      assertEquals( 0, s.count() );                   // no temporary file left
    }
  }
}
