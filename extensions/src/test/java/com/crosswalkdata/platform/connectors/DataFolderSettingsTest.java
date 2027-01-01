/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.connectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.connector.spi.DataFolders;

/** CWBA-1371: the data folders chosen in Administration: kept, given to connectors, and checked when chosen. */
public class DataFolderSettingsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private Path root;
  private Path system;
  private Path home;
  private Map<String, Path> serverFolders;

  @Before
  public void setUp() throws Exception {
    root = tmp.getRoot().toPath().toRealPath();
    Path server = Files.createDirectories( root.resolve( "opt/pentaho-server" ) );
    system = Files.createDirectories( server.resolve( "pentaho-solutions/system" ) );
    Files.createDirectories( server.resolve( "data/hsqldb" ) );
    Files.createDirectories( server.resolve( "tomcat" ) );
    Path java = Files.createDirectories( root.resolve( "jdk" ) );
    home = Files.createDirectories( root.resolve( "home/pentaho" ) );
    serverFolders = new LinkedHashMap<>( DataFolderSettings.serverFolders( system ) );
    serverFolders.remove( "tomcat (catalina.base)" );
    serverFolders.remove( "tomcat (catalina.home)" );
    serverFolders.put( "Java", java );
  }

  @After
  public void reset() {
    DataFolders.use( null );
  }

  private DataFolderSettings settings() {
    return new DataFolderSettings( system, serverFolders, home );
  }

  private void refused( String code, String folder ) {
    try {
      settings().set( "duckdb", folder );
      fail( folder + " was taken" );
    } catch ( DataFolderSettings.Refused e ) {
      assertEquals( folder + ": " + e.getMessage(), code, e.code() );
    } catch ( Exception e ) {
      throw new AssertionError( e );
    }
  }

  @Test
  public void aChoiceIsKeptAndReadBackAndCleared() throws Exception {
    Path big = Files.createDirectories( root.resolve( "srv/big-disk/duck" ) );
    DataFolderSettings s = settings();
    assertEquals( Optional.empty(), s.set( "duckdb", big.toString() ) );
    assertEquals( Optional.of( big ), s.chosen( "duckdb" ) );
    Properties saved = new Properties();
    try ( var in = Files.newInputStream( system.resolve( DataFolderSettings.FILE ) ) ) {
      saved.load( in );
    }
    assertEquals( big.toString(), saved.getProperty( "duckdb" ) );
    assertEquals( Optional.of( big ), settings().chosen( "duckdb" ) );
    assertEquals( Optional.of( big ), s.clear( "duckdb" ) );
    assertEquals( Optional.empty(), settings().chosen( "duckdb" ) );
    try ( var files = Files.list( system ) ) {
      assertEquals( "no temporary file is left", 1, files.count() );
    }
  }

  @Test
  public void startGivesTheChoicesToConnectors() throws Exception {
    Path big = Files.createDirectories( root.resolve( "srv/sqlite" ) );
    settings().set( "sqlite", big.toString() );
    DataFolderSettings.start( system );
    assertEquals( Optional.of( big ), DataFolders.chosen( "sqlite" ) );
    assertEquals( Optional.empty(), DataFolders.chosen( "duckdb" ) );
    DataFolderSettings.current().orElseThrow().clear( "sqlite" );
    assertEquals( Optional.empty(), DataFolders.chosen( "sqlite" ) );
  }

  @Test
  public void notAFullPathToAnExistingFolder() throws Exception {
    refused( "EMPTY", " " );
    refused( "NOT_ABSOLUTE", "srv/duck" );
    refused( "MISSING", root.resolve( "nowhere" ).toString() );
    Path file = Files.writeString( root.resolve( "a-file" ), "x" );
    refused( "NOT_A_FOLDER", file.toString() );
    Path target = Files.createDirectories( root.resolve( "srv/target" ) );
    Path link = Files.createSymbolicLink( root.resolve( "srv/link" ), target );
    refused( "LINK", link.toString() );
  }

  @Test
  public void notTheServersOwnFoldersNorAboveOrInsideThem() throws Exception {
    Path server = root.resolve( "opt/pentaho-server" );
    for ( Path p : new Path[] {
      server.resolve( "pentaho-solutions" ), system, Files.createDirectories( system.resolve( "jackrabbit/oak" ) ),
      server.resolve( "data" ), server.resolve( "data/hsqldb" ), server.resolve( "tomcat" ),
      Files.createDirectories( server.resolve( "tomcat/webapps" ) ), root.resolve( "jdk" ),
      server, root.resolve( "opt" ), root } ) {
      refused( "SERVER_FOLDER", p.toString() );
    }
    refused( "SERVER_FOLDER", "/" );
    // through a link inside an allowed folder, the real path counts
    Path srv = Files.createDirectories( root.resolve( "srv" ) );
    Files.createSymbolicLink( srv.resolve( "sneaky" ), server.resolve( "data" ) );
    refused( "SERVER_FOLDER", srv.resolve( "sneaky/hsqldb" ).toString() );
  }

  @Test
  public void notTheHomeFolderItselfButInsideItIsFine() throws Exception {
    refused( "SERVER_FOLDER", home.toString() );
    refused( "SERVER_FOLDER", home.getParent().toString() );
    Path inside = Files.createDirectories( home.resolve( "duck-data" ) );
    assertEquals( Optional.empty(), settings().set( "duckdb", inside.toString() ) );
  }

  @Test
  public void aFolderTheServerCantWriteIsRefused() throws Exception {
    Path ro = Files.createDirectories( root.resolve( "srv/read-only" ) );
    Files.setPosixFilePermissions( ro, PosixFilePermissions.fromString( "r-xr-xr-x" ) );
    try {
      refused( "NOT_WRITABLE", ro.toString() );
    } finally {
      Files.setPosixFilePermissions( ro, PosixFilePermissions.fromString( "rwxr-xr-x" ) );
    }
    try ( var files = Files.list( ro ) ) {
      assertFalse( files.findAny().isPresent() );
    }
  }

  @Test
  public void aStoreWithOddLinesKeepsTheGoodOnes() throws Exception {
    Path big = Files.createDirectories( root.resolve( "srv/ok" ) );
    Files.writeString( system.resolve( DataFolderSettings.FILE ), "duckdb=" + big + "\nsqlite=relative/path\nBAD ID=/x\n" );
    DataFolderSettings s = settings();
    assertEquals( Optional.of( big ), s.chosen( "duckdb" ) );
    assertEquals( Optional.empty(), s.chosen( "sqlite" ) );
    assertTrue( s.all().size() == 1 );
  }
}
