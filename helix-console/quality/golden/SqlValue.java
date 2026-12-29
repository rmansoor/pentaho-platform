/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * CWBA-51: one number from the sample data, to check a report's figures against SQL (sql.golden.ts).
 *
 *   java -cp "<server>/tomcat/lib/hsqldb-*.jar" SqlValue.java <port> <database> "<select …>"
 *
 * Prints the first column of the first row. The sample databases are the server's own HSQLDB ones, read-only here.
 */
public class SqlValue {
  public static void main( String[] args ) throws Exception {
    if ( args.length != 3 ) {
      System.err.println( "usage: SqlValue <port> <database> <query>" );
      System.exit( 2 );
    }
    String url = "jdbc:hsqldb:hsql://localhost:" + args[ 0 ] + "/" + args[ 1 ];
    try ( Connection c = DriverManager.getConnection( url, "pentaho_user", "password" );
          Statement s = c.createStatement();
          ResultSet r = s.executeQuery( args[ 2 ] ) ) {
      c.setReadOnly( true );
      if ( !r.next() ) {
        System.err.println( "no rows" );
        System.exit( 1 );
      }
      System.out.println( r.getString( 1 ) );
    }
  }
}
