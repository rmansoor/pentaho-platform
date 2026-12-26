/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.plugin.services.audit;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.audit.AuditEvent;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/** CWBA-1020: the background writer, the full queue, and the retention. */
public class HelixAuditLogTest {

  private AuditStore store;

  @Before
  public void setUp() {
    JdbcDataSource dataSource = new JdbcDataSource();
    dataSource.setURL( "jdbc:h2:mem:auditlog-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    store = new AuditStore( dataSource );
  }

  private static AuditEvent event( String target, long at ) {
    return AuditEvent.of( AuditEvent.PUBLISH ).actor( "pat" ).target( target ).at( at ).build();
  }

  private List<String> targets() throws SQLException {
    return store.find( new AuditStore.Query(), 0, 100, 1000 ).events.stream().map( AuditEvent::getTarget )
      .collect( Collectors.toList() );
  }

  @Test
  public void recordedEventsAreWrittenInTheBackground() throws Exception {
    HelixAuditLog log = new HelixAuditLog( () -> store, 100 );
    log.record( event( "/a", 1 ) );
    log.record( event( "/b", 2 ) );
    long until = System.currentTimeMillis() + 10_000;
    while ( targets().size() < 2 && System.currentTimeMillis() < until ) {
      TimeUnit.MILLISECONDS.sleep( 100 );
    }
    assertEquals( List.of( "/b", "/a" ), targets() );
    log.shutdown();
  }

  @Test
  public void aFullQueueDropsTheOldestEvents() throws Exception {
    HelixAuditLog log = new HelixAuditLog( () -> store, 3 ) {
      @Override
      public void record( AuditEvent event ) {
        super.record( event );
      }
    };
    // Fill faster than the writer runs (it starts on the first record, after a second)
    for ( int i = 1; i <= 5; i++ ) {
      log.record( event( "/" + i, i ) );
    }
    log.flush();
    assertEquals( List.of( "/5", "/4", "/3" ), targets() );
    log.shutdown();
  }

  @Test
  public void recordingNeverFailsWhenTheDatabaseDoes() throws Exception {
    AuditStore broken = mock( AuditStore.class );
    doThrow( new SQLException( "database down" ) ).when( broken ).insert( anyList() );
    HelixAuditLog log = new HelixAuditLog( () -> broken, 10 );
    log.record( event( "/a", 1 ) );
    assertEquals( 0, log.flush() );
    log.shutdown();
  }

  @Test
  public void keepsEntries180DaysUnlessTheAdministratorSaysOtherwise() throws Exception {
    HelixAuditLog log = new HelixAuditLog( () -> store, 10 );
    assertEquals( 180, log.retentionDays() );
    log.setRetentionDays( 30 );
    assertEquals( 30, log.retentionDays() );
    for ( int bad : new int[] { 0, -5, 3651 } ) {
      try {
        log.setRetentionDays( bad );
        fail( "accepted " + bad );
      } catch ( IllegalArgumentException expected ) {
        // refused
      }
    }
    long day = TimeUnit.DAYS.toMillis( 1 );
    long now = System.currentTimeMillis();
    store.insert( List.of( event( "/old", now - 31 * day ), event( "/recent", now - 29 * day ) ) );
    assertEquals( 1, log.purge() );
    assertEquals( List.of( "/recent" ), targets() );
  }

  @Test
  public void aStoredRetentionOutOfRangeFallsBackToTheDefault() throws Exception {
    store.setSetting( HelixAuditLog.RETENTION_DAYS, "100000" );
    assertEquals( 180, new HelixAuditLog( () -> store, 10 ).retentionDays() );
  }
}
