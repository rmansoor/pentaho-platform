/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SsoSettingsResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private Path path;
  private SsoSettings live;
  private final AtomicBoolean admin = new AtomicBoolean( true );
  private final Map<String, SsoSettingsResource.Fetched> documents = new HashMap<>();
  private SsoSettingsResource resource;

  @Before
  public void setUp() throws Exception {
    path = folder.newFile( "sso.properties" ).toPath();
    Files.writeString( path, String.join( "\n",
      "# comment kept",
      "sso.registrations=kc",
      "sso.registration.kc.display-name=Company",
      "sso.registration.kc.issuer-uri=https://idp.example.com/realms/helix",
      "sso.registration.kc.client-id=helix",
      "sso.registration.kc.client-secret=very-secret-value",
      "sso.registration.kc.bearer-audience=helix",
      "sso.registration.kc.service-account.robot=svc",
      "sso.link.kc=suzy",
      "sso.role-map.helix-admins=Administrator",
      "sso.default-role=Authenticated",
      "sso.reserved-user-names=admin,breakglass",
      "" ), StandardCharsets.UTF_8 );
    SsoSettingsFile file = new SsoSettingsFile( path, n -> n.equals( "NEW_SECRET" ) ? "from-env" : null, SsoSettingsResourceTest::decrypt );
    live = new SsoSettings( file.read().properties(), n -> null, SsoSettingsResourceTest::decrypt );
    resource = new SsoSettingsResource( live, file, admin::get,
      uri -> documents.getOrDefault( uri.toString(), new SsoSettingsResource.Fetched( null, "cannot reach " + uri.getHost() ) ),
      SsoSettingsResourceTest::encrypt );
  }

  /** A stand-in for the platform's password service: reversible, and visibly not the plain text. */
  private static String encrypt( String plain ) {
    return "ENC:" + new StringBuilder( plain ).reverse();
  }

  private static String decrypt( String value ) {
    if ( value.equals( "ENC:broken" ) ) {
      throw new IllegalStateException( "bad padding" );
    }
    return new StringBuilder( value.substring( 4 ) ).reverse().toString();
  }

  private static JsonNode body( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  @Test
  public void getNeverReturnsTheSecret() throws Exception {
    Response r = resource.get();
    assertEquals( 200, r.getStatus() );
    String text = (String) r.getEntity();
    assertFalse( text, text.contains( "very-secret-value" ) );
    JsonNode reg = body( r ).path( "registrations" ).get( 0 );
    assertEquals( "kc", reg.path( "id" ).asText() );
    assertEquals( "value", reg.path( "secret" ).path( "kind" ).asText() );
    assertEquals( 1, reg.path( "serviceAccounts" ).asInt() );
    assertEquals( "Administrator", body( r ).path( "roleMap" ).get( 0 ).path( "roles" ).get( 0 ).asText() );
  }

  @Test
  public void showOnSignInIsSavedOnlyWhenHiddenAndAnOlderScreenLeavesItAlone() throws Exception {
    assertTrue( body( resource.get() ).path( "registrations" ).get( 0 ).path( "showOnSignIn" ).asBoolean() );

    String version = body( resource.get() ).path( "version" ).asText();
    JsonNode out = body( resource.put( null, save( version, "{\"kind\":\"keep\"}" ).replace( "\"displayName\":", "\"showOnSignIn\":false,\"displayName\":" ) ) );
    assertTrue( out.path( "problem" ).asText(), out.path( "saved" ).asBoolean() );
    assertTrue( Files.readString( path ).contains( "sso.registration.kc.show-on-sign-in=false" ) );
    assertFalse( out.path( "registrations" ).get( 0 ).path( "showOnSignIn" ).asBoolean() );
    assertFalse( live.showOnSignIn( "kc" ) );

    // a screen that knows nothing of it keeps what the file says
    out = body( resource.put( null, save( out.path( "version" ).asText(), "{\"kind\":\"keep\"}" ) ) );
    assertTrue( out.path( "saved" ).asBoolean() );
    assertTrue( Files.readString( path ).contains( "sso.registration.kc.show-on-sign-in=false" ) );

    // shown again: the key goes, shown being the default
    out = body( resource.put( null, save( out.path( "version" ).asText(), "{\"kind\":\"keep\"}" ).replace( "\"displayName\":", "\"showOnSignIn\":true,\"displayName\":" ) ) );
    assertTrue( out.path( "saved" ).asBoolean() );
    assertFalse( Files.readString( path ).contains( "show-on-sign-in" ) );
    assertTrue( live.showOnSignIn( "kc" ) );
  }

  /** CWBA-1389: the setting is shown, saved, kept when an older screen leaves it out, and each change is audited. */
  @Test
  public void requireMappedGroupIsSavedAndEachChangeIsAudited() throws Exception {
    com.crosswalkdata.platform.api.audit.IAuditLog log = org.mockito.Mockito.mock( com.crosswalkdata.platform.api.audit.IAuditLog.class );
    try ( org.mockito.MockedStatic<org.pentaho.platform.engine.core.system.PentahoSystem> system =
            org.mockito.Mockito.mockStatic( org.pentaho.platform.engine.core.system.PentahoSystem.class ) ) {
      system.when( () -> org.pentaho.platform.engine.core.system.PentahoSystem.get(
        com.crosswalkdata.platform.api.audit.IAuditLog.class ) ).thenReturn( log );
      assertFalse( body( resource.get() ).path( "registrations" ).get( 0 ).path( "requireMappedGroup" ).asBoolean() );

      String version = body( resource.get() ).path( "version" ).asText();
      JsonNode out = body( resource.put( null, save( version, "{\"kind\":\"keep\"}" )
        .replace( "\"displayName\":", "\"requireMappedGroup\":true,\"displayName\":" ) ) );
      assertTrue( out.path( "problem" ).asText(), out.path( "saved" ).asBoolean() );
      assertTrue( Files.readString( path ).contains( "sso.registration.kc.require-mapped-group=true" ) );
      assertTrue( out.path( "registrations" ).get( 0 ).path( "requireMappedGroup" ).asBoolean() );
      assertTrue( live.registration( "kc" ).requireMappedGroup );

      // an older screen that doesn't send it keeps what the file says, and nothing changed means nothing audited
      out = body( resource.put( null, save( out.path( "version" ).asText(), "{\"kind\":\"keep\"}" ) ) );
      assertTrue( out.path( "saved" ).asBoolean() );
      assertTrue( Files.readString( path ).contains( "sso.registration.kc.require-mapped-group=true" ) );

      out = body( resource.put( null, save( out.path( "version" ).asText(), "{\"kind\":\"keep\"}" )
        .replace( "\"displayName\":", "\"requireMappedGroup\":false,\"displayName\":" ) ) );
      assertTrue( out.path( "saved" ).asBoolean() );
      assertFalse( Files.readString( path ).contains( "require-mapped-group" ) );
      assertFalse( live.registration( "kc" ).requireMappedGroup );

      org.mockito.ArgumentCaptor<com.crosswalkdata.platform.api.audit.AuditEvent> events =
        org.mockito.ArgumentCaptor.forClass( com.crosswalkdata.platform.api.audit.AuditEvent.class );
      org.mockito.Mockito.verify( log, org.mockito.Mockito.times( 2 ) ).record( events.capture() );
      com.crosswalkdata.platform.api.audit.AuditEvent on = events.getAllValues().get( 0 );
      assertEquals( com.crosswalkdata.platform.api.audit.AuditEvent.SECURITY, on.getType() );
      assertEquals( "single sign-on provider kc", on.getTarget() );
      assertEquals( "only users whose groups give a role may sign in: on (was off)", on.getDetail() );
      assertEquals( "only users whose groups give a role may sign in: off (was on)", events.getAllValues().get( 1 ).getDetail() );
    }
  }

  private void withAKeyFile() throws Exception {
    Files.writeString( path, Files.readString( path ).replace( "sso.registration.kc.client-secret=very-secret-value",
      "sso.registration.kc.client-auth=private_key_jwt\nsso.registration.kc.client-key=/secret/place/kc.p12\n"
        + "sso.registration.kc.client-key-password=very-secret-value\nsso.registration.kc.client-key-id=kid-1" ) );
  }

  private static String save( String version, String secret ) {
    return "{\"version\":\"" + version + "\",\"registrations\":[{\"id\":\"kc\",\"displayName\":\"New name\",\"issuerUri\":"
      + "\"https://idp.example.com/realms/helix\",\"clientId\":\"helix\",\"bearerAudience\":\"helix\",\"secret\":" + secret
      + "}],\"roleMap\":[],\"defaultRole\":\"Authenticated\",\"autoRedirect\":false}";
  }

  @Test
  public void aPrivateKeyIsNamedOnlyAsSuchAndKeptOnSave() throws Exception {
    withAKeyFile();
    String text = (String) resource.get().getEntity();
    for ( String told : List.of( "very-secret-value", "/secret/place", "kc.p12", "kid-1" ) ) {
      assertFalse( text, text.contains( told ) );
    }
    JsonNode secret = JSON.readTree( text ).path( "registrations" ).get( 0 ).path( "secret" );
    assertEquals( "{\"kind\":\"key\"}", secret.toString() );

    JsonNode out = body( resource.put( null, save( JSON.readTree( text ).path( "version" ).asText(), "{\"kind\":\"keep\"}" ) ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertFalse( out.toString().contains( "very-secret-value" ) );
    assertEquals( "/secret/place/kc.p12", live.registration( "kc" ).clientKey.path );
    assertEquals( "very-secret-value", live.registration( "kc" ).clientKey.password );
    assertTrue( Files.readString( path ).contains( "sso.registration.kc.client-key-id=kid-1" ) );
  }

  @Test
  public void aSecretChosenOnTheScreenReplacesThePrivateKey() throws Exception {
    withAKeyFile();
    String version = body( resource.get() ).path( "version" ).asText();
    JsonNode out = body( resource.put( null, save( version, "{\"kind\":\"env\",\"env\":\"NEW_SECRET\"}" ) ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertEquals( "from-env", live.registration( "kc" ).clientSecret );
    org.junit.Assert.assertNull( live.registration( "kc" ).clientKey );
    assertFalse( Files.readString( path ).contains( "client-key" ) );
    assertFalse( Files.readString( path ).contains( "client-auth" ) );
  }

  @Test
  public void nonAdministratorsAreRefused() throws Exception {
    admin.set( false );
    assertEquals( 403, resource.get().getStatus() );
    assertEquals( 403, resource.put( null, "{}" ).getStatus() );
    assertEquals( 403, resource.test( null, "{\"issuerUri\":\"https://idp.example.com\"}" ).getStatus() );
  }

  @Test
  public void saveAddsAProviderMapsRolesAndAppliesAtOnce() throws Exception {
    AtomicInteger changed = new AtomicInteger();
    live.onChange( changed::incrementAndGet );
    String version = body( resource.get() ).path( "version" ).asText();
    String put = "{\"version\":\"" + version + "\",\"registrations\":["
      + "{\"id\":\"kc\",\"displayName\":\"Company\",\"issuerUri\":\"https://idp.example.com/realms/helix\",\"clientId\":\"helix\",\"bearerAudience\":\"helix\","
      + "\"scopes\":[\"openid\",\"profile\"],\"secret\":{\"kind\":\"keep\"}},"
      + "{\"id\":\"entra\",\"displayName\":\"Microsoft\",\"issuerUri\":\"https://login.example.com/v2.0\",\"clientId\":\"abc\","
      + "\"scopes\":[\"openid\"],\"bearerAudience\":\"api://helix\",\"secret\":{\"kind\":\"env\",\"env\":\"NEW_SECRET\"}}],"
      + "\"roleMap\":[{\"group\":\"helix-admins\",\"roles\":[\"Administrator\"]},{\"group\":\"data team\",\"roles\":[\"Report Author\",\"Business Analyst\"]}],"
      + "\"defaultRole\":\"Authenticated\",\"autoRedirect\":false}";
    Response r = resource.put( null, put );
    assertEquals( 200, r.getStatus() );
    JsonNode out = body( r );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertEquals( 1, changed.get() );
    assertEquals( List.of( "kc", "entra" ), live.registrations().stream().map( x -> x.id ).toList() );
    assertEquals( "from-env", live.registration( "entra" ).clientSecret );
    assertEquals( "very-secret-value", live.registration( "kc" ).clientSecret );
    assertEquals( "api://helix", live.registration( "entra" ).bearerAudience );
    assertEquals( List.of( "Report Author", "Business Analyst" ), live.roleMap().get( "data team" ) );

    String text = Files.readString( path );
    assertTrue( text.contains( "# comment kept" ) );
    assertTrue( text.contains( "sso.registration.kc.service-account.robot=svc" ) );
    assertTrue( text.contains( "sso.reserved-user-names=admin,breakglass" ) );
    assertTrue( text.contains( "sso.registration.entra.client-secret=env:NEW_SECRET" ) );
    assertFalse( out.toString().contains( "very-secret-value" ) );
  }

  @Test
  public void removingAProviderRemovesItsSettingsAndLinks() throws Exception {
    String version = body( resource.get() ).path( "version" ).asText();
    Response r = resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":[],\"roleMap\":[],"
      + "\"defaultRole\":\"Authenticated\",\"autoRedirect\":false}" );
    assertTrue( body( r ).path( "saved" ).asBoolean() );
    String text = Files.readString( path );
    assertFalse( text, text.contains( "sso.registration.kc" ) );
    assertFalse( text, text.contains( "sso.link.kc" ) );
    assertFalse( text, text.contains( "sso.role-map" ) );
    assertTrue( live.registrations().isEmpty() );
  }

  @Test
  public void aMistakeIsReportedAndNothingIsWritten() throws Exception {
    String before = Files.readString( path );
    String version = body( resource.get() ).path( "version" ).asText();
    JsonNode out = body( resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":["
      + "{\"id\":\"kc\",\"issuerUri\":\"https://idp.example.com/realms/helix\",\"clientId\":\"helix\",\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}},"
      + "{\"id\":\"two\",\"issuerUri\":\"https://idp.example.com/two\",\"clientId\":\"helix\",\"secret\":{\"kind\":\"none\"}}],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\",\"autoRedirect\":true}" ) );
    assertFalse( out.path( "saved" ).asBoolean() );
    assertTrue( out.path( "problem" ).asText(), out.path( "problem" ).asText().contains( "auto-redirect" ) );

    out = body( resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":["
      + "{\"id\":\"new\",\"issuerUri\":\"https://idp.example.com/n\",\"clientId\":\"helix\",\"secret\":{\"kind\":\"env\",\"env\":\"UNSET\"}}],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\",\"autoRedirect\":false}" ) );
    assertFalse( out.path( "saved" ).asBoolean() );
    assertTrue( out.path( "problem" ).asText(), out.path( "problem" ).asText().contains( "UNSET" ) );

    out = body( resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":["
      + "{\"id\":\"new\",\"issuerUri\":\"https://idp.example.com/n\",\"clientId\":\"helix\",\"secret\":{\"kind\":\"keep\"}}],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\",\"autoRedirect\":false}" ) );
    assertFalse( out.path( "saved" ).asBoolean() );

    assertEquals( before, Files.readString( path ) );
    assertEquals( List.of( "kc" ), live.registrations().stream().map( x -> x.id ).toList() );
  }

  @Test
  public void aStaleVersionIsAConflict() throws Exception {
    Response r = resource.put( null, "{\"version\":\"old\",\"registrations\":[],\"roleMap\":[],\"defaultRole\":\"Authenticated\"}" );
    assertEquals( 409, r.getStatus() );
  }

  @Test
  public void malformedRequestsAreBadRequests() throws Exception {
    assertEquals( 400, resource.put( null, "not json" ).getStatus() );
    assertEquals( 400, resource.put( null, "{\"registrations\":[]}" ).getStatus() );
    assertEquals( 400, resource.test( null, "{\"issuerUri\":\"file:///etc/passwd\"}" ).getStatus() );
  }

  @Test
  public void testConnectionReportsEachCheck() throws Exception {
    String issuer = "https://idp.example.com/realms/helix";
    documents.put( issuer + "/.well-known/openid-configuration", new SsoSettingsResource.Fetched( JSON.readTree(
      "{\"issuer\":\"" + issuer + "\",\"authorization_endpoint\":\"" + issuer + "/auth\",\"token_endpoint\":\"" + issuer
        + "/token\",\"jwks_uri\":\"" + issuer + "/certs\"}" ), null ) );
    documents.put( issuer + "/certs", new SsoSettingsResource.Fetched( JSON.readTree( "{\"keys\":[{},{}]}" ), null ) );
    JsonNode out = body( resource.test( null, "{\"issuerUri\":\"" + issuer + "\"}" ) );
    assertTrue( out.toString(), out.path( "ok" ).asBoolean() );
    assertEquals( 4, out.path( "checks" ).size() );
    assertEquals( "2 keys", out.path( "checks" ).get( 3 ).path( "detail" ).asText() );

    out = body( resource.test( null, "{\"issuerUri\":\"" + issuer + "/\"}" ) );
    assertFalse( out.path( "ok" ).asBoolean() );

    out = body( resource.test( null, "{\"issuerUri\":\"https://down.example.com\"}" ) );
    assertFalse( out.path( "ok" ).asBoolean() );
    assertEquals( 1, out.path( "checks" ).size() );
    assertEquals( "discovery", out.path( "checks" ).get( 0 ).path( "id" ).asText() );
    assertTrue( out.path( "checks" ).get( 0 ).path( "detail" ).asText().contains( "down.example.com" ) );
  }

  @Test
  public void rolesFollowTheSavedMap() throws Exception {
    RoleMapper mapper = new RoleMapper( live );
    assertEquals( List.of( "Administrator", "Authenticated" ), List.copyOf( mapper.map( List.of( "helix-admins" ) ) ) );
    String version = body( resource.get() ).path( "version" ).asText();
    resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":[{\"id\":\"kc\",\"issuerUri\":"
      + "\"https://idp.example.com/realms/helix\",\"clientId\":\"helix\",\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}],"
      + "\"roleMap\":[{\"group\":\"helix-admins\",\"roles\":[\"Power User\"]}],\"defaultRole\":\"Everyone\"}" );
    assertEquals( List.of( "Power User", "Everyone" ), List.copyOf( mapper.map( List.of( "helix-admins" ) ) ) );
  }

  @Test
  public void signInMethodsArePublishedAgainAfterASave() throws Exception {
    List<String> published = new java.util.ArrayList<>();
    AtomicInteger removed = new AtomicInteger();
    new SsoAuthenticationMethods( live, m -> {
      published.add( m.getId() );
      return removed::incrementAndGet;
    } );
    String version = body( resource.get() ).path( "version" ).asText();
    resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":["
      + "{\"id\":\"kc\",\"issuerUri\":\"https://idp.example.com/realms/helix\",\"clientId\":\"helix\",\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}},"
      + "{\"id\":\"two\",\"issuerUri\":\"https://idp.example.com/two\",\"clientId\":\"helix\",\"secret\":{\"kind\":\"none\"}}],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\"}" );
    assertEquals( List.of( "kc", "kc", "two" ), published );
    assertEquals( 1, removed.get() );
  }

  @Test
  public void anEnteredSecretIsStoredEncryptedAndUsedDecrypted() throws Exception {
    String version = body( resource.get() ).path( "version" ).asText();
    JsonNode out = body( resource.put( null, "{\"version\":\"" + version + "\",\"registrations\":[{\"id\":\"kc\",\"issuerUri\":"
      + "\"https://idp.example.com/realms/helix\",\"clientId\":\"helix\",\"bearerAudience\":\"helix\","
      + "\"secret\":{\"kind\":\"value\",\"value\":\"typed-in-secret\"}}],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\"}" ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    String text = Files.readString( path );
    assertFalse( text, text.contains( "typed-in-secret" ) );
    assertTrue( text, text.contains( "sso.registration.kc.client-secret=ENC:terces-ni-depyt" ) );
    assertEquals( "typed-in-secret", live.registration( "kc" ).clientSecret );
    assertEquals( "value", body( resource.get() ).path( "registrations" ).get( 0 ).path( "secret" ).path( "kind" ).asText() );
  }

  @Test
  public void aSecretThatCannotBeDecryptedIsReported() throws Exception {
    java.util.Properties p = SsoSettingsFile.parse( Files.readString( path ) );
    p.setProperty( "sso.registration.kc.client-secret", "ENC:broken" );
    try {
      new SsoSettings( p, n -> null, SsoSettingsResourceTest::decrypt );
      org.junit.Assert.fail();
    } catch ( IllegalStateException e ) {
      assertEquals( "sso.properties: sso.registration.kc.client-secret is encrypted (ENC:) but cannot be decrypted", e.getMessage() );
    }
  }

  @Test
  public void requestsABrowserMarksAsCrossSiteAreRefused() throws Exception {
    String version = body( resource.get() ).path( "version" ).asText();
    String put = "{\"version\":\"" + version + "\",\"registrations\":[],\"roleMap\":[],\"defaultRole\":\"Authenticated\"}";
    assertEquals( 403, resource.put( "cross-site", put ).getStatus() );
    assertEquals( 403, resource.put( "same-site", put ).getStatus() );
    assertEquals( 403, resource.test( "cross-site", "{\"issuerUri\":\"https://idp.example.com\"}" ).getStatus() );
    assertEquals( List.of( "kc" ), live.registrations().stream().map( x -> x.id ).toList() );
    assertEquals( 200, resource.put( "same-origin", put ).getStatus() );
  }

  @Test
  public void redirectsAreFollowedOnlyOnTheSameServer() {
    assertTrue( SsoSettingsResource.sameServer( java.net.URI.create( "https://idp.example.com/a" ), java.net.URI.create( "https://IDP.example.com/b" ) ) );
    assertFalse( SsoSettingsResource.sameServer( java.net.URI.create( "https://idp.example.com/a" ), java.net.URI.create( "https://169.254.169.254/latest" ) ) );
    assertFalse( SsoSettingsResource.sameServer( java.net.URI.create( "https://idp.example.com/a" ), java.net.URI.create( "http://idp.example.com/a" ) ) );
    assertFalse( SsoSettingsResource.sameServer( java.net.URI.create( "https://idp.example.com/a" ), java.net.URI.create( "https://idp.example.com:8443/a" ) ) );
  }

  @Test
  public void testResultsNeverCarryTheFetchedDocument() throws Exception {
    String issuer = "https://idp.example.com/realms/helix";
    documents.put( issuer + "/.well-known/openid-configuration", new SsoSettingsResource.Fetched( JSON.readTree(
      "{\"issuer\":\"<internal page title>\",\"secretField\":\"do-not-echo\"}" ), null ) );
    String out = (String) resource.test( null, "{\"issuerUri\":\"" + issuer + "\"}" ).getEntity();
    assertFalse( out, out.contains( "internal page" ) );
    assertFalse( out, out.contains( "do-not-echo" ) );
    assertTrue( out, out.contains( "another issuer" ) );
  }

  @Test
  public void aProviderPresetShowsItsIssuerAndKeepsFollowingThePreset() throws Exception {
    Files.writeString( path, String.join( "\n",
      "sso.registrations=ms",
      "sso.registration.ms.provider=entra",
      "sso.registration.ms.tenant=organizations",
      "sso.registration.ms.allowed-tenants=*",
      "sso.registration.ms.client-id=helix",
      "sso.registration.ms.client-secret=env:NEW_SECRET",
      "sso.registration.ms.user-name-claim=upn",
      "" ), StandardCharsets.UTF_8 );
    JsonNode got = body( resource.get() );
    JsonNode reg = got.path( "registrations" ).get( 0 );
    assertEquals( "https://login.microsoftonline.com/organizations/v2.0", reg.path( "issuerUri" ).asText() );
    assertEquals( "entra", reg.path( "provider" ).asText() );

    // the screen sends the issuer back unchanged: the file keeps the preset, not a copied issuer
    String put = "{\"version\":\"" + got.path( "version" ).asText() + "\",\"registrations\":["
      + "{\"id\":\"ms\",\"displayName\":\"Microsoft\",\"issuerUri\":\"https://login.microsoftonline.com/organizations/v2.0\","
      + "\"clientId\":\"helix\",\"scopes\":[\"openid\"],\"secret\":{\"kind\":\"keep\"}}],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\",\"autoRedirect\":true}";
    JsonNode out = body( resource.put( null, put ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    String text = Files.readString( path );
    assertFalse( text, text.contains( "issuer-uri" ) );
    assertTrue( text, text.contains( "sso.registration.ms.tenant=organizations" ) );
    assertTrue( text, text.contains( "sso.registration.ms.user-name-claim=upn" ) );
    assertTrue( live.registration( "ms" ).entraMultiTenant() );
    assertEquals( "upn", live.registration( "ms" ).userNameClaim );
  }

  @Test
  public void testConnectionAcceptsEntrasMultiTenantIssuerTemplate() throws Exception {
    String issuer = "https://login.microsoftonline.com/organizations/v2.0";
    String base = "https://login.microsoftonline.com/organizations";
    documents.put( issuer + "/.well-known/openid-configuration", new SsoSettingsResource.Fetched( JSON.readTree(
      "{\"issuer\":\"https://login.microsoftonline.com/{tenantid}/v2.0\",\"authorization_endpoint\":\"" + base
        + "/oauth2/v2.0/authorize\",\"token_endpoint\":\"" + base + "/oauth2/v2.0/token\",\"jwks_uri\":\"" + base
        + "/discovery/v2.0/keys\"}" ), null ) );
    documents.put( base + "/discovery/v2.0/keys", new SsoSettingsResource.Fetched( JSON.readTree( "{\"keys\":[{}]}" ), null ) );
    JsonNode out = body( resource.test( null, "{\"issuerUri\":\"" + issuer + "\"}" ) );
    assertTrue( out.toString(), out.path( "ok" ).asBoolean() );
  }

  private String put( String version, String registration ) {
    return "{\"version\":\"" + version + "\",\"registrations\":[" + registration + "],"
      + "\"roleMap\":[],\"defaultRole\":\"Authenticated\",\"autoRedirect\":false}";
  }

  @Test
  public void getReturnsThePresetFieldsClaimsAndRestrictionsAsWritten() throws Exception {
    Files.writeString( path, String.join( "\n",
      "sso.registrations=ms",
      "sso.registration.ms.provider=azure",
      "sso.registration.ms.tenant=organizations",
      "sso.registration.ms.authority-host=login.microsoftonline.us",
      "sso.registration.ms.allowed-tenants=t1, t2",
      "sso.registration.ms.client-id=helix",
      "sso.registration.ms.groups-claim=roles",
      "sso.registration.ms.trust-unverified-email=true",
      "" ), StandardCharsets.UTF_8 );
    JsonNode reg = body( resource.get() ).path( "registrations" ).get( 0 );
    assertEquals( "entra", reg.path( "provider" ).asText() );
    assertTrue( reg.path( "issuerUriOverride" ).isNull() );
    assertEquals( "https://login.microsoftonline.us/organizations/v2.0", reg.path( "issuerUri" ).asText() );
    assertEquals( "organizations", reg.path( "preset" ).path( "tenant" ).asText() );
    assertEquals( "login.microsoftonline.us", reg.path( "preset" ).path( "authorityHost" ).asText() );
    assertTrue( reg.path( "preset" ).path( "domain" ).isNull() );
    assertTrue( reg.path( "userNameClaim" ).isNull() );
    assertEquals( "preferred_username", reg.path( "effectiveUserNameClaim" ).asText() );
    assertEquals( "roles", reg.path( "groupsClaim" ).asText() );
    assertEquals( "[\"t1\",\"t2\"]", reg.path( "allowedTenants" ).toString() );
    assertEquals( "[]", reg.path( "allowedDomains" ).toString() );
    assertTrue( reg.path( "trustUnverifiedEmail" ).asBoolean() );
  }

  private static final String T1 = "72f988bf-86f1-41af-91ab-2d7cd011db47";
  private static final String T2 = "0a0a0a0a-0000-4000-8000-00000000000a";

  private void severalTenants() throws Exception {
    Files.writeString( path, String.join( "\n",
      "sso.registrations=ms",
      "sso.registration.ms.provider=entra",
      "sso.registration.ms.tenant=organizations",
      "sso.registration.ms.client-id=helix",
      "sso.registration.ms.allowed-tenants=" + T1 + "," + T2,
      "sso.registration.ms.tenant-domains." + T1.toUpperCase() + "=example.com, example.de",
      "sso.registration.ms.tenant-domains." + T2 + "=partner.example",
      "sso.registration.ms.allow-unlisted-domains=true",
      "sso.registration.ms.admin-tenants=" + T1,
      "sso.registration.ms.tenant-role-map." + T2 + ".authors=Report Author",
      "sso.registration.ms.tenant-role-map." + T2.toUpperCase() + ".readers=Business Analyst",
      "sso.registration.ms.graph-groups=true",
      "" ), StandardCharsets.UTF_8 );
  }

  private JsonNode saveMs( String extra ) throws Exception {
    String version = body( resource.get() ).path( "version" ).asText();
    return body( resource.put( null, put( version, "{\"id\":\"ms\",\"provider\":\"entra\",\"issuerUri\":null,"
      + "\"preset\":{\"tenant\":\"organizations\"},\"allowedDomains\":[],\"allowedTenants\":[\"" + T1 + "\",\"" + T2 + "\"],"
      + "\"clientId\":\"helix\",\"scopes\":[\"openid\",\"profile\"]," + extra + "\"secret\":{\"kind\":\"keep\"}}" ) ) );
  }

  @Test
  public void tenantDomainsAreShownAndSaved() throws Exception {
    severalTenants();
    JsonNode reg = body( resource.get() ).path( "registrations" ).get( 0 );
    assertEquals( 2, reg.path( "tenantDomains" ).size() );
    JsonNode first = reg.path( "tenantDomains" ).get( 1 );
    assertEquals( T1.toUpperCase(), first.path( "tenant" ).asText() );
    assertEquals( "[\"example.com\",\"example.de\"]", first.path( "domains" ).toString() );
    assertTrue( reg.path( "allowUnlistedDomains" ).asBoolean() );
    assertEquals( "one tenant, written in two ways", 1, reg.path( "tenantRoleMaps" ).asInt() );

    JsonNode out = saveMs( "\"tenantDomains\":[{\"tenant\":\" " + T1.toUpperCase() + "\",\"domains\":[\"new.example\",\" \"]}],"
      + "\"allowUnlistedDomains\":false," );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertEquals( java.util.Map.of( "new.example", T1 ), live.registration( "ms" ).tenantDomains );
    assertFalse( live.registration( "ms" ).allowUnlistedDomains );
    String text = Files.readString( path );
    assertFalse( text, text.contains( "example.de" ) || text.contains( "partner.example" ) || text.contains( "allow-unlisted" ) );
    // what the screen doesn't show stays as written
    for ( String kept : List.of( "admin-tenants=" + T1, "tenant-role-map." + T2 + ".authors=Report Author",
      "tenant-role-map." + T2.toUpperCase() + ".readers=Business Analyst", "graph-groups=true" ) ) {
      assertTrue( kept, text.contains( "sso.registration.ms." + kept ) );
    }
  }

  @Test
  public void aScreenThatDoesNotShowTenantDomainsKeepsThem() throws Exception {
    severalTenants();
    JsonNode out = saveMs( "" );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertEquals( 3, live.registration( "ms" ).tenantDomains.size() );
    assertTrue( live.registration( "ms" ).allowUnlistedDomains );
  }

  @Test
  public void mistakesInTenantDomainsAreNamedAndNothingIsSaved() throws Exception {
    severalTenants();
    String before = Files.readString( path );
    String good = "{\"tenant\":\"" + T1 + "\",\"domains\":[\"example.com\"]}";
    for ( String[] bad : new String[][] {
      { "{\"tenant\":\"contoso\",\"domains\":[\"example.com\"]}", "directory (tenant) ID" },
      { good + "," + good.replace( T1, T1.toUpperCase() ), "listed twice" },
      { "{\"tenant\":\"" + T1 + "\",\"domains\":[\" \"]}", "at least one domain" },
      { "{\"tenant\":\"" + T1 + "\",\"domains\":[\"a.com,b.com\"]}", "comma" },
      { "{\"tenant\":\"" + T1 + "\",\"domains\":[\"contoso\"]}", "not a domain name" },
      { good + "," + good.replace( T1, T2 ), "listed for two tenants" } } ) {
      JsonNode out = saveMs( "\"tenantDomains\":[" + bad[ 0 ] + "]," );
      assertFalse( out.toString(), out.path( "saved" ).asBoolean() );
      assertTrue( out.toString(), out.path( "problem" ).asText().contains( bad[ 1 ] ) );
    }
    assertEquals( before, Files.readString( path ) );
  }

  @Test
  public void aScreenThatNamesTheProviderOwnsThePresetSettings() throws Exception {
    String version = body( resource.get() ).path( "version" ).asText();
    // kc becomes a Google preset: its issuer-uri goes, the preset and its domain list come in
    JsonNode out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"provider\":\"google\",\"issuerUri\":null,"
      + "\"preset\":{\"tenant\":\"ignored\"},\"allowedDomains\":[\"example.com\",\" \"],\"allowedTenants\":[],"
      + "\"clientId\":\"g-client\",\"scopes\":[\"openid\",\"email\"],\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}" ) ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    String text = Files.readString( path );
    assertTrue( text, text.contains( "sso.registration.kc.provider=google" ) );
    assertTrue( text, text.contains( "sso.registration.kc.allowed-domains=example.com" ) );
    assertFalse( text, text.contains( "issuer-uri" ) );
    assertFalse( "Google has no tenant field: a stray one is not written", text.contains( ".tenant=" ) );
    assertTrue( "service accounts and links stay", text.contains( "service-account.robot=svc" ) && text.contains( "sso.link.kc=suzy" ) );
    assertEquals( "https://accounts.google.com", live.registration( "kc" ).issuerUri );
    assertEquals( "email", live.registration( "kc" ).userNameClaim );
    JsonNode reg = out.path( "registrations" ).get( 0 );
    assertEquals( "google", reg.path( "provider" ).asText() );
    assertEquals( "[\"example.com\"]", reg.path( "allowedDomains" ).toString() );

    // and back to a plain OpenID Connect provider: every preset setting is removed
    version = out.path( "version" ).asText();
    out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"provider\":\"oidc\",\"issuerUri\":\"https://idp.example.com/realms/helix\","
      + "\"userNameClaim\":\"upn\",\"clientId\":\"helix\",\"scopes\":[\"openid\"],\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}" ) ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    text = Files.readString( path );
    assertFalse( text, text.contains( "provider=" ) || text.contains( "allowed-domains" ) );
    assertTrue( text, text.contains( "sso.registration.kc.issuer-uri=https://idp.example.com/realms/helix" ) );
    assertEquals( "upn", live.registration( "kc" ).userNameClaim );
  }

  @Test
  public void aPresetMistakeIsReportedAndNothingIsWritten() throws Exception {
    String before = Files.readString( path );
    String version = body( resource.get() ).path( "version" ).asText();
    JsonNode out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"provider\":\"google\",\"clientId\":\"g\","
      + "\"scopes\":[\"openid\"],\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}" ) ) );
    assertFalse( out.path( "saved" ).asBoolean() );
    assertTrue( out.toString(), out.path( "problem" ).asText().contains( "allowed-domains is required for Google" ) );
    out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"provider\":\"entra\",\"clientId\":\"g\","
      + "\"scopes\":[\"openid\"],\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}" ) ) );
    assertTrue( out.toString(), out.path( "problem" ).asText().contains( "tenant is required" ) );
    out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"provider\":\"github\",\"clientId\":\"g\","
      + "\"scopes\":[\"openid\"],\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}" ) ) );
    assertTrue( out.toString(), out.path( "problem" ).asText().contains( "known kind of identity provider" ) );
    out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"provider\":\"google\",\"allowedDomains\":[\"a.com,b.com\"],"
      + "\"clientId\":\"g\",\"scopes\":[\"openid\"],\"bearerAudience\":\"helix\",\"secret\":{\"kind\":\"keep\"}}" ) ) );
    assertTrue( out.toString(), out.path( "problem" ).asText().contains( "cannot contain a comma" ) );
    assertEquals( before, Files.readString( path ) );
  }

  @Test
  public void testConnectionWorksOutAPresetsIssuer() throws Exception {
    String issuer = "https://example.okta.com/oauth2/default";
    documents.put( issuer + "/.well-known/openid-configuration", new SsoSettingsResource.Fetched( JSON.readTree(
      "{\"issuer\":\"" + issuer + "\",\"authorization_endpoint\":\"" + issuer + "/v1/authorize\",\"token_endpoint\":\"" + issuer
        + "/v1/token\",\"jwks_uri\":\"" + issuer + "/v1/keys\"}" ), null ) );
    documents.put( issuer + "/v1/keys", new SsoSettingsResource.Fetched( JSON.readTree( "{\"keys\":[{}]}" ), null ) );
    JsonNode out = body( resource.test( null,
      "{\"provider\":\"okta\",\"preset\":{\"domain\":\"example.okta.com\",\"authorizationServer\":\"default\"}}" ) );
    assertTrue( out.toString(), out.path( "ok" ).asBoolean() );
    assertEquals( issuer, out.path( "issuer" ).asText() );

    // a missing or unsafe preset field is a failed check, and nothing is fetched
    out = body( resource.test( null, "{\"provider\":\"okta\",\"preset\":{\"domain\":\"https://evil/x\"}}" ) );
    assertFalse( out.path( "ok" ).asBoolean() );
    assertTrue( out.toString(), out.path( "checks" ).get( 0 ).path( "detail" ).asText().contains( "must be a host name" ) );
    out = body( resource.test( null, "{\"provider\":\"entra\",\"preset\":{}}" ) );
    assertTrue( out.toString(), out.path( "checks" ).get( 0 ).path( "detail" ).asText().contains( "tenant is required" ) );
  }

  @Test
  public void eachProviderHasItsOwnRoleMapRowsOnTheScreen() throws Exception {
    Files.writeString( path, String.join( "\n",
      "sso.registrations=kc",
      "sso.registration.kc.issuer-uri=https://idp.example.com/realms/helix",
      "sso.registration.kc.client-id=helix",
      "sso.registration.kc.role-map.old-group=Power User",
      "sso.role-map.helix-admins=Administrator",
      "" ), StandardCharsets.UTF_8 );
    JsonNode got = body( resource.get() );
    JsonNode reg = got.path( "registrations" ).get( 0 );
    assertEquals( "[{\"group\":\"old-group\",\"roles\":[\"Power User\"]}]", reg.path( "roleMap" ).toString() );
    assertEquals( "helix-admins", got.path( "roleMap" ).get( 0 ).path( "group" ).asText() );

    // the screen replaces kc's rows: a row not sent is removed; the global map is kept as sent
    String put = put( got.path( "version" ).asText(), "{\"id\":\"kc\",\"issuerUri\":\"https://idp.example.com/realms/helix\","
      + "\"clientId\":\"helix\",\"scopes\":[\"openid\"],\"secret\":{\"kind\":\"none\"},"
      + "\"roleMap\":[{\"group\":\"kc admins\",\"roles\":[\"Administrator\",\"Power User\"]}]}" )
      .replace( "\"roleMap\":[],", "\"roleMap\":[{\"group\":\"helix-admins\",\"roles\":[\"Administrator\"]}]," );
    JsonNode out = body( resource.put( null, put ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    String text = Files.readString( path );
    assertFalse( text, text.contains( "old-group" ) );
    assertTrue( text, text.contains( "sso.registration.kc.role-map.kc\\ admins=Administrator,Power User" ) );
    assertTrue( text, text.contains( "sso.role-map.helix-admins=Administrator" ) );
    assertEquals( List.of( "Administrator", "Power User" ), live.roleMapFor( "kc" ).get( "kc admins" ) );

    // a mistake in a provider's rows names the provider, and nothing is written
    String before = Files.readString( path );
    out = body( resource.put( null, put( out.path( "version" ).asText(), "{\"id\":\"kc\",\"issuerUri\":\"https://idp.example.com/realms/helix\","
      + "\"clientId\":\"helix\",\"scopes\":[\"openid\"],\"secret\":{\"kind\":\"none\"},"
      + "\"roleMap\":[{\"group\":\"g\",\"roles\":[]}]}" ) ) );
    assertEquals( "Choose at least one role for the group 'g' for 'kc'.", out.path( "problem" ).asText() );
    assertEquals( before, Files.readString( path ) );
  }

  @Test
  public void removingAProviderRemovesItsRoleMap() throws Exception {
    Files.writeString( path, String.join( "\n",
      "sso.registrations=kc,other",
      "sso.registration.kc.issuer-uri=https://idp.example.com/realms/helix",
      "sso.registration.kc.client-id=helix",
      "sso.registration.other.issuer-uri=https://idp.example.com/realms/other",
      "sso.registration.other.client-id=helix",
      "sso.registration.other.role-map.x=Administrator",
      "" ), StandardCharsets.UTF_8 );
    String version = body( resource.get() ).path( "version" ).asText();
    JsonNode out = body( resource.put( null, put( version, "{\"id\":\"kc\",\"issuerUri\":\"https://idp.example.com/realms/helix\","
      + "\"clientId\":\"helix\",\"scopes\":[\"openid\"],\"secret\":{\"kind\":\"none\"}}" ) ) );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertFalse( Files.readString( path ).contains( "role-map.x" ) );
  }
}
