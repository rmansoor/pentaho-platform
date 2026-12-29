/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.audit;

import org.pentaho.platform.api.audit.AuditEvent;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The audit trail's table in the platform's own database (CWBA-1020), in plain JDBC so it works on every database the
 * server supports (H2, PostgreSQL, MySQL/MariaDB, Oracle, SQL Server). The tables are made the first time they are
 * needed. Only the columns below are kept: no request bodies, no secrets.
 */
public class AuditStore {

  static final String TABLE = "HELIX_AUDIT";
  static final String SETTINGS = "HELIX_AUDIT_SETTING";

  private final DataSource dataSource;
  private volatile boolean ready;

  public AuditStore( DataSource dataSource ) {
    this.dataSource = dataSource;
  }

  /** What to read: every field may be null (no limit on it). */
  public static class Query {
    public Long from;
    public Long to;
    public String actor;
    public String type;
    public String outcome;
  }

  /** One page, newest first, and how many entries match (counted up to {@code countCap}). */
  public static class Page {
    public final List<AuditEvent> events;
    public final int total;
    public final boolean totalCapped;

    Page( List<AuditEvent> events, int total, boolean totalCapped ) {
      this.events = events;
      this.total = total;
      this.totalCapped = totalCapped;
    }
  }

  // --- tables

  /** Makes the tables and indexes if they aren't there yet. */
  void ensureTables() throws SQLException {
    if ( ready ) {
      return;
    }
    synchronized ( this ) {
      if ( ready ) {
        return;
      }
      try ( Connection c = dataSource.getConnection() ) {
        DatabaseMetaData meta = c.getMetaData();
        String product = meta.getDatabaseProductName().toLowerCase( Locale.ROOT );
        boolean oracle = product.contains( "oracle" );
        boolean sqlServer = product.contains( "microsoft" ) || product.contains( "sql server" );
        String number = oracle ? "NUMBER(19)" : "BIGINT";
        String text = oracle ? "VARCHAR2" : sqlServer ? "NVARCHAR" : "VARCHAR";
        try ( Statement s = c.createStatement() ) {
          if ( !exists( meta, TABLE ) ) {
            s.executeUpdate( "CREATE TABLE " + TABLE + " ("
              + "ID " + text + "(36) NOT NULL PRIMARY KEY, "
              + "AT_MS " + number + " NOT NULL, "
              + "EVENT_TYPE " + text + "(32) NOT NULL, "
              + "OUTCOME " + text + "(16) NOT NULL, "
              + "ACTOR " + text + "(" + AuditEvent.MAX_ACTOR + "), "
              + "TARGET " + text + "(" + AuditEvent.MAX_TARGET + "), "
              + "DETAIL " + text + "(" + AuditEvent.MAX_DETAIL + "), "
              + "CLIENT_IP " + text + "(" + AuditEvent.MAX_CLIENT_IP + "))" );
            s.executeUpdate( "CREATE INDEX HELIX_AUDIT_AT ON " + TABLE + " (AT_MS)" );
            s.executeUpdate( "CREATE INDEX HELIX_AUDIT_ACTOR ON " + TABLE + " (ACTOR, AT_MS)" );
            s.executeUpdate( "CREATE INDEX HELIX_AUDIT_TYPE ON " + TABLE + " (EVENT_TYPE, AT_MS)" );
          }
          if ( !exists( meta, SETTINGS ) ) {
            s.executeUpdate( "CREATE TABLE " + SETTINGS + " (NAME " + text + "(64) NOT NULL PRIMARY KEY, "
              + "SETTING_VALUE " + text + "(255))" );
          }
        }
      }
      ready = true;
    }
  }

  private static boolean exists( DatabaseMetaData meta, String table ) throws SQLException {
    for ( String name : new String[] { table, table.toLowerCase( Locale.ROOT ) } ) {
      try ( ResultSet rs = meta.getTables( null, null, name, new String[] { "TABLE" } ) ) {
        if ( rs.next() ) {
          return true;
        }
      }
    }
    return false;
  }

  // --- writing

  public void insert( List<AuditEvent> events ) throws SQLException {
    if ( events.isEmpty() ) {
      return;
    }
    ensureTables();
    try ( Connection c = dataSource.getConnection();
          PreparedStatement p = c.prepareStatement( "INSERT INTO " + TABLE
            + " (ID, AT_MS, EVENT_TYPE, OUTCOME, ACTOR, TARGET, DETAIL, CLIENT_IP) VALUES (?, ?, ?, ?, ?, ?, ?, ?)" ) ) {
      boolean auto = c.getAutoCommit();
      c.setAutoCommit( false );
      try {
        for ( AuditEvent e : events ) {
          p.setString( 1, UUID.randomUUID().toString() );
          p.setLong( 2, e.getAt() );
          p.setString( 3, e.getType() );
          p.setString( 4, e.getOutcome().code() );
          p.setString( 5, e.getActor() );
          p.setString( 6, e.getTarget() );
          p.setString( 7, e.getDetail() );
          p.setString( 8, e.getClientIp() );
          p.addBatch();
        }
        p.executeBatch();
        c.commit();
      } catch ( SQLException e ) {
        c.rollback();
        throw e;
      } finally {
        c.setAutoCommit( auto );
      }
    }
  }

  /** Removes the entries older than {@code cutoff}; returns how many. */
  public int deleteOlderThan( long cutoff ) throws SQLException {
    ensureTables();
    try ( Connection c = dataSource.getConnection();
          PreparedStatement p = c.prepareStatement( "DELETE FROM " + TABLE + " WHERE AT_MS < ?" ) ) {
      p.setLong( 1, cutoff );
      return p.executeUpdate();
    }
  }

