/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/


package org.pentaho.platform.web.servlet;

import mondrian.xmla.Enumeration;
import mondrian.xmla.XmlaException;
import mondrian.xmla.XmlaHandler;
import mondrian.xmla.XmlaUtil;
import mondrian.xmla.impl.DefaultXmlaRequest;
import mondrian.xmla.impl.DefaultXmlaResponse;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.olap4j.OlapConnection;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Mondrian's own XMLA handling over an in-memory cube. Of 2003's sales in NA, USA has 700 and Canada 40. */
public class DetailRowsXmlaHandlerTest {
  private static final String DB = "jdbc:hsqldb:mem:xmladetails";
  private static final String CELL = "SELECT {[Measures].[Amount]} ON COLUMNS FROM [Sales] WHERE ([Markets].[NA])";
  private static Connection db;

  @BeforeClass
  public static void start() throws Exception {
    Class.forName( "org.hsqldb.jdbcDriver" );
    Class.forName( "mondrian.olap4j.MondrianOlap4jDriver" );
    db = DriverManager.getConnection( DB, "sa", "" );
    try ( Statement s = db.createStatement() ) {
      for ( String sql : new String[] { "create table M (MID int, T varchar(20), C varchar(20))", "create table P (PID int, L varchar(20))",
        "create table Y (Y int)", "create table E (EID int, BOSS int, N varchar(20))", "create table EC (EID int, BOSS int)",
        "create table G (MID int, L varchar(20), S varchar(20), C varchar(20))", "create table F (MID int, PID int, Y int, EID int, AMT double)",
        "insert into M values (1,'EMEA','France')", "insert into M values (2,'EMEA','Spain')", "insert into M values (3,'EMEA','Italy')",
        "insert into M values (4,'NA','USA')", "insert into M values (5,'NA','Canada')", "insert into P values (1,'Cars')",
        "insert into Y values (2003)", "insert into Y values (2004)", "insert into E values (1,0,'Ann')", "insert into E values (2,1,'Bob')",
        "insert into EC values (1,1)", "insert into EC values (2,2)", "insert into EC values (2,1)", "insert into G values (1,'US','CA','LA')",
        "insert into G values (2,'US','CA','SF')", "insert into G values (3,'US','WA','Seattle')", "insert into G values (4,'Vatican','','Vatican')",
        "insert into G values (5,'Israel','','Haifa')", "insert into F values (1,1,2003,1,100)", "insert into F values (2,1,2003,1,80)",
        "insert into F values (4,1,2003,2,700)", "insert into F values (5,1,2003,2,40)" } ) {
        s.execute( sql );
      }
    }
  }

  @AfterClass
  public static void stop() throws Exception {
    db.close();
  }

  @Test
  public void rowsAreListedForWhoSeesEverything() throws Exception {
    String rows = ask( null, "DRILLTHROUGH " + CELL );
    assertTrue( rows, rows.contains( "Canada" ) && rows.contains( "USA" ) );
  }

  @Test
  public void rowsAreRefusedForAnyOtherRole() {
    for ( String role : new String[] { "Partial", "Full", "Hidden", "Except", "Top", "UsaOnly", "UsaOnly,CanadaOnly", "Both", "Two", "Year04", "Team", "City", "NoProduct" } ) {
      for ( String mdx : new String[] { "DRILLTHROUGH " + CELL, "drillthrough maxrows 5 " + CELL, "/* x */ Drillthrough " + CELL, "-- x\nDRILLTHROUGH " + CELL,
        "DRILLTHROUGH " + CELL + " RETURN [Markets].[Country], [Measures].[Amount]" } ) {
        XmlaException e = assertThrows( role + ": " + mdx, XmlaException.class, () -> ask( role, mdx ) );
        assertEquals( role + ": " + mdx, "00HSBF01", e.getCode() );
      }
    }
  }

  @Test
  public void cellsAreStillAnswered() throws Exception {
    assertTrue( ask( null, CELL ).contains( "740" ) );
    String limited = ask( "Partial", CELL );
    assertTrue( limited, limited.contains( "700" ) );
    assertFalse( limited, limited.contains( "740" ) );
  }

  @Test
  public void aCatalogThatCantBeOpenedGivesItsOwnError() {
    XmlaHandler handler = new DetailRowsXmlaHandler( new Connections( null ) {
      @Override
      public OlapConnection getConnection( String database, String catalog, String roles, Properties props ) throws SQLException {
        throw new SQLException( "no such catalog" );
      }
    } );
    XmlaException e = assertThrows( XmlaException.class, () -> handler.process( request( "DRILLTHROUGH " + CELL ), null ) );
    assertFalse( "00HSBF01".equals( e.getCode() ) );
  }

  private static String ask( String role, String mdx ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new DetailRowsXmlaHandler( new Connections( role ) ).process( request( mdx ), new DefaultXmlaResponse( out, "UTF-8", Enumeration.ResponseMimeType.SOAP ) );
    return out.toString( "UTF-8" );
  }

  private static DefaultXmlaRequest request( String mdx ) {
    String xml = "<Execute xmlns='urn:schemas-microsoft-com:xml-analysis'><Command><Statement>" + mdx + "</Statement></Command><Properties><PropertyList>"
      + "<Catalog>Roles</Catalog><DataSourceInfo>x</DataSourceInfo><Format>" + ( DetailRowsXmlaHandler.asksForRows( mdx ) ? "Tabular" : "Multidimensional" )
      + "</Format><AxisFormat>TupleFormat</AxisFormat></PropertyList></Properties></Execute>";
    return new DefaultXmlaRequest( XmlaUtil.stream2Element( new ByteArrayInputStream( xml.getBytes( StandardCharsets.UTF_8 ) ) ), null, null, null, null );
  }

  private static class Connections implements XmlaHandler.ConnectionFactory {
    private final String role;

    Connections( String role ) {
      this.role = role;
    }

    @Override
    public OlapConnection getConnection( String database, String catalog, String roles, Properties props ) throws SQLException {
      return DriverManager.getConnection( "jdbc:mondrian:Jdbc=" + DB + ";JdbcUser=sa;JdbcPassword=;Catalog="
        + new File( "src/test/resources/xmla-details/cube.xml" ).toURI() + ";" + ( role == null ? "" : "Role='" + role + "';" ) ).unwrap( OlapConnection.class );
    }

    @Override
    public Map<String, Object> getPreConfiguredDiscoverDatasourcesResponse() {
      return null;
    }
  }
}
