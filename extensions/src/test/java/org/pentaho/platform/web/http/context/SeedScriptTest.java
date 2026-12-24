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
package org.pentaho.platform.web.http.context;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * CWBA-726: a file-backed sample database keeps its rows across starts. Before, each start added the seed's rows to
 * every table without a key again.
 */
public class SeedScriptTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  /** The forms the bundled scripts use: native one-row INSERTs, multi-row INSERTs over lines, keys and none. */
  private static final String SEED = String.join( "\n",
    "SET DATABASE SQL SYNTAX ORA FALSE;",
    "CREATE USER \"pentaho_user\" PASSWORD 'password';",
    "SET SCHEMA PUBLIC;",
    "CREATE TABLE PUBLIC.ORDERFACT(ORDERNUMBER INTEGER,PRODUCTCODE VARCHAR(50),TOTALPRICE DECIMAL(18,2));",
    "CREATE TABLE PUBLIC.PRODUCTS(PRODUCTCODE VARCHAR(50) NOT NULL PRIMARY KEY,PRODUCTNAME VARCHAR(70));",
    "CREATE MEMORY TABLE IF NOT EXISTS PUBLIC.CUSTOMER_W_TER(CUSTOMERNUMBER INTEGER,CUSTOMERNAME VARCHAR(50));",
    "CREATE UNIQUE INDEX IF NOT EXISTS IDX_CUSTOMER_W_TER ON PUBLIC.CUSTOMER_W_TER(CUSTOMERNUMBER);",
    "-- a comment",
    "INSERT INTO PUBLIC.ORDERFACT VALUES(10100,'S18_1749',4080.00);",
    "INSERT INTO PUBLIC.ORDERFACT VALUES(10100,'S18_2248',2754.50);",
    "INSERT INTO ORDERFACT VALUES(10101,'S18_4409',1660.12);",
    "INSERT INTO PUBLIC.PRODUCTS VALUES('S18_1749','1917 Grand Touring Sedan');",
    "INSERT INTO PUBLIC.PRODUCTS VALUES('S18_2248','1911 Ford Town Car');",
    "INSERT INTO PUBLIC.CUSTOMER_W_TER(CUSTOMERNUMBER,CUSTOMERNAME) VALUES",
    "(103,'Atelier graphique'),",
    "(112,'Signal Gift Stores (USA)'),",
    "(114,'Australian Collectors, Co.');" );

  private Connection open( File dir ) throws Exception {
    return DriverManager.getConnection( "jdbc:hsqldb:file:" + new File( dir, "sampledatadb" ).getAbsolutePath(), "sa", "" );
  }

  /** One server start: open the file database, run the seed, shut it down (as the server's stop does). */
  private SeedScript.Result start( File dir, String seed ) throws Exception {
    try ( Connection c = open( dir ) ) {
      SeedScript.Result r = SeedScript.run( "sampledata", c, new StringReader( seed ) );
      try ( Statement s = c.createStatement() ) {
        s.execute( "SHUTDOWN" );
      }
      return r;
    }
  }

  private Map<String, Long> counts( File dir ) throws Exception {
    Map<String, Long> out = new LinkedHashMap<>();
    try ( Connection c = open( dir ); Statement s = c.createStatement() ) {
      for ( String t : new String[] { "ORDERFACT", "PRODUCTS", "CUSTOMER_W_TER" } ) {
        try ( ResultSet rs = s.executeQuery( "SELECT COUNT(*) FROM PUBLIC." + t ) ) {
          rs.next();
          out.put( t, rs.getLong( 1 ) );
        }
      }
      s.execute( "SHUTDOWN" );
    }
    return out;
  }

  private static Map<String, Long> seedCounts() {
    Map<String, Long> m = new LinkedHashMap<>();
    m.put( "ORDERFACT", 3L );
    m.put( "PRODUCTS", 2L );
    m.put( "CUSTOMER_W_TER", 3L );
    return m;
  }

  @Test
  public void twoStartsLeaveTheSeedsRowCounts() throws Exception {
    File dir = tmp.newFolder();
    SeedScript.Result first = start( dir, SEED );
    assertTrue( first.kept().isEmpty() );
    assertEquals( seedCounts(), counts( dir ) );

    SeedScript.Result second = start( dir, SEED );
    assertEquals( seedCounts(), counts( dir ) );
    assertEquals( 3, second.kept().size() );
    assertEquals( 6, second.skippedStatements() ); // 3 + 2 one-row INSERTs, 1 three-row INSERT
    assertTrue( second.grown().isEmpty() );
    assertNull( SeedScript.warning( "sampledata", second, "x" ) );

    start( dir, SEED );
    assertEquals( seedCounts(), counts( dir ) );
  }

  @Test
  public void changesUsersMadeSurviveAStart() throws Exception {
    File dir = tmp.newFolder();
    start( dir, SEED );
    try ( Connection c = open( dir ); Statement s = c.createStatement() ) {
      s.execute( "DELETE FROM PUBLIC.ORDERFACT WHERE ORDERNUMBER = 10101" );
      s.execute( "UPDATE PUBLIC.PRODUCTS SET PRODUCTNAME = 'Renamed' WHERE PRODUCTCODE = 'S18_2248'" );
      s.execute( "SHUTDOWN" );
    }
    start( dir, SEED );
    try ( Connection c = open( dir ); Statement s = c.createStatement() ) {
      try ( ResultSet rs = s.executeQuery( "SELECT COUNT(*) FROM PUBLIC.ORDERFACT" ) ) {
        rs.next();
        assertEquals( 2, rs.getLong( 1 ) );
      }
      try ( ResultSet rs = s.executeQuery( "SELECT PRODUCTNAME FROM PUBLIC.PRODUCTS WHERE PRODUCTCODE = 'S18_2248'" ) ) {
        rs.next();
        assertEquals( "Renamed", rs.getString( 1 ) );
      }
      s.execute( "SHUTDOWN" );
    }
  }

  @Test
  public void aTableNewInThisReleaseIsCreatedAndFilled() throws Exception {
    File dir = tmp.newFolder();
    start( dir, SEED );
    String next = SEED + "\nCREATE TABLE PUBLIC.TRIAL_BALANCE(ACCOUNT_NUM INTEGER,AMOUNT DECIMAL(18,2));\n"
      + "INSERT INTO PUBLIC.TRIAL_BALANCE VALUES(1000,12.50);\nINSERT INTO PUBLIC.TRIAL_BALANCE VALUES(1001,7.25);";
    SeedScript.Result r = start( dir, next );
    assertTrue( !r.kept().contains( "PUBLIC.TRIAL_BALANCE" ) );
    try ( Connection c = open( dir ); Statement s = c.createStatement();
          ResultSet rs = s.executeQuery( "SELECT COUNT(*) FROM PUBLIC.TRIAL_BALANCE" ) ) {
      rs.next();
      assertEquals( 2, rs.getLong( 1 ) );
      s.execute( "SHUTDOWN" );
    }
    assertEquals( seedCounts(), counts( dir ) );
  }

  @Test
  public void aServerDoubledByAnEarlierVersionIsReportedNotChanged() throws Exception {
    File dir = tmp.newFolder();
    start( dir, SEED );
    // what earlier versions did on each start: the rows again; keyed tables refused them
    try ( Connection c = open( dir ); Statement s = c.createStatement() ) {
      s.execute( "INSERT INTO PUBLIC.ORDERFACT SELECT * FROM PUBLIC.ORDERFACT" );
      s.execute( "INSERT INTO PUBLIC.ORDERFACT SELECT * FROM PUBLIC.ORDERFACT" );
      s.execute( "SHUTDOWN" );
    }
    SeedScript.Result r = start( dir, SEED );
    assertEquals( 1, r.grown().size() );
    assertEquals( 12, r.grown().get( "PUBLIC.ORDERFACT" )[ 0 ] );
    assertEquals( 3, r.grown().get( "PUBLIC.ORDERFACT" )[ 1 ] );
    String warning = SeedScript.warning( "sampledata", r, "/srv/tomcat/bin/data/hsqldb/sampledatadb" );
    assertNotNull( warning );
    assertTrue( warning, warning.contains( "PUBLIC.ORDERFACT has 12 rows, its sample data 3 (4 times)" ) );
    assertTrue( warning, warning.contains( "/srv/tomcat/bin/data/hsqldb/sampledatadb.*" ) );
    assertTrue( warning, warning.contains( "Nothing was deleted" ) );
    String server = SeedScript.warning( "quartz", r, "/srv/tomcat/bin/data/hsqldb/quartzdb" );
    assertTrue( server, server.contains( "Don't delete this database" ) && !server.contains( "quartzdb" ) );
    Map<String, Long> after = seedCounts();
    after.put( "ORDERFACT", 12L );
    assertEquals( after, counts( dir ) ); // reported, never deleted
  }

  @Test
  public void countsTheRowsOfAnInsert() {
    assertEquals( 1, SeedScript.rows( "INSERT INTO T VALUES(1,'a (b)')" ) );
    assertEquals( 3, SeedScript.rows( "INSERT INTO T(A,B) VALUES\n(1,'it''s'),\n(2,'(x'),\n(3,TIMESTAMP '2003-01-06 00:00:00')" ) );
    assertEquals( 1, SeedScript.rows( "INSERT INTO T SELECT * FROM U" ) );
  }

  /** A bundled sample database, as shipped (retail, CWBA-525): every table keeps its count over two starts. */
  @Test
  public void theBundledSampleDataKeepsItsCounts() throws Exception {
    Path seed = Paths.get( "../assemblies/pentaho-data/src/main/resources/data/hsqldb/retail.script" );
    org.junit.Assume.assumeTrue( "sample data script not in this checkout", Files.exists( seed ) );
    String script = new String( Files.readAllBytes( seed ), StandardCharsets.UTF_8 );
    File dir = tmp.newFolder();
    SeedScript.Result first = start( dir, script );
    SeedScript.Result second = start( dir, script );
    assertTrue( second.grown().isEmpty() );
    assertTrue( first.scriptRows().containsKey( "PUBLIC.ORDER_LINE" ) );
    try ( Connection c = open( dir ); Statement s = c.createStatement() ) {
      for ( Map.Entry<String, Long> t : first.scriptRows().entrySet() ) {
        try ( ResultSet rs = s.executeQuery( "SELECT COUNT(*) FROM " + t.getKey() ) ) {
          rs.next();
          assertEquals( t.getKey(), t.getValue().longValue(), rs.getLong( 1 ) );
        }
      }
      s.execute( "SHUTDOWN" );
    }
  }
}
