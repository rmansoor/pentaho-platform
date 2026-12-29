/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.audit;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.audit.AuditEvent;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** CWBA-1020: the audit table, on an in-memory H2 database. */
public class AuditStoreTest {

  private JdbcDataSource dataSource;
  private AuditStore store;

  @Before
  public void setUp() {
    dataSource = new JdbcDataSource();
    dataSource.setURL( "jdbc:h2:mem:audit-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    store = new AuditStore( dataSource );
  }

  private static AuditEvent event( long at, String type, String actor, AuditEvent.Outcome outcome ) {
    return AuditEvent.of( type ).at( at ).actor( actor ).outcome( outcome ).target( "/public/" + at ).build();
  }

  private void insert( AuditEvent... events ) throws Exception {
    store.insert( List.of( events ) );
  }

  @Test
  public void makesItsTablesOnceAndOnlyTheKnownColumns() throws Exception {
    insert( event( 1, AuditEvent.SIGN_IN, "suzy", AuditEvent.Outcome.OK ) );
    new AuditStore( dataSource ).insert( List.of( event( 2, AuditEvent.SIGN_IN, "suzy", AuditEvent.Outcome.OK ) ) );

    List<String> columns = new ArrayList<>();
    try ( Connection c = dataSource.getConnection();
          ResultSet rs = c.getMetaData().getColumns( null, null, AuditStore.TABLE, null ) ) {
      while ( rs.next() ) {
        columns.add( rs.getString( "COLUMN_NAME" ) );
      }
    }
    assertEquals( List.of( "ID", "AT_MS", "EVENT_TYPE", "OUTCOME", "ACTOR", "TARGET", "DETAIL", "CLIENT_IP" ), columns );
  }

  @Test
  public void readsNewestFirstWithFiltersAndPages() throws Exception {
    insert( event( 100, AuditEvent.SIGN_IN, "suzy", AuditEvent.Outcome.OK ),
      event( 200, AuditEvent.SIGN_IN, AuditEvent.UNKNOWN_USER, AuditEvent.Outcome.REFUSED ),
      event( 300, AuditEvent.DELETE, "suzy", AuditEvent.Outcome.OK ),
      event( 400, AuditEvent.PUBLISH, "pat", AuditEvent.Outcome.OK ),
      event( 500, AuditEvent.DELETE, "pat", AuditEvent.Outcome.FAILED ) );

    AuditStore.Query all = new AuditStore.Query();
    AuditStore.Page page = store.find( all, 0, 2, 10_000 );
    assertEquals( List.of( 500L, 400L ), page.events.stream().map( AuditEvent::getAt ).collect( Collectors.toList() ) );
    assertEquals( 5, page.total );
    assertFalse( page.totalCapped );
    assertEquals( List.of( 300L, 200L ), store.find( all, 2, 2, 10_000 ).events.stream().map( AuditEvent::getAt )
      .collect( Collectors.toList() ) );

    AuditStore.Query q = new AuditStore.Query();
    q.actor = "suzy";
    assertEquals( 2, store.find( q, 0, 10, 10_000 ).total );
    q = new AuditStore.Query();
    q.type = AuditEvent.DELETE;
    q.outcome = "failed";
    assertEquals( List.of( 500L ), store.find( q, 0, 10, 10_000 ).events.stream().map( AuditEvent::getAt )
      .collect( Collectors.toList() ) );
    q = new AuditStore.Query();
    q.from = 200L;
    q.to = 400L;
    assertEquals( List.of( 300L, 200L ), store.find( q, 0, 10, 10_000 ).events.stream().map( AuditEvent::getAt )
      .collect( Collectors.toList() ) );

    AuditEvent refused = store.find( new AuditStore.Query(), 3, 1, 10 ).events.get( 0 );
    assertEquals( AuditEvent.Outcome.REFUSED, refused.getOutcome() );
    assertEquals( AuditEvent.UNKNOWN_USER, refused.getActor() );
  }

  @Test
  public void theCountStopsAtTheCap() throws Exception {
    List<AuditEvent> many = new ArrayList<>();
    for ( int i = 0; i < 30; i++ ) {
      many.add( event( i, AuditEvent.PUBLISH, "pat", AuditEvent.Outcome.OK ) );
    }
    store.insert( many );
    AuditStore.Page page = store.find( new AuditStore.Query(), 0, 5, 10 );
    assertEquals( 10, page.total );
    assertTrue( page.totalCapped );
    assertEquals( 5, page.events.size() );
  }

  @Test
  public void exportsUpToTheMaximumAndRemovesOldEntries() throws Exception {
    insert( event( 10, AuditEvent.PUBLISH, "pat", AuditEvent.Outcome.OK ),
      event( 20, AuditEvent.PUBLISH, "pat", AuditEvent.Outcome.OK ),
      event( 30, AuditEvent.PUBLISH, "pat", AuditEvent.Outcome.OK ) );
    List<Long> seen = new ArrayList<>();
    assertEquals( 2, store.forEach( new AuditStore.Query(), 2, e -> seen.add( e.getAt() ) ) );
    assertEquals( List.of( 30L, 20L ), seen );

    assertEquals( 2, store.deleteOlderThan( 30 ) );
    assertEquals( 1, store.find( new AuditStore.Query(), 0, 10, 100 ).total );
  }

  @Test
  public void keepsSettings() throws Exception {
    assertNull( store.getSetting( "retentionDays" ) );
    store.setSetting( "retentionDays", "90" );
    store.setSetting( "retentionDays", "30" );
    assertEquals( "30", store.getSetting( "retentionDays" ) );
  }
}
