/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.connectors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CWBA-1370: uploads into a connection's files folder stay inside it, are data files only, and are size-limited. */
public class ConnectionFilesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private Path folder;
  private Path outside;
  private ConnectionFiles files;

  @Before
  public void setUp() throws Exception {
    folder = tmp.newFolder( "duck", "sales", "files" ).toPath().toRealPath();
    outside = tmp.newFolder( "outside" ).toPath().toRealPath();
    files = new ConnectionFiles( folder );
  }

  private static InputStream text( String s ) {
    return new ByteArrayInputStream( s.getBytes( UTF_8 ) );
  }

  private static void refused( int status, String code, Action a ) throws IOException {
    try {
      a.run();
      fail( "not refused" );
    } catch ( ConnectionFiles.Refused e ) {
      assertEquals( e.getMessage(), code, e.code() );
      assertEquals( status, e.status() );
    }
  }

  private interface Action {
    void run() throws IOException;
  }

  private List<String> onDisk() throws IOException {
    try ( Stream<Path> s = Files.walk( folder.getParent().getParent() ) ) {
      return s.filter( Files::isRegularFile ).map( p -> folder.getParent().getParent().relativize( p ).toString() )
        .sorted().toList();
    }
  }

  @Test
  public void uploadListReplaceAndDelete() throws Exception {
    ConnectionFiles.Entry e = files.write( "orders.csv", text( "id\n1\n" ), 1000, false );
    assertEquals( "orders.csv", e.path() );
    assertEquals( 5, e.size() );
    files.write( "2026/q4/items.parquet", text( "PAR1" ), 1000, false );
    assertEquals( List.of( "2026/q4/items.parquet", "orders.csv" ),
      files.list().files().stream().map( ConnectionFiles.Entry::path ).toList() );

    refused( 409, "EXISTS", () -> files.write( "orders.csv", text( "id\n2\n" ), 1000, false ) );
    assertEquals( "id\n1\n", Files.readString( folder.resolve( "orders.csv" ) ) );
    files.write( "orders.csv", text( "id\n2\n3\n" ), 1000, true );
    assertEquals( "id\n2\n3\n", Files.readString( folder.resolve( "orders.csv" ) ) );

    assertEquals( 7, files.delete( "orders.csv" ) );
    assertFalse( Files.exists( folder.resolve( "orders.csv" ) ) );
    refused( 404, "NOT_FOUND", () -> files.delete( "orders.csv" ) );
    refused( 404, "NOT_FOUND", () -> files.delete( "nowhere/orders.csv" ) );
    assertEquals( List.of( "sales/files/2026/q4/items.parquet" ), onDisk() );
  }

  @Test
  public void namesThatLeaveTheFolderOrAreOddAreRefused() throws Exception {
    refused( 400, "BAD_NAME", () -> files.write( "../orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( "a/../../orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( "/etc/orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( outside + "/orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( "a\\..\\orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( "C:/orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( "a//orders.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( ".hidden.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.write( "orders\n.csv", text( "x" ), 1000, false ) );
    refused( 400, "BAD_NAME", () -> files.delete( "../files/orders.csv" ) );
    assertEquals( List.of(), onDisk() );
  }

  @Test
  public void onlyDataFileTypes() throws Exception {
    for ( String name : List.of( "run.sh", "orders.duckdb", "orders", "orders.csv.exe", "x.CSVX" ) ) {
      refused( 415, "FILE_TYPE", () -> files.write( name, text( "x" ), 1000, false ) );
    }
    for ( String name : List.of( "a.csv", "b.PARQUET", "c.json", "d.jsonl", "e.ndjson" ) ) {
      files.write( name, text( "x" ), 1000, false );
    }
    assertEquals( 5, files.list().files().size() );
  }

  @Test
  public void anUploadOverTheLimitStopsAndLeavesNothing() throws Exception {
    refused( 413, "TOO_LARGE", () -> files.write( "big.csv", new ByteArrayInputStream( new byte[ 200_000 ] ), 100_000,
      false ) );
    files.write( "big.csv", text( "small" ), 100_000, false );
    refused( 413, "TOO_LARGE", () -> files.write( "big.csv", new ByteArrayInputStream( new byte[ 100_001 ] ), 100_000,
      true ) );
    assertEquals( "small", Files.readString( folder.resolve( "big.csv" ) ) );
    assertEquals( List.of( "sales/files/big.csv" ), onDisk() );
  }

  @Test
  public void linksOutAreNeitherFollowedNorReplaced() throws Exception {
    Files.writeString( outside.resolve( "secret.csv" ), "keep" );
    Files.createSymbolicLink( folder.resolve( "out" ), outside );
    Files.createSymbolicLink( folder.resolve( "link.csv" ), outside.resolve( "secret.csv" ) );

    refused( 400, "OUTSIDE", () -> files.write( "out/new.csv", text( "x" ), 1000, false ) );
    refused( 400, "OUTSIDE", () -> files.write( "out/deeper/new.csv", text( "x" ), 1000, false ) );
    refused( 400, "OUTSIDE", () -> files.delete( "out/secret.csv" ) );
    refused( 409, "NOT_A_FILE", () -> files.write( "link.csv", text( "x" ), 1000, true ) );
    refused( 409, "NOT_A_FILE", () -> files.delete( "link.csv" ) );
    assertEquals( "keep", Files.readString( outside.resolve( "secret.csv" ) ) );
    assertFalse( Files.exists( outside.resolve( "new.csv" ) ) );
    assertFalse( Files.exists( outside.resolve( "deeper" ) ) );
    assertEquals( List.of(), files.list().files() );
  }

  @Test
  public void aFolderIsNotAFile() throws Exception {
    Files.createDirectories( folder.resolve( "dir.csv" ) );
    refused( 409, "NOT_A_FILE", () -> files.write( "dir.csv", text( "x" ), 1000, true ) );
    refused( 409, "NOT_A_FILE", () -> files.delete( "dir.csv" ) );
    assertTrue( Files.isDirectory( folder.resolve( "dir.csv" ) ) );
  }

  @Test
  public void otherFilesInTheFolderAreNotListed() throws Exception {
    Files.writeString( folder.resolve( ".upload-123.part" ), "half" );
    Files.writeString( folder.resolve( "notes.txt" ), "x" );
    files.write( "a.csv", text( "x" ), 1000, false );
    assertEquals( List.of( "a.csv" ), files.list().files().stream().map( ConnectionFiles.Entry::path ).toList() );
  }
}
