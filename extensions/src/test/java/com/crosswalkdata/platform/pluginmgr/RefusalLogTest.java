/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.platform.pluginmgr;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.Refusal;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-1223: refused packages are logged and listed until cleared. */
public class RefusalLogTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final List<Refusal> TOO_NEW =
    List.of( new Refusal( Refusal.Reason.HELIX_VERSION, "needs Helix >=9.0.0" ) );

  private Path zip( String name, String manifest ) throws IOException {
    Path p = tmp.getRoot().toPath().resolve( name );
    try ( OutputStream out = Files.newOutputStream( p ); ZipOutputStream zip = new ZipOutputStream( out ) ) {
      zip.putNextEntry( new ZipEntry( "helix-plugin.json" ) );
      zip.write( manifest.getBytes( StandardCharsets.UTF_8 ) );
      zip.closeEntry();
    }
    return p;
  }

  private static Clock at( int second ) {
    return Clock.fixed( Instant.parse( "2026-12-28T12:00:00Z" ).plusSeconds( second ), ZoneOffset.UTC );
  }

  @Test
  public void theManifestNamesThePackageWhenItLooksRight() throws Exception {
    assertArrayEquals( new String[] { "connector-duckdb", "2.0.0" },
      RefusalLog.idAndVersion( zip( "a.hpk", "{\"id\":\"connector-duckdb\",\"version\":\"2.0.0\"}" ) ) );
    // anything that isn't a plugin id or a version is not written to the log
    assertArrayEquals( new String[] { null, null },
      RefusalLog.idAndVersion( zip( "b.hpk", "{\"id\":\"../../etc x\",\"version\":\"1 0\\n\"}" ) ) );
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( zip( "c.hpk", "not json" ) ) );
    Path notZip = tmp.newFile( "d.hpk" ).toPath();
    Files.writeString( notZip, "not a zip" );
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( notZip ) );
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( null ) );
  }

  @Test
  public void aManifestLargerThanTheLimitIsNotRead() throws Exception {
    String big = "{\"id\":\"big\",\"version\":\"1.0.0\",\"pad\":\"" + "x".repeat( RefusalLog.MANIFEST_LIMIT ) + "\"}";
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( zip( "big.hpk", big ) ) );
  }

  @Test
  public void theListKeepsTheNewestTwentyUntilItIsCleared() throws Exception {
    Path state = tmp.getRoot().toPath().resolve( ".plugin-manager/state.json" );
    Files.createDirectories( state.getParent() );
    assertTrue( RefusalLog.recent( state ).isEmpty() );
    assertFalse( "nothing to clear", RefusalLog.clear( state, "admin", at( 0 ) ) );

    for ( int i = 0; i < RefusalLog.RECENT + 5; i++ ) {
      RefusalLog.refused( "install", null, "p" + i + ".hpk", "admin", TOO_NEW, state, at( i ) );
    }
    List<RefusalLog.Refused> recent = RefusalLog.recent( state );
    assertEquals( RefusalLog.RECENT, recent.size() );
    RefusalLog.Refused newest = recent.get( 0 );
    assertEquals( "p24.hpk", newest.id() );
    assertEquals( "HELIX_VERSION", newest.reasons() );
    assertEquals( "needs Helix >=9.0.0", newest.message() );
    assertEquals( "install", newest.what() );

    assertTrue( RefusalLog.clear( state, "admin", at( 100 ) ) );
    assertTrue( RefusalLog.recent( state ).isEmpty() );
    RefusalLog.refused( "check", null, "after.hpk", "admin", TOO_NEW, state, at( 101 ) );
    assertEquals( "only what came after the clearing", 1, RefusalLog.recent( state ).size() );
  }

  @Test
  public void reasonCodesAndMessagesForTheLogLine() {
    List<Refusal> two = List.of( new Refusal( Refusal.Reason.UNSIGNED, "not signed" ),
      new Refusal( Refusal.Reason.HELIX_VERSION, "too new" ), new Refusal( Refusal.Reason.UNSIGNED, "again" ) );
    assertEquals( "UNSIGNED,HELIX_VERSION", RefusalLog.codes( two ) );
    assertEquals( "not signed; too new; again", RefusalLog.why( two ) );
    assertEquals( "-", RefusalLog.codes( List.of() ) );
  }
}