  // --- reading

  /** One page of the entries that match, newest first. */
  public Page find( Query q, int offset, int limit, int countCap ) throws SQLException {
    ensureTables();
    List<Object> args = new ArrayList<>();
    String where = where( q, args );
    List<AuditEvent> events = new ArrayList<>();
    int total = 0;
    try ( Connection c = dataSource.getConnection() ) {
      try ( PreparedStatement p = c.prepareStatement( "SELECT AT_MS, EVENT_TYPE, OUTCOME, ACTOR, TARGET, DETAIL, CLIENT_IP"
        + " FROM " + TABLE + where + " ORDER BY AT_MS DESC, ID DESC" ) ) {
        bind( p, args );
        p.setMaxRows( offset + limit );
        try ( ResultSet rs = p.executeQuery() ) {
          int row = 0;
          while ( rs.next() ) {
            if ( row++ >= offset ) {
              events.add( toEvent( rs ) );
            }
          }
        }
      }
      // A count that stops at the cap: on a long trail "more than 10,000" is enough, and cheaper than COUNT(*)
      try ( PreparedStatement p = c.prepareStatement( "SELECT ID FROM " + TABLE + where ) ) {
        bind( p, args );
        p.setMaxRows( countCap + 1 );
        try ( ResultSet rs = p.executeQuery() ) {
          while ( rs.next() ) {
            total++;
          }
        }
      }
    }
    boolean capped = total > countCap;
    return new Page( events, capped ? countCap : total, capped );
  }

  /** Every entry that matches, newest first, up to {@code max}; returns how many were passed on. */
  public int forEach( Query q, int max, Consumer<AuditEvent> each ) throws SQLException {
    ensureTables();
    List<Object> args = new ArrayList<>();
    String where = where( q, args );
    int count = 0;
    try ( Connection c = dataSource.getConnection();
          PreparedStatement p = c.prepareStatement( "SELECT AT_MS, EVENT_TYPE, OUTCOME, ACTOR, TARGET, DETAIL, CLIENT_IP"
            + " FROM " + TABLE + where + " ORDER BY AT_MS DESC, ID DESC" ) ) {
      bind( p, args );
      p.setMaxRows( max );
      p.setFetchSize( Math.min( 500, max ) );
      try ( ResultSet rs = p.executeQuery() ) {
        while ( rs.next() ) {
          each.accept( toEvent( rs ) );
          count++;
        }
      }
    }
    return count;
  }

  private static String where( Query q, List<Object> args ) {
    List<String> parts = new ArrayList<>();
    if ( q.from != null ) {
      parts.add( "AT_MS >= ?" );
      args.add( q.from );
    }
    if ( q.to != null ) {
      parts.add( "AT_MS < ?" );
      args.add( q.to );
    }
    if ( q.actor != null ) {
      parts.add( "ACTOR = ?" );
      args.add( q.actor );
    }
    if ( q.type != null ) {
      parts.add( "EVENT_TYPE = ?" );
      args.add( q.type );
    }
    if ( q.outcome != null ) {
      parts.add( "OUTCOME = ?" );
      args.add( q.outcome );
    }
    return parts.isEmpty() ? "" : " WHERE " + String.join( " AND ", parts );
  }

  private static void bind( PreparedStatement p, List<Object> args ) throws SQLException {
    for ( int i = 0; i < args.size(); i++ ) {
      Object a = args.get( i );
      if ( a instanceof Long ) {
        p.setLong( i + 1, (Long) a );
      } else {
        p.setString( i + 1, (String) a );
      }
    }
  }

  private static AuditEvent toEvent( ResultSet rs ) throws SQLException {
    AuditEvent.Outcome outcome;
    try {
      outcome = AuditEvent.Outcome.valueOf( rs.getString( 3 ).toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException | NullPointerException e ) {
      outcome = AuditEvent.Outcome.FAILED;
    }
    return AuditEvent.of( rs.getString( 2 ) ).at( rs.getLong( 1 ) ).outcome( outcome ).actor( rs.getString( 4 ) )
      .target( rs.getString( 5 ) ).detail( rs.getString( 6 ) ).clientIp( rs.getString( 7 ) ).build();
  }

  // --- settings

  public String getSetting( String name ) throws SQLException {
    ensureTables();
    try ( Connection c = dataSource.getConnection();
          PreparedStatement p = c.prepareStatement( "SELECT SETTING_VALUE FROM " + SETTINGS + " WHERE NAME = ?" ) ) {
      p.setString( 1, name );
      try ( ResultSet rs = p.executeQuery() ) {
        return rs.next() ? rs.getString( 1 ) : null;
      }
    }
  }

  public void setSetting( String name, String value ) throws SQLException {
    ensureTables();
    try ( Connection c = dataSource.getConnection() ) {
      int updated;
      try ( PreparedStatement p = c.prepareStatement( "UPDATE " + SETTINGS + " SET SETTING_VALUE = ? WHERE NAME = ?" ) ) {
        p.setString( 1, value );
        p.setString( 2, name );
        updated = p.executeUpdate();
      }
      if ( updated == 0 ) {
        try ( PreparedStatement p = c.prepareStatement( "INSERT INTO " + SETTINGS + " (NAME, SETTING_VALUE) VALUES (?, ?)" ) ) {
          p.setString( 1, name );
          p.setString( 2, value );
          p.executeUpdate();
        }
      }
    }
  }
}
