/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import com.crosswalkdata.platform.security.SignInGuard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** CWBA-1105: the administrators' list of locked sign-ins and Unlock. */
public class SignInLocksResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private SignInGuard guard;
  private boolean admin;
  private IAuditLog log;
  private SignInLocksResource resource;

  @Before
  public void setUp() {
    guard = new SignInGuard();
    admin = true;
    log = mock( IAuditLog.class );
    PentahoSystem.registerObject( log, IAuditLog.class );
    resource = new SignInLocksResource() {
      @Override protected SignInGuard guard() {
        return guard;
      }

      @Override protected boolean mayAdministerSecurity() {
        return admin;
      }

      @Override protected String caller() {
        return "admin";
      }
    };
  }

  @After
  public void tearDown() {
    PentahoSystem.clearObjectFactory();
  }

  private void lockAccount( String name ) {
    for ( int i = 0; i < 5; i++ ) {
      guard.failed( SignInGuard.accountKey( name ) );
    }
  }

  private void lockAddress( String address ) {
    for ( int i = 0; i < 20; i++ ) {
      guard.failed( SignInGuard.addressKey( address ) );
    }
  }

  private JsonNode listed() throws Exception {
    return JSON.readTree( (String) resource.list().getEntity() );
  }

  @Test
  public void listsLockedAccountsAndAddressesWithWhenTheyEnd() throws Exception {
    lockAccount( " Kim " );
    guard.failed( SignInGuard.accountKey( "ana" ) ); // counted, not locked
    lockAddress( "192.168.0.25" );
    JsonNode body = listed();
    assertEquals( 1, body.get( "accounts" ).size() );
    assertEquals( "kim", body.get( "accounts" ).get( 0 ).get( "name" ).asText() );
    assertEquals( guard.lockedUntil( SignInGuard.accountKey( "kim" ) ).get().toString(),
      body.get( "accounts" ).get( 0 ).get( "until" ).asText() );
    assertEquals( "192.168.0.25", body.get( "addresses" ).get( 0 ).get( "address" ).asText() );
  }

  @Test
  public void unlockClearsTheAccountAndIsAuditedWithWhoDidIt() throws Exception {
    lockAccount( "kim" );
    assertEquals( 204, resource.unlockAccount( "KIM" ).getStatus() );
    assertFalse( guard.isBlocked( SignInGuard.accountKey( "kim" ) ) );
    assertEquals( 0, listed().get( "accounts" ).size() );
    // the count went too: one more failure doesn't lock again
    guard.failed( SignInGuard.accountKey( "kim" ) );
    assertFalse( guard.isBlocked( SignInGuard.accountKey( "kim" ) ) );

    ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass( AuditEvent.class );
    verify( log ).record( event.capture() );
    assertEquals( AuditEvent.SECURITY, event.getValue().getType() );
    assertEquals( "admin", event.getValue().getActor() );
    assertEquals( "sign-in lock: account KIM", event.getValue().getTarget() );
    assertEquals( "unlocked", event.getValue().getDetail() );
  }

  @Test
  public void unlockClearsAnAddress() {
    lockAddress( "192.168.0.25" );
    assertEquals( 204, resource.unlockAddress( "192.168.0.25" ).getStatus() );
    assertFalse( guard.isBlocked( SignInGuard.addressKey( "192.168.0.25" ) ) );
  }

  @Test
  public void unlockingWhatIsNotLockedIs404AndRecordsNothing() {
    guard.failed( SignInGuard.accountKey( "kim" ) );
    assertEquals( 404, resource.unlockAccount( "kim" ).getStatus() );
    assertEquals( 404, resource.unlockAddress( "10.0.0.1" ).getStatus() );
    verify( log, never() ).record( any() );
  }

  @Test
  public void aBlankNameIsABadRequest() {
    assertEquals( 400, resource.unlockAccount( " " ).getStatus() );
    assertEquals( 400, resource.unlockAddress( null ).getStatus() );
  }

  @Test
  public void onlyAdministratorsWhoMayAdministerSecurity() throws Exception {
    lockAccount( "kim" );
    admin = false;
    assertEquals( 403, resource.list().getStatus() );
    assertEquals( 403, resource.unlockAccount( "kim" ).getStatus() );
    assertEquals( "a non-administrator gets 403 whatever the parameters", 403,
      resource.unlockAccount( " " ).getStatus() );
    assertEquals( 403, resource.unlockAddress( null ).getStatus() );
    assertTrue( "still locked", guard.isBlocked( SignInGuard.accountKey( "kim" ) ) );
    verify( log, never() ).record( any() );
  }

  @Test
  public void withoutAGuardTheListIsEmpty() throws Exception {
    guard = null;
    JsonNode body = listed();
    assertEquals( 0, body.get( "accounts" ).size() );
    assertEquals( 0, body.get( "addresses" ).size() );
    assertEquals( 404, resource.unlockAccount( "kim" ).getStatus() );
  }
}
