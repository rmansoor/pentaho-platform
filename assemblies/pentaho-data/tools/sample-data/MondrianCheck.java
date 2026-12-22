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


/*
 * Checks a sample Mondrian schema against its seed script (CWBA-525): loads the script into an in-memory HSQLDB, then
 * runs every measure of every cube against every level of every dimension of that cube, and fails on an error or on a
 * query with no rows. Run against a Pentaho server's own jars (README.md):
 *
 *   W=<pentaho-server>/tomcat/webapps/pentaho/WEB-INF
 *   javac -d /tmp/mc -cp "$W/lib/*:<sqltool.jar>" MondrianCheck.java
 *   java -cp "$W/classes:$W/lib/*:<hsqldb.jar>:<sqltool.jar>:/tmp/mc" MondrianCheck retail.script Retail.mondrian.xml \
 *     "Orders/Avg Delivery Days/Store"
 *
 * Each further argument, Cube/Measure/Dimension, is a pair that is empty by design (store orders have no delivery time).
 */

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;

import org.hsqldb.cmdline.SqlFile;
import org.olap4j.CellSet;
import org.olap4j.OlapConnection;
import org.olap4j.metadata.Cube;
import org.olap4j.metadata.Dimension;
import org.olap4j.metadata.Hierarchy;
import org.olap4j.metadata.Level;
import org.olap4j.metadata.Measure;
import org.olap4j.metadata.Member;

public class MondrianCheck {

  public static void main( String[] args ) throws Exception {
    if ( args.length < 2 ) {
      System.err.println( "usage: MondrianCheck <seed .script> <Mondrian schema .xml> [Cube/Measure/Dimension empty by design]..." );
      System.exit( 2 );
    }
    String url = "jdbc:hsqldb:mem:check" + System.nanoTime();
    try ( Connection db = DriverManager.getConnection( url, "SA", "" ) ) {
      SqlFile script = new SqlFile( new File( args[ 0 ] ) );
      script.setConnection( db );
      script.setContinueOnError( false );
      script.execute();

      Class.forName( "mondrian.olap4j.MondrianOlap4jDriver" );
      String olap = "jdbc:mondrian:Jdbc=" + url + ";JdbcUser=SA;JdbcPassword=;Catalog=file:"
        + new File( args[ 1 ] ).getAbsolutePath();
      List<String> emptyByDesign = List.of( args ).subList( 2, args.length );
      int queries = 0;
      List<String> failures = new ArrayList<>();
      try ( OlapConnection c = DriverManager.getConnection( olap ).unwrap( OlapConnection.class ) ) {
        for ( Cube cube : c.getOlapSchema().getCubes() ) {
          List<String> measures = new ArrayList<>();
          for ( Measure m : cube.getMeasures() ) {
            if ( m.isVisible() ) {
              measures.add( m.getUniqueName() );
            }
          }
          for ( Dimension d : cube.getDimensions() ) {
            if ( d.getDimensionType() == Dimension.Type.MEASURE ) {
              continue;
            }
            for ( Hierarchy h : d.getHierarchies() ) {
              for ( Level l : h.getLevels() ) {
                if ( l.getLevelType() == Level.Type.ALL ) {
                  continue;
                }
                for ( String m : measures ) {
                  String mdx = "SELECT {" + m + "} ON COLUMNS, NON EMPTY " + l.getUniqueName() + ".Members ON ROWS FROM ["
                    + cube.getName() + "]";
                  queries++;
                  try {
                    CellSet cs = c.createStatement().executeOlapQuery( mdx );
                    int rows = cs.getAxes().get( 1 ).getPositionCount();
                    if ( rows == 0 && !emptyByDesign.contains( cube.getName() + "/" + m.substring( 12, m.length() - 1 ) + "/"
                      + d.getName() ) ) {
                      failures.add( "no rows: " + mdx );
                    }
                  } catch ( Exception e ) {
                    failures.add( e.getMessage() + ": " + mdx );
                  }
                }
              }
            }
          }
          System.out.println( cube.getName() + ": " + measures.size() + " measures" );
        }
      }
      failures.forEach( f -> System.out.println( "FAIL " + f ) );
      System.out.println( queries + " queries, " + failures.size() + " failed" );
      System.exit( failures.isEmpty() ? 0 : 1 );
    }
  }
}
