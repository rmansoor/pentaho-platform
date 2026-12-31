/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import com.crosswalkdata.helix.license.LicenseInstallException;
import com.crosswalkdata.helix.license.LicenseInstaller;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** CWBA-575: install and renew the license from Administration > License. */
public class LicenseInstallResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String KEY = "HELIX1-eyJsaWNlbnNlIjoxfQ_c2lnbmF0dXJl";
  private static final String REQUEST = "HELIXREQ-eyJyZXF1ZXN0IjoxfQ";
  private static final String ACTIVATION = "HELIXACT-eyJhY3RpdmF0aW9uIjoxfQ_c2ln";

  private boolean admin;
  private FakeInstaller installer;
  private boolean noLibrary;
  private IAuditLog log;
  private LicenseInstallResource resource;

  /** Records what the resource asked for; refuses when told to. */
  static final class FakeInstaller implements LicenseInstaller {
    String pending;
    String refusal;
    final List<String> received = new ArrayList<>();

    @Override public Optional<String> pending() {
      return Optional.ofNullable( pending );
    }

    @Override public String request( String licenseKey ) throws LicenseInstallException {
      received.add( licenseKey );
      if ( refusal != null ) {
        throw new LicenseInstallException( refusal );
      }
      pending = REQUEST;
      return REQUEST;
    }

    @Override public Installed activate( String activationCode ) throws LicenseInstallException {
      received.add( activationCode );
      if ( refusal != null ) {
        throw new LicenseInstallException( refusal );
      }
      pending = null;
      return new Installed( Map.of( "state", "LICENSED", "status", "VALID" ), "lic-42" );
    }

    @Override public void cancel() {
      pending = null;
    }
  }

  private com.crosswalkdata.helix.license.HelixLicenseUpdates updates;

  @Before
  public void setUp() {
    updates = null;
    admin = true;
    noLibrary = false;
    installer = new FakeInstaller();
    log = mock( IAuditLog.class );
    PentahoSystem.registerObject( log, IAuditLog.class );
    resource = new LicenseInstallResource() {
      @Override protected LicenseInstaller installer() {
        return noLibrary ? null : installer;
      }

      @Override protected boolean mayAdministerSecurity() {
        return admin;
      }

      @Override protected String caller() {
        return "admin";
      }

      @Override protected com.crosswalkdata.helix.license.HelixLicenseUpdates updates() {
        return updates;
      }
    };
  }

  @After
  public void tearDown() {
    PentahoSystem.clearObjectFactory();
  }

  private static JsonNode body( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  private List<AuditEvent> audited() {
    ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass( AuditEvent.class );
    verify( log, atLeastOnce() ).record( events.capture() );
    return events.getAllValues();
  }

  private static String key( String key ) {
    return "{\"key\":" + JSON.valueToTree( key ) + "}";
  }

  private static String code( String code ) {
    return "{\"code\":" + JSON.valueToTree( code ) + "}";
  }

  @Test
  public void aRequestReturnsThisMachinesCodeAndAuditsWithoutIt() throws Exception {
    // Pasted across lines, as from a mail.
    Response r = resource.request( key( "HELIX1-eyJsaWNlbnNl\n  IjoxfQ_c2lnbmF0dXJl\n" ) );

    assertEquals( 200, r.getStatus() );
    assertEquals( REQUEST, body( r ).get( "request" ).asText() );
    assertTrue( r.getMetadata().getFirst( "Cache-Control" ).toString().contains( "no-store" ) );
    assertEquals( List.of( KEY ), installer.received );
    AuditEvent event = audited().get( 0 );
    assertEquals( "license request", event.getTarget() );
    assertEquals( "made", event.getDetail() );
    assertEquals( "admin", event.getActor() );
    assertFalse( event.toString().contains( "HELIX" ) );
  }

  @Test
  public void thePendingRequestCanBeReadAgainAndCancelled() throws Exception {
    assertTrue( body( resource.pending() ).get( "request" ).isNull() );
    resource.request( key( KEY ) );

    assertEquals( REQUEST, body( resource.pending() ).get( "request" ).asText() );
    assertEquals( 204, resource.cancel().getStatus() );
    assertTrue( body( resource.pending() ).get( "request" ).isNull() );
    assertEquals( "cancelled", audited().get( 1 ).getDetail() );
  }

  @Test
  public void cancellingWhenNothingIsPendingIsQuiet() {
    assertEquals( 204, resource.cancel().getStatus() );
    verify( log, never() ).record( any() );
  }

  @Test
  public void anActivationInstallsAndAnswersTheNewStatus() throws Exception {
    resource.request( key( KEY ) );
    Response r = resource.activation( code( " " + ACTIVATION + " " ) );

    assertEquals( 200, r.getStatus() );
    assertEquals( "LICENSED", body( r ).get( "state" ).asText() );
    assertEquals( ACTIVATION, installer.received.get( 1 ) );
    assertNull( installer.pending );
    AuditEvent event = audited().get( 1 );
    assertEquals( "license lic-42", event.getTarget() );
    assertEquals( "installed", event.getDetail() );
    assertEquals( AuditEvent.Outcome.OK, event.getOutcome() );
  }

  @Test
  public void aRenewalIsAnActivationCodeAlone() throws Exception {
    assertEquals( 200, resource.activation( code( ACTIVATION ) ).getStatus() );
  }

  @Test
  public void whatTheLibraryRefusesIsA400WithItsMessageAndARefusedAuditLine() throws Exception {
    installer.refusal = "This activation is for another machine.";
    Response r = resource.activation( code( ACTIVATION ) );

    assertEquals( 400, r.getStatus() );
    assertEquals( "refused", body( r ).get( "error" ).asText() );
    assertEquals( "This activation is for another machine.", body( r ).get( "message" ).asText() );
    AuditEvent event = audited().get( 0 );
    assertEquals( AuditEvent.Outcome.REFUSED, event.getOutcome() );
    assertEquals( "activation refused", event.getDetail() );
  }

  @Test
  public void theWrongKindOfCodeIsNamedAndNeverReachesTheLibrary() throws Exception {
    assertEquals( "is_activation_code", body( resource.request( key( ACTIVATION ) ) ).get( "error" ).asText() );
    assertEquals( "not_a_key", body( resource.request( key( "hello" ) ) ).get( "error" ).asText() );
    assertEquals( "is_license_key", body( resource.activation( code( KEY ) ) ).get( "error" ).asText() );
    assertEquals( "is_request_code", body( resource.activation( code( REQUEST ) ) ).get( "error" ).asText() );
    assertEquals( "not_an_activation_code", body( resource.activation( code( "HELIXZZ-abc" ) ) ).get( "error" ).asText() );
    assertTrue( installer.received.isEmpty() );
    verify( log, never() ).record( any() );
  }

  @Test
  public void aFileNameIsNeverPassedOn() throws Exception {
    // The library reads a file when given a path instead of a code; the server never lets one through.
    for ( String path : List.of( "/etc/hosts", "~/.ssh/id_rsa", "HELIX1-../../etc/hosts", "HELIXACT-a b/../c", "HELIX1-abc/def", "HELIXACT-abc.def" ) ) {
      assertEquals( 400, resource.request( key( path ) ).getStatus() );
      assertEquals( 400, resource.activation( code( path ) ).getStatus() );
    }
    assertTrue( installer.received.isEmpty() );
  }

  @Test
  public void malformedOrHugeBodiesAre400() throws Exception {
    assertEquals( 400, resource.request( null ).getStatus() );
    assertEquals( 400, resource.request( "not json" ).getStatus() );
    assertEquals( 400, resource.request( "{\"key\": 42}" ).getStatus() );
    assertEquals( 400, resource.request( "{\"key\": \"  \"}" ).getStatus() );
    assertEquals( 400, resource.activation( code( ACTIVATION + "A".repeat( LicenseInstallResource.MAX_BODY ) ) ).getStatus() );
    assertTrue( installer.received.isEmpty() );
  }

  @Test
  public void refusalsNeverEchoWhatWasSent() throws Exception {
    String secretish = "HELIX1-c2VjcmV0" + "!";
    String answer = (String) resource.request( key( secretish ) ).getEntity();
    assertFalse( answer.contains( "c2VjcmV0" ) );
  }

  @Test
  public void withoutAdministerSecurityEverythingIs403BeforeAnythingElse() throws Exception {
    admin = false;
    noLibrary = true;
    assertEquals( 403, resource.pending().getStatus() );
    assertEquals( 403, resource.cancel().getStatus() );
    assertEquals( 403, resource.request( "not json" ).getStatus() );
    assertEquals( 403, resource.activation( code( ACTIVATION ) ).getStatus() );
    verify( log, never() ).record( any() );
  }

  @Test
  public void withoutTheLicenseLibraryItIs503() throws Exception {
    noLibrary = true;
    assertEquals( 503, resource.pending().getStatus() );
    assertEquals( 503, resource.request( key( KEY ) ).getStatus() );
    assertEquals( 503, resource.activation( code( ACTIVATION ) ).getStatus() );
  }

  // --- CWDI-536: check the portal for a newer revision now ------------------------------------------------------------

  @Test
  public void theUpdateCheckNeedsAdministerSecurityAndTheLicenseLibrary() throws Exception {
    admin = false;
    assertEquals( 403, resource.updateCheck().getStatus() );
    admin = true;
    noLibrary = true;
    assertEquals( 503, resource.updateCheck().getStatus() );
    noLibrary = false;
    assertEquals( "before start-up configured the updater", 503, resource.updateCheck().getStatus() );
  }

  @Test
  public void theUpdateCheckAnswersWhatItDid() throws Exception {
    updates = new com.crosswalkdata.helix.license.HelixLicenseUpdates( Optional::empty, () -> null, () -> installer,
      java.net.http.HttpClient.newHttpClient(), r -> { } );
    Response r = resource.updateCheck();
    assertEquals( 200, r.getStatus() );
    JsonNode b = body( r );
    assertEquals( "NOT_LINKED", b.path( "outcome" ).asText() );
    assertTrue( b.has( "license" ) );
  }
}
