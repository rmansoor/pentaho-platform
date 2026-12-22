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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs a bundled database's seed script (CWBA-726).
 *
 * <p>The bundled databases are file-backed, so what users change in them survives a restart, and their seed scripts
 * run on every start so that tables new in this release are created and filled. A table that existed before the run
 * keeps its rows: the script's rows for it are not inserted again. Before CWBA-726 they were, and every table without
 * a primary key (Steel Wheels' ORDERFACT, for one) gained a full copy of its rows on each start.</p>
 *
 * <p>{@link Result#grown()} names the tables, without a primary key or unique index, that hold more rows than the
 * script gives them: a server that ran an earlier version has the copies still. They are reported, never deleted.</p>
 */
public final class SeedScript {

  private static final Log logger = LogFactory.getLog( SeedScript.class );

  private static final String NAME = "(\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_$]*)"; //$NON-NLS-1$
  private static final Pattern INSERT =
    Pattern.compile( "(?is)^\\s*INSERT\\s+INTO\\s+" + NAME + "(?:\\s*\\.\\s*" + NAME + ")?" ); //$NON-NLS-1$ //$NON-NLS-2$
  private static final Pattern SET_SCHEMA = Pattern.compile( "(?is)^\\s*SET\\s+SCHEMA\\s+" + NAME ); //$NON-NLS-1$
  private static final Pattern VALUES = Pattern.compile( "(?i)\\bVALUES\\b" ); //$NON-NLS-1$

  /** What a run did. Table names are SCHEMA.TABLE as the database stores them. */
  public static final class Result {
    private final Set<String> kept = new LinkedHashSet<>();
    private final Map<String, Long> scriptRows = new LinkedHashMap<>();
    private final Map<String, long[]> grown = new LinkedHashMap<>();
    private int skippedStatements;

    /** Tables that existed before the run; the script's rows for them were not inserted. */
    public Set<String> kept() {
      return Collections.unmodifiableSet( kept );
    }

    /** Rows the script holds, per table. */
    public Map<String, Long> scriptRows() {
      return Collections.unmodifiableMap( scriptRows );
    }

    /** Kept tables without a key that hold more rows than the script: table to {rows, script rows}. */
    public Map<String, long[]> grown() {
      return Collections.unmodifiableMap( grown );
    }

    /** INSERT statements left out because their table was kept. */
    public int skippedStatements() {
      return skippedStatements;
    }
  }

  private SeedScript() {
  }

  /**
   * Runs the script on the connection. Statements end with a semicolon at the end of a line; lines starting with
   * {@code --} are comments. Errors a repeated run expects ("already exists" and the like) are ignored, as before.
   */
  public static Result run( String dbName, Connection conn, Reader script ) throws SQLException, IOException {
    Result result = new Result();
    Set<String> existing = tables( conn );
    String schema = "PUBLIC"; //$NON-NLS-1$
    try ( Statement stmt = conn.createStatement(); BufferedReader reader = new BufferedReader( script ) ) {
      StringBuilder sql = new StringBuilder();
      String line;
      int lineNum = 0;
      while ( ( line = reader.readLine() ) != null ) {
        lineNum++;
        line = line.trim();
        if ( line.isEmpty() || line.startsWith( "--" ) ) { //$NON-NLS-1$
          continue;
        }
        sql.append( line ).append( '\n' );
        if ( !line.endsWith( ";" ) ) { //$NON-NLS-1$
          continue;
        }
        String statement = sql.toString().trim();
        sql = new StringBuilder();
        Matcher set = SET_SCHEMA.matcher( statement );
        if ( set.find() ) {
          schema = identifier( set.group( 1 ) );
        }
        Matcher insert = INSERT.matcher( statement );
        if ( insert.find() ) {
          String table = insert.group( 2 ) == null
            ? schema + "." + identifier( insert.group( 1 ) ) //$NON-NLS-1$
            : identifier( insert.group( 1 ) ) + "." + identifier( insert.group( 2 ) ); //$NON-NLS-1$
          result.scriptRows.merge( table, rows( statement ), Long::sum );
          if ( existing.contains( table ) ) {
            result.kept.add( table );
            result.skippedStatements++;
            continue;
          }
        }
        execute( stmt, statement, lineNum, dbName );
      }
    }
    for ( String table : result.kept ) {
      long seeded = result.scriptRows.getOrDefault( table, 0L );
      if ( !keyed( conn, table ) ) {
        long rows = count( conn, table );
        if ( rows > seeded ) {
          result.grown.put( table, new long[] { rows, seeded } );
        }
      }
    }
    return result;
  }

  /** The server's own databases: users' data lives there, so deleting them is never the advice. */
  private static final Set<String> SERVER_DATABASES = new LinkedHashSet<>( java.util.Arrays.asList(
    "hibernate", "quartz", "jackrabbit" ) ); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

  /**
   * The warning for a database whose tables grew, or null. For a sample database it names the files to delete for a
   * fresh copy (which also drops what users changed in it); for the server's own databases it never suggests that.
   */
  public static String warning( String dbName, Result result, String files ) {
    if ( result.grown().isEmpty() ) {
      return null;
    }
    List<String> parts = new ArrayList<>();
    for ( Map.Entry<String, long[]> e : result.grown().entrySet() ) {
      long rows = e.getValue()[ 0 ];
      long seeded = e.getValue()[ 1 ];
      String times = seeded > 0 && rows % seeded == 0 ? " (" + ( rows / seeded ) + " times)" : ""; //$NON-NLS-1$ //$NON-NLS-2$
      parts.add( String.format( Locale.ROOT, "%s has %,d rows, its sample data %,d%s", e.getKey(), rows, seeded, times ) ); //$NON-NLS-1$
    }
    if ( SERVER_DATABASES.contains( dbName ) ) {
      return String.format( Locale.ROOT,
        "Database %s holds more rows than its start-up script: %s. Earlier versions added the script's rows again on " //$NON-NLS-1$
          + "every start (CWBA-726). Don't delete this database: it holds the server's own data, such as schedules " //$NON-NLS-1$
          + "and users. Nothing was deleted.", //$NON-NLS-1$
        dbName, String.join( "; ", parts ) ); //$NON-NLS-1$
    }
    return String.format( Locale.ROOT,
      "Sample database %s holds more rows than its sample data: %s. Earlier versions added the sample rows again on " //$NON-NLS-1$
        + "every start (CWBA-726), so reports on these tables can show figures that are too high. Unless someone " //$NON-NLS-1$
        + "added these rows on purpose, stop the server and delete %s.* to get the sample data back; this also " //$NON-NLS-1$
        + "removes any other change made to that database. Nothing was deleted.", //$NON-NLS-1$
      dbName, String.join( "; ", parts ), files ); //$NON-NLS-1$
  }

  /** The number of rows an INSERT adds: the tuples after VALUES, or 1 for INSERT ... SELECT. */
  static long rows( String insert ) {
    Matcher m = VALUES.matcher( insert );
    if ( !m.find() ) {
      return 1;
    }
    long tuples = 0;
    int depth = 0;
    boolean quoted = false;
    for ( int i = m.end(); i < insert.length(); i++ ) {
      char c = insert.charAt( i );
      if ( c == '\'' ) {
        quoted = !quoted; // '' inside a literal flips twice
      } else if ( !quoted ) {
        if ( c == '(' ) {
          if ( depth == 0 ) {
            tuples++;
          }
          depth++;
        } else if ( c == ')' ) {
          depth--;
        }
      }
    }
    return Math.max( tuples, 1 );
  }

  private static String identifier( String name ) {
    return name.startsWith( "\"" ) ? name.substring( 1, name.length() - 1 ) : name.toUpperCase( Locale.ROOT ); //$NON-NLS-1$
  }

  private static Set<String> tables( Connection conn ) throws SQLException {
    Set<String> out = new LinkedHashSet<>();
    try ( ResultSet rs = conn.getMetaData().getTables( null, null, "%", new String[] { "TABLE" } ) ) { //$NON-NLS-1$ //$NON-NLS-2$
      while ( rs.next() ) {
        out.add( rs.getString( "TABLE_SCHEM" ) + "." + rs.getString( "TABLE_NAME" ) ); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      }
    }
    return out;
  }

  /** Whether duplicate rows are impossible: a primary key or a unique index. */
  private static boolean keyed( Connection conn, String table ) throws SQLException {
    String[] st = table.split( "\\.", 2 ); //$NON-NLS-1$
    DatabaseMetaData meta = conn.getMetaData();
    try ( ResultSet pk = meta.getPrimaryKeys( null, st[ 0 ], st[ 1 ] ) ) {
      if ( pk.next() ) {
        return true;
      }
    }
    try ( ResultSet ix = meta.getIndexInfo( null, st[ 0 ], st[ 1 ], true, true ) ) {
      while ( ix.next() ) {
        if ( ix.getString( "INDEX_NAME" ) != null ) { //$NON-NLS-1$
          return true;
        }
      }
    }
    return false;
  }

  private static long count( Connection conn, String table ) throws SQLException {
    String[] st = table.split( "\\.", 2 ); //$NON-NLS-1$
    try ( Statement s = conn.createStatement();
          ResultSet rs = s.executeQuery( "SELECT COUNT(*) FROM \"" + st[ 0 ].replace( "\"", "\"\"" ) + "\".\"" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            + st[ 1 ].replace( "\"", "\"\"" ) + "\"" ) ) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      rs.next();
      return rs.getLong( 1 );
    }
  }

  private static void execute( Statement stmt, String sql, int lineNum, String dbName ) {
    try {
      stmt.execute( sql );
    } catch ( SQLException e ) {
      // Expected when the script runs on a database that has its objects already
      String msg = String.valueOf( e.getMessage() ).toLowerCase( Locale.ROOT );
      if ( msg.contains( "already exists" ) || msg.contains( "not found" ) || msg.contains( "unique constraint" ) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        || msg.contains( "integrity constraint" ) || msg.contains( "primary key" ) ) { //$NON-NLS-1$ //$NON-NLS-2$
        logger.debug( String.format( "Skipping expected SQL error at line %d for database %s: %s", lineNum, dbName, //$NON-NLS-1$
          e.getMessage() ) );
      } else {
        logger.warn( String.format( "Error executing SQL at line %d for database %s: %s", lineNum, dbName, //$NON-NLS-1$
          e.getMessage() ) );
      }
    }
  }
}
