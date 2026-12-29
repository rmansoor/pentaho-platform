/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.plugin.services.audit.AuditStore;
import org.pentaho.platform.plugin.services.audit.HelixAuditLog;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-1020: GET /api/audit, GET /api/audit/export.csv, GET/PUT /api/audit/settings. */
public class AuditResourceTest {

  private AuditStore store;
  private HelixAuditLog log;
  private boolean admin = true;
  private AuditResource resource;

  @Before
  public void setUp() throws Exception {
    JdbcDataSource dataSource = new JdbcDataSource();
    dataSource.setURL( "jdbc:h2:mem:auditres-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    store = new AuditStore( dataSource );
    log = new HelixAuditLog() {
      private final AuditStore mine = store;

      @Override
      public void record( AuditEvent event ) {
        try {
          mine.insert( List.of( event ) ); // at once, so tests needn't wait for the writer
        } catch ( Exception e ) {
          throw new IllegalStateException( e );
        }
      }

      @Override
      public AuditStore.Page find( AuditStore.Query q, int offset, int limit, int cap ) throws java.sql.SQLException {
        return mine.find( q, offset, limit, cap );
      }

      @Override
      public int forEach( AuditStore.Query q, int max, java.util.function.Consumer<AuditEvent> each )
        throws java.sql.SQLException {
        return mine.forEach( q, max, each );
      }

      @Override
      public int retentionDays() {
        try {
          String v = mine.getSetting( RETENTION_DAYS );
          return v == null ? DEFAULT_RETENTION_DAYS : Integer.parseInt( v );
        } catch ( Exception e ) {
          throw new IllegalStateException( e );
        }
      }

      @Override
      public void setRetentionDays( int days ) throws java.sql.SQLException {
        if ( days < MIN_RETENTION_DAYS || days > MAX_RETENTION_DAYS ) {
          throw new IllegalArgumentException( "retentionDays must be between 1 and 3650" );
        }
        mine.setSetting( RETENTION_DAYS, Integer.toString( days ) );
      }
    };
    resource = new AuditResource() {
      @Override
      protected HelixAuditLog auditLog() {
        return log;
      }

      @Override
      protected boolean mayAdministerSecurity() {
        return admin;
      }

      @Override
      protected String caller() {
        return "admin";
      }
    };
    store.insert( List.of(
      AuditEvent.of( AuditEvent.SIGN_IN ).at( 1000 ).actor( AuditEvent.UNKNOWN_USER ).outcome( AuditEvent.Outcome.REFUSED )
        .build(),
      AuditEvent.of( AuditEvent.DELETE ).at( 2000 ).actor( "suzy" ).target( "=HYPERLINK(\"x\")" ).build() ) );
  }

  private JsonNode json( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  private int count( String target ) throws Exception {
    return (int) store.find( new AuditStore.Query(), 0, 500, 1000 ).events.stream()
      .filter( e -> target.equals( e.getTarget() ) ).count();
  }

  @Test
  public void onlyThoseWhoMayAdministerSecurityGetAnythingAndTheirAttemptIsNotAPageRead() throws Exception {
    admin = false;
    assertEquals( 403, resource.list( null, null, null, null, null, null, null ).getStatus() );
    assertEquals( 403, resource.export( null, null, null, null, null ).getStatus() );
    assertEquals( 403, resource.settings().getStatus() );
    assertEquals( 403, resource.saveSettings( "{\"retentionDays\":30}" ).getStatus() );
    assertEquals( 0, count( "audit read" ) );
  }

  @Test
  public void listsNewestFirstAndRecordsTheRead() throws Exception {
    JsonNode body = json( resource.list( null, null, null, AuditEvent.SIGN_IN, "refused", null, null ) );
    assertEquals( 1, body.get( "events" ).size() );
    JsonNode e = body.get( "events" ).get( 0 );
    assertEquals( AuditEvent.UNKNOWN_USER, e.get( "actor" ).asText() );
    assertEquals( "refused", e.get( "outcome" ).asText() );
    assertEquals( 100, body.get( "limit" ).asInt() );
    assertFalse( body.get( "totalCapped" ).asBoolean() );

    assertEquals( 1, count( "audit read" ) );
    // the read is the newest entry, with the filters it used
    JsonNode all = json( resource.list( null, null, null, null, null, 0, 1 ) );
    assertEquals( "audit read", all.get( "events" ).get( 0 ).get( "target" ).asText() );
    assertEquals( "security", all.get( "events" ).get( 0 ).get( "type" ).asText() );
    assertEquals( "admin", all.get( "events" ).get( 0 ).get( "actor" ).asText() );
  }

  @Test
  public void refusesBadFiltersAndPages() {
    assertEquals( 400, resource.list( 5L, 5L, null, null, null, null, null ).getStatus() );
    assertEquals( 400, resource.list( null, null, null, "DROP TABLE", null, null, null ).getStatus() );
    assertEquals( 400, resource.list( null, null, null, null, "maybe", null, null ).getStatus() );
    assertEquals( 400, resource.list( null, null, null, null, null, -1, null ).getStatus() );
    assertEquals( 400, resource.list( null, null, null, null, null, null, 501 ).getStatus() );
    assertEquals( 400, resource.export( null, null, null, null, "maybe" ).getStatus() );
  }

  @Test
  public void exportsCsvWithFormulasDefusedAndRecordsTheExport() throws Exception {
    Response r = resource.export( null, null, null, null, null );
    assertEquals( 200, r.getStatus() );
    assertTrue( r.getHeaderString( "Content-Disposition" ).matches( "attachment; filename=\"helix-audit-\\d{8}\\.csv\"" ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ( (StreamingOutput) r.getEntity() ).write( out );
    String csv = out.toString( StandardCharsets.UTF_8 );
    assertTrue( csv.startsWith( "\uFEFFtime,type,outcome,user,target,detail,client\r\n" ) );
    assertTrue( csv.contains( ",delete,ok,suzy,\"'=HYPERLINK(\"\"x\"\")\"," ) );
    assertTrue( csv.contains( "1970-01-01T00:00:01Z,sign-in,refused,unknown user," ) );
    assertEquals( 1, count( "audit exported" ) );
  }

  @Test
  public void csvCells() {
    assertEquals( "", AuditResource.csv( null ) );
    assertEquals( "plain", AuditResource.csv( "plain" ) );
    assertEquals( "\"a,b\"", AuditResource.csv( "a,b" ) );
    assertEquals( "\"'+1\"", AuditResource.csv( "+1" ) );
    assertEquals( "\"'-2\"", AuditResource.csv( "-2" ) );
    assertEquals( "\"'@SUM(A1)\"", AuditResource.csv( "@SUM(A1)" ) );
  }

  @Test
  public void theRetentionIsAnAdministratorsSettingAndChangingItIsRecorded() throws Exception {
    assertEquals( 180, json( resource.settings() ).get( "retentionDays" ).asInt() );
    assertEquals( 200, resource.saveSettings( "{\"retentionDays\":90}" ).getStatus() );
    assertEquals( 90, json( resource.settings() ).get( "retentionDays" ).asInt() );
    assertEquals( 1, count( "audit retention changed" ) );
    assertEquals( 400, resource.saveSettings( "{\"retentionDays\":0}" ).getStatus() );
    assertEquals( 400, resource.saveSettings( "{\"retentionDays\":\"ninety\"}" ).getStatus() );
    assertEquals( 400, resource.saveSettings( "{\"retentionDays\":1.5}" ).getStatus() );
    assertEquals( 400, resource.saveSettings( "not json" ).getStatus() );
  }
}
