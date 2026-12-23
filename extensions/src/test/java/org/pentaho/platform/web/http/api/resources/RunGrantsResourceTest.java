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


package org.pentaho.platform.web.http.api.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.grants.GrantScope;
import org.pentaho.helix.grants.GrantSignatures;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;
import org.pentaho.platform.plugin.services.grants.GrantScans;
import org.pentaho.platform.plugin.services.grants.RunGrantsTestAccess;
import org.pentaho.platform.plugin.services.grants.RunGrants;

/**
 * CWBA-624d: a worker binds its run's grant once, then gets the connections the grant covers as the run's owner;
 * everything else is refused, unknown, expired and revoked grants alike.
 */
public class RunGrantsResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PATH = "/pentaho/api/grants/v1/";

  private final AtomicLong now = new AtomicLong( Instant.parse( "2026-12-22T21:00:00Z" ).toEpochMilli() );
  private final Clock clock = new Clock() {
    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone( java.time.ZoneId zone ) {
      return this;
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli( now.get() );
    }
  };
  private RunGrants grants;
  private RunGrantsResource resource;
  private final List<String> asOwner = new ArrayList<>();
  private KeyPair key;
  private String address = "10.1.1.1";
  private int nonce;

  @Before
  public void setUp() throws Exception {
    grants = RunGrantsTestAccess.create( clock, Duration.ofHours( 24 ) );
    RunGrantsResource.CALLS.clear();
    resource = new RunGrantsResource( grants, ( owner, connector, name ) -> {
      asOwner.add( owner + ":" + connector + "/" + name );
      return switch ( name ) {
        case "sales" -> Optional.of( new ConnectionResolver.Resolved( "jdbc:h2:mem:sales", Map.of( "password", "pw" ) ) );
        case "vault" -> throw new ServerConnectionResolver.ServerOnlyException();
        case "broken" -> throw new ConnectorException( ConnectorException.Reason.CONFIG, "its secret settings can't be read" );
        default -> Optional.empty();
      };
    }, clock );
    key = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
  }

  private String mint() {
    GrantScope scope = GrantScope.of( List.of(
      new GrantScope.Entry( GrantScope.Kind.JDBC, "sales", GrantScope.Access.READ ),
      new GrantScope.Entry( GrantScope.Kind.JDBC, "vault", GrantScope.Access.READ ),
      new GrantScope.Entry( GrantScope.Kind.JDBC, "broken", GrantScope.Access.WRITE ) ), List.of() );
    return grants.mint( "run-1", "suzy", RunGrants.Family.CONNECTORS, scope );
  }

  private HttpServletRequest request( String path, byte[] body, String grant, String grantId, KeyPair signer ) throws Exception {
    HttpServletRequest r = mock( HttpServletRequest.class );
    when( r.getMethod() ).thenReturn( "POST" );
    when( r.getRequestURI() ).thenReturn( PATH + path );
    when( r.getRemoteAddr() ).thenReturn( address );
    when( r.getHeader( GrantSignatures.GRANT_HEADER ) ).thenReturn( grant );
    when( r.getHeader( GrantSignatures.GRANT_ID_HEADER ) ).thenReturn( grantId );
    long t = now.get() / 1000;
    String n = "nonce-nonce-nonce-" + ( ++nonce );
    String canonical = GrantSignatures.canonical( "POST", PATH + path, null, t, n, GrantSignatures.bodyHash( body ) );
    when( r.getHeader( GrantSignatures.SIGNATURE_HEADER ) ).thenReturn( GrantSignatures.header( t, n, sign( signer.getPrivate(), canonical ) ) );
    return r;
  }

  private static byte[] sign( PrivateKey k, String canonical ) throws Exception {
    Signature s = Signature.getInstance( "Ed25519" );
    s.initSign( k );
    s.update( canonical.getBytes( StandardCharsets.UTF_8 ) );
    return s.sign();
  }

  private static byte[] json( Map<String, String> m ) throws Exception {
    return JSON.writeValueAsBytes( m );
  }

  private String bind( String grant ) throws Exception {
    byte[] body = json( Map.of( "publicKey", GrantSignatures.encodeKey( key.getPublic() ) ) );
    Response r = resource.bind( body, request( "bind", body, grant, null, key ) );
    assertEquals( (String) r.getEntity(), 200, r.getStatus() );
    return JSON.readTree( (String) r.getEntity() ).get( "grantId" ).asText();
  }

  private Response resolve( String grantId, String name ) throws Exception {
    byte[] body = json( Map.of( "connector", "h2", "name", name ) );
    return resource.resolve( body, request( "connections/resolve", body, null, grantId, key ) );
  }

  @Test
  public void aBoundGrantResolvesWhatItCoversAsTheOwnerUncached() throws Exception {
    String id = bind( mint() );
    Response r = resolve( id, "sales" );
    assertEquals( 200, r.getStatus() );
    assertEquals( "jdbc:h2:mem:sales", JSON.readTree( (String) r.getEntity() ).get( "url" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertEquals( List.of( "suzy:h2/sales" ), asOwner );
  }

  @Test
  public void bindingConsumesTheGrant() throws Exception {
    String grant = mint();
    bind( grant );
    byte[] body = json( Map.of( "publicKey", GrantSignatures.encodeKey( key.getPublic() ) ) );
    Response again = resource.bind( body, request( "bind", body, grant, null, key ) );
    assertEquals( 401, again.getStatus() );
  }

  @Test
  public void unknownExpiredRevokedAndBadlySignedGrantsGetTheSameAnswer() throws Exception {
    String id = bind( mint() );
    Response unknown = resolve( "no-such-id", "sales" );
    // badly signed: another key
    byte[] body = json( Map.of( "connector", "h2", "name", "sales" ) );
    Response badSig = resource.resolve( body, request( "connections/resolve", body, null, id,
      KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair() ) );
    // expired: an unbound grant after ten minutes
    String late = mint();
    now.addAndGet( Duration.ofMinutes( 11 ).toMillis() );
    byte[] kb = json( Map.of( "publicKey", GrantSignatures.encodeKey( key.getPublic() ) ) );
    Response expired = resource.bind( kb, request( "bind", kb, late, null, key ) );
    grants.revoke( "run-1" );
    Response revoked = resolve( id, "sales" );
    for ( Response r : List.of( unknown, badSig, expired, revoked ) ) {
      assertEquals( 401, r.getStatus() );
      assertEquals( unknown.getEntity(), r.getEntity() );
    }
    assertTrue( asOwner.isEmpty() );
  }

  @Test
  public void theGrantMustCoverTheConnectionAndTheSwitchMustBeOn() throws Exception {
    String id = bind( mint() );
    Response other = resolve( id, "payroll" );
    assertEquals( 403, other.getStatus() );
    assertEquals( "NOT_COVERED", JSON.readTree( (String) other.getEntity() ).get( "code" ).asText() );
    Response kept = resolve( id, "vault" );
    assertEquals( 403, kept.getStatus() );
    assertEquals( "SERVER_ONLY", JSON.readTree( (String) kept.getEntity() ).get( "code" ).asText() );
    Response broken = resolve( id, "broken" );
    assertEquals( 409, broken.getStatus() );
  }

  @Test
  public void aGrantLastsUntilItsLifetimeAndRenewingStaysWithinIt() throws Exception {
    String id = bind( mint() );
    now.addAndGet( Duration.ofMinutes( 50 ).toMillis() );
    byte[] body = "{}".getBytes( StandardCharsets.UTF_8 );
    assertEquals( 200, resource.renew( body, request( "renew", body, null, id, key ) ).getStatus() );
    now.addAndGet( Duration.ofMinutes( 50 ).toMillis() );
    assertEquals( 200, resolve( id, "sales" ).getStatus() );
    // past its 24 hours, renewing doesn't help
    for ( int h = 0; h < 24; h++ ) {
      now.addAndGet( Duration.ofMinutes( 55 ).toMillis() );
      resource.renew( body, request( "renew", body, null, id, key ) );
    }
    assertEquals( 401, resolve( id, "sales" ).getStatus() );
  }

  @Test
  public void eachAddressIsLimited() throws Exception {
    String id = bind( mint() );
    int limited = 0;
    for ( int i = 0; i < RunGrantsResource.PER_MINUTE + 5; i++ ) {
      if ( resolve( id, "sales" ).getStatus() == 429 ) {
        limited++;
      }
    }
    assertTrue( limited >= 5 );
    address = "10.1.1.2";
    assertEquals( 200, resolve( id, "sales" ).getStatus() );
  }

  @Test
  public void theScopeComesFromThePipelines() {
    String ktr = """
      <transformation>
        <connection><name>sales</name><type>CONNECTOR_H2</type></connection>
        <connection><name>dw</name><type>CONNECTOR_H2</type></connection>
        <connection><name>legacy</name><type>POSTGRESQL</type></connection>
        <step><name>read</name><type>TableInput</type><connection>sales</connection></step>
        <step><name>write</name><type>TableOutput</type><connection>dw</connection></step>
        <step><name>old</name><type>TableInput</type><connection>legacy</connection></step>
        <step><name>dyn</name><type>TableInput</type><connection>${DB}</connection></step>
      </transformation>""";
    GrantScope s = GrantScans.scan( List.of( ktr, "<not xml" ) );
    assertTrue( s.covers( GrantScope.Kind.JDBC, "sales", GrantScope.Access.READ ) );
    assertFalse( s.covers( GrantScope.Kind.JDBC, "sales", GrantScope.Access.WRITE ) );
    assertTrue( s.covers( GrantScope.Kind.JDBC, "dw", GrantScope.Access.WRITE ) );
    assertFalse( s.covers( GrantScope.Kind.JDBC, "legacy", GrantScope.Access.READ ) );
    assertEquals( 2, s.asks().size() );
    // no external entities
    GrantScope xxe = GrantScans.scan( List.of( "<!DOCTYPE t [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><t>&x;</t>" ) );
    assertEquals( List.of( "a pipeline that can't be read" ), xxe.asks() );
  }

  @Test
  public void theGrantIsNeverKeptOrPrinted() throws Exception {
    String grant = mint();
    assertTrue( grant.startsWith( "hg1." ) );
    assertFalse( RunGrantsTestAccess.dump( grants ).contains( grant.substring( 4 ) ) );
    assertFalse( Base64.getUrlDecoder().decode( grant.substring( 4 ) ).length < 32 );
  }

  @Test
  public void eachFamilyHasItsOwnGrantCoveringOnlyItsKinds() throws Exception {
    GrantScope scope = GrantScope.of( List.of( new GrantScope.Entry( GrantScope.Kind.JDBC, "sales", GrantScope.Access.READ ),
      new GrantScope.Entry( GrantScope.Kind.VFS, "lake", GrantScope.Access.READ ) ), List.of() );
    assertTrue( RunGrants.Family.CONNECTORS.usedBy( scope ) );
    assertTrue( RunGrants.Family.VFS.usedBy( scope ) );
    assertFalse( RunGrants.Family.VFS.usedBy( GrantScope.of( List.of( new GrantScope.Entry( GrantScope.Kind.JDBC, "sales",
      GrantScope.Access.READ ) ), List.of() ) ) );
    assertEquals( "HELIX_RUN_GRANT_VFS", RunGrants.Family.VFS.variable() );
    String connectors = grants.mint( "run-2", "suzy", RunGrants.Family.CONNECTORS, scope );
    String vfs = grants.mint( "run-2", "suzy", RunGrants.Family.VFS, scope );
    assertNotEquals( connectors, vfs );
    // each binds once, with its own key, as the two plugins do
    String cid = bind( connectors );
    java.security.KeyPair connectorsKey = key;
    key = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
    String vid = bind( vfs );
    // the VFS grant doesn't cover a JDBC connection
    assertEquals( "NOT_COVERED", JSON.readTree( (String) resolve( vid, "sales" ).getEntity() ).get( "code" ).asText() );
    key = connectorsKey;
    assertEquals( 200, resolve( cid, "sales" ).getStatus() );
    // the run's end revokes both
    grants.revoke( "run-2" );
    assertEquals( 401, resolve( cid, "sales" ).getStatus() );
    key = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
    assertEquals( 401, resolve( vid, "sales" ).getStatus() );
  }

  @Test
  public void aNativeConnectionIsGivenForTheAccessItsStepsNeedAsTheOwner() throws Exception {
    List<String> asked = new ArrayList<>();
    resource = new RunGrantsResource( grants, ( owner, connector, name ) -> Optional.empty(), ( owner, name, access ) -> {
      asked.add( owner + ":" + name + ":" + access );
      return switch ( name ) {
        case "lake" -> Optional.of( new NativeConnectionResolver.Resolved( "memkit", Map.of( "store", "s" ),
          Map.of( "token", "tok" ) ) );
        case "vault" -> throw new ServerConnectionResolver.ServerOnlyException();
        default -> Optional.empty();
      };
    }, clock );
    String ktr = """
      <transformation>
        <step><name>in</name><type>HelixConnectorInput</type><connector_connection>lake</connector_connection></step>
        <step><name>out</name><type>HelixConnectorOutput</type><connector_connection>sink</connector_connection></step>
        <step><name>kept</name><type>HelixConnectorInput</type><connector_connection>vault</connector_connection></step>
        <step><name>dyn</name><type>HelixConnectorOutput</type><connector_connection>${LAKE}</connector_connection></step>
        <step><name>old</name><type>HelixConnectorOutput</type><connection>legacy</connection></step>
      </transformation>""";
    GrantScope scope = GrantScans.scan( List.of( ktr ) );
    assertTrue( scope.covers( GrantScope.Kind.NATIVE, "lake", GrantScope.Access.READ ) );
    assertFalse( scope.covers( GrantScope.Kind.NATIVE, "lake", GrantScope.Access.WRITE ) );
    assertTrue( scope.covers( GrantScope.Kind.NATIVE, "sink", GrantScope.Access.WRITE ) );
    // a step saved before CWBA-624f names it in <connection>
    assertTrue( scope.covers( GrantScope.Kind.NATIVE, "legacy", GrantScope.Access.WRITE ) );
    // a native step's connection is never taken for a database connection
    assertFalse( scope.covers( GrantScope.Kind.JDBC, "lake", GrantScope.Access.READ ) );
    assertEquals( 1, scope.asks().size() );
    String id = bind( grants.mint( "run-n", "suzy", RunGrants.Family.CONNECTORS, scope ) );

    Response ok = nativeCall( id, "lake", "READ" );
    assertEquals( (String) ok.getEntity(), 200, ok.getStatus() );
    assertEquals( "memkit", JSON.readTree( (String) ok.getEntity() ).get( "connector" ).asText() );
    assertEquals( "tok", JSON.readTree( (String) ok.getEntity() ).get( "secrets" ).get( "token" ).asText() );
    assertTrue( ok.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertEquals( List.of( "suzy:lake:READ" ), asked );

    assertEquals( "NOT_COVERED", code( nativeCall( id, "lake", "WRITE" ) ) );
    assertEquals( "SERVER_ONLY", code( nativeCall( id, "vault", "READ" ) ) );
    assertEquals( 404, nativeCall( id, "sink", "WRITE" ).getStatus() );
    assertEquals( "NOT_COVERED", code( nativeCall( id, "payroll", "READ" ) ) );
  }

  private Response nativeCall( String grantId, String name, String access ) throws Exception {
    byte[] body = json( Map.of( "name", name, "access", access ) );
    return resource.resolveNative( body, request( "connections/native", body, null, grantId, key ) );
  }

  private static String code( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() ).get( "code" ).asText();
  }
}
