/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;

/** CWBA-1429: a version of a repository file is read once, and read again once it changed. */
public class PieceHashesTest {

  private static RepositoryFile file( String id, String version, long modified, long size ) {
    return new RepositoryFile.Builder( id, "Sales.prpt" ).path( "/public/Retail/Reports/Sales.prpt" ).versionId( version )
      .lastModificationDate( new Date( modified ) ).fileSize( size ).build();
  }

  private static PieceHashes.Content bytes( String text ) {
    return () -> new ByteArrayInputStream( text.getBytes( StandardCharsets.UTF_8 ) );
  }

  @Test
  public void aKnownVersionIsNotReadAgain() throws Exception {
    PieceHashes hashes = new PieceHashes();
    String first = hashes.sha256( file( "1", "1.0", 1000, 3 ), bytes( "abc" ) );
    // same version: the content isn't opened, even if it would now say something else
    assertEquals( first, hashes.sha256( file( "1", "1.0", 1000, 3 ), () -> {
      throw new AssertionError( "read again" );
    } ) );
    assertEquals( 1, hashes.reads() );
    assertEquals( SamplePackages.sha256( "abc".getBytes( StandardCharsets.UTF_8 ) ), first );
  }

  @Test
  public void aChangedFileIsReadAgain() throws Exception {
    PieceHashes hashes = new PieceHashes();
    hashes.sha256( file( "1", "1.0", 1000, 3 ), bytes( "abc" ) );
    assertEquals( SamplePackages.sha256( "abd".getBytes( StandardCharsets.UTF_8 ) ),
      hashes.sha256( file( "1", "1.0", 2000, 3 ), bytes( "abd" ) ) );         // saved again: a new last-modified time
    hashes.sha256( file( "1", "1.1", 2000, 3 ), bytes( "abe" ) );             // a new version
    hashes.sha256( file( "1", "1.1", 2000, 4 ), bytes( "abcd" ) );            // another size
    hashes.sha256( file( "2", "1.1", 2000, 4 ), bytes( "abcd" ) );            // another file
    assertEquals( 5, hashes.reads() );
  }

  @Test
  public void aFileWithoutIdOrDateIsNeverCached() throws Exception {
    PieceHashes hashes = new PieceHashes();
    RepositoryFile noDate = new RepositoryFile.Builder( "1", "x.prpt" ).build();
    hashes.sha256( noDate, bytes( "abc" ) );
    hashes.sha256( noDate, bytes( "abc" ) );
    assertEquals( 2, hashes.reads() );
    assertNull( PieceHashes.key( noDate ) );
    assertNull( PieceHashes.key( null ) );
  }

  @Test
  public void noContentIsNoHash() throws Exception {
    assertNull( new PieceHashes().sha256( file( "1", "1.0", 1000, 0 ), () -> null ) );
  }

  @Test
  public void theOldestEntriesGoPastTheLimit() throws Exception {
    PieceHashes hashes = new PieceHashes();
    for ( int i = 0; i <= PieceHashes.MAX; i++ ) {
      hashes.sha256( file( "f" + i, "1.0", 1000, 1 ), bytes( "x" ) );
    }
    hashes.sha256( file( "f" + PieceHashes.MAX, "1.0", 1000, 1 ), bytes( "x" ) );   // the newest: still known
    assertEquals( PieceHashes.MAX + 1, hashes.reads() );
    hashes.sha256( file( "f0", "1.0", 1000, 1 ), bytes( "x" ) );                     // the oldest: gone
    assertEquals( PieceHashes.MAX + 2, hashes.reads() );
  }
}
