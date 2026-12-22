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
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.helix.grants.GrantScope;
import org.pentaho.helix.grants.GrantSignatures;
import org.pentaho.platform.api.vfs.IVfsConnectionService;
import org.pentaho.platform.api.vfs.VfsAccess;
import org.pentaho.platform.api.vfs.VfsConnectionException;
import org.pentaho.platform.api.vfs.VfsConnectionSummary;
import org.pentaho.platform.api.vfs.VfsEntryInfo;
import org.pentaho.platform.plugin.services.grants.RunGrants;
import org.pentaho.platform.plugin.services.grants.RunGrantsTestAccess;

/** A worker run's vfsc:// calls through its VFS grant (CWBA-741). */
public class RunGrantsVfsTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PATH = "/pentaho/api/grants/v1/";
  private static final Instant NOW = Instant.parse( "2026-12-22T23:00:00Z" );

  private final Clock clock = Clock.fixed( NOW, ZoneOffset.UTC );
  private RunGrants grants;
  private IVfsConnectionService service;
  private RunGrantsResource resource;
  private KeyPair key;
  private int nonce;

  @Before
  public void setUp() throws Exception {
    grants = RunGrantsTestAccess.create( clock, Duration.ofHours( 24 ) );
    RunGrantsResource.CALLS.clear();
    service = mock( IVfsConnectionService.class );
    for ( String n : List.of( "sales", "vault", "other" ) ) {
      for ( String owner : List.of( "suzy", "tiffany" ) ) {
        when( service.find( owner, n ) ).thenReturn(
          Optional.of( new VfsConnectionSummary( "id-" + n, n, "s3", Set.of( VfsAccess.READ, VfsAccess.WRITE ) ) ) );
        when( service.usableByWorkers( owner, "id-" + n ) ).thenReturn( !"vault".equals( n ) );
      }
    }
    // olga's share of sales is read-only; her grant still names it for writing (the scan can't know her rights)
    when( service.find( "olga", "sales" ) ).thenReturn(
      Optional.of( new VfsConnectionSummary( "id-sales", "sales", "s3", Set.of( VfsAccess.READ ) ) ) );
    when( service.usableByWorkers( "olga", "id-sales" ) ).thenReturn( true );
    resource = new RunGrantsResource( grants, ( o, c, n ) -> Optional.empty(), clock, () -> service );
    key = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
  }

  /** A bound VFS grant of suzy's: sales for writing, vault for reading. */
  private String bound( String owner, RunGrants.Family family, GrantScope.Kind kind ) throws Exception {
    GrantScope scope = GrantScope.of( List.of(
      new GrantScope.Entry( kind, "sales", GrantScope.Access.WRITE ),
      new GrantScope.Entry( kind, "vault", GrantScope.Access.READ ),
      new GrantScope.Entry( kind, "readonly", GrantScope.Access.READ ) ), List.of() );
    String grant = grants.mint( "run-" + owner, owner, family, scope );
    return grants.bind( grant, key.getPublic(), "test" );
  }

  private String bound() throws Exception {
    return bound( "suzy", RunGrants.Family.VFS, GrantScope.Kind.VFS );
  }

  private HttpServletRequest request( String method, String op, String query, String bodyHash, String grantId,
                                      KeyPair signer, String signedQuery, long length ) throws Exception {
    HttpServletRequest r = mock( HttpServletRequest.class );
    when( r.getMethod() ).thenReturn( method );
    when( r.getRequestURI() ).thenReturn( PATH + "vfs/" + op );
    when( r.getQueryString() ).thenReturn( query );
    when( r.getRemoteAddr() ).thenReturn( "10.1.1.2" );
    when( r.getContentLengthLong() ).thenReturn( length );
    when( r.getHeader( GrantSignatures.GRANT_ID_HEADER ) ).thenReturn( grantId );
    long t = NOW.getEpochSecond();
    String n = "nonce-nonce-nonce-" + ( ++nonce );
    String canonical = GrantSignatures.canonical( method, PATH + "vfs/" + op, signedQuery, t, n, bodyHash );
    Signature s = Signature.getInstance( "Ed25519" );
    s.initSign( signer.getPrivate() );
    s.update( canonical.getBytes( StandardCharsets.UTF_8 ) );
    when( r.getHeader( GrantSignatures.SIGNATURE_HEADER ) ).thenReturn( GrantSignatures.header( t, n, s.sign() ) );
    return r;
  }

  private Response post( String op, String grantId, Map<String, Object> body ) throws Exception {
    byte[] b = JSON.writeValueAsBytes( body );
    return resource.vfs( op, b,
      request( "POST", op, null, GrantSignatures.bodyHash( b ), grantId, key, null, b.length ) );
  }

  private static String code( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() ).path( "code" ).asText();
  }

  @Test
  public void aRunReadsAndWritesAsItsOwner() throws Exception {
    String id = bound();
    when( service.stat( "suzy", "id-sales", "in/a.csv" ) ).thenReturn(
      new VfsEntryInfo( "in/a.csv", "a.csv", false, 3, NOW ) );
    Response stat = post( "stat", id, Map.of( "connection", "sales", "path", "/in/a.csv" ) );
    assertEquals( (String) stat.getEntity(), 200, stat.getStatus() );
    assertEquals( 3, JSON.readTree( (String) stat.getEntity() ).path( "size" ).asInt() );

    Response mkdir = post( "mkdir", id, Map.of( "connection", "sales", "path", "out" ) );
    assertEquals( 200, mkdir.getStatus() );
    verify( service ).mkdir( "suzy", "id-sales", "out" );

    when( service.read( "suzy", "id-sales", "in/a.csv" ) ).thenReturn(
      new ByteArrayInputStream( "a,b".getBytes( StandardCharsets.UTF_8 ) ) );
    String q = "connection=sales&path=in%2Fa.csv";
    Response read = resource.vfsRead( "sales", "in/a.csv",
      request( "GET", "read", q, GrantSignatures.bodyHash( new byte[ 0 ] ), id, key, q, -1 ) );
    assertEquals( 200, read.getStatus() );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ( (StreamingOutput) read.getEntity() ).write( out );
    assertEquals( "a,b", out.toString( StandardCharsets.UTF_8 ) );

    String w = "connection=sales&path=out%2Fb.csv&overwrite=true";
    when( service.write( eq( "suzy" ), eq( "id-sales" ), eq( "out/b.csv" ), any( InputStream.class ), eq( 3L ),
      any(), eq( true ) ) ).thenReturn( new VfsEntryInfo( "out/b.csv", "b.csv", false, 3, NOW ) );
    Response write = resource.vfsWrite( "sales", "out/b.csv", null, "true",
      new ByteArrayInputStream( "x,y".getBytes( StandardCharsets.UTF_8 ) ),
      request( "PUT", "write", w, GrantSignatures.unsigned( 3 ), id, key, w, 3 ) );
    assertEquals( (String) write.getEntity(), 200, write.getStatus() );
  }

  @Test
  public void aCallSignedWithAnotherKeyIsRefused() throws Exception {
    String id = bound();
    KeyPair other = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
    byte[] b = JSON.writeValueAsBytes( Map.of( "connection", "sales", "path", "x" ) );
    Response r = resource.vfs( "stat", b,
      request( "POST", "stat", null, GrantSignatures.bodyHash( b ), id, other, null, b.length ) );
    assertEquals( 401, r.getStatus() );
    verify( service, never() ).stat( anyString(), anyString(), anyString() );
  }

  @Test
  public void anotherPathThanTheSignedOneIsRefused() throws Exception {
    String id = bound();
    String signed = "connection=sales&path=in%2Fa.csv";
    String sent = "connection=sales&path=in%2Fsecret.csv";
    Response r = resource.vfsRead( "sales", "in/secret.csv",
      request( "GET", "read", sent, GrantSignatures.bodyHash( new byte[ 0 ] ), id, key, signed, -1 ) );
    assertEquals( 401, r.getStatus() );
    verify( service, never() ).read( anyString(), anyString(), anyString() );
  }

  @Test
  public void aConnectorGrantIsNotAVfsGrant() throws Exception {
    String id = bound( "suzy", RunGrants.Family.CONNECTORS, GrantScope.Kind.JDBC );
    Response r = post( "stat", id, Map.of( "connection", "sales", "path", "x" ) );
    assertEquals( 403, r.getStatus() );
    assertEquals( "NOT_COVERED", code( r ) );
  }

  @Test
  public void aConnectionOutsideTheGrantIsRefused() throws Exception {
    Response r = post( "stat", bound(), Map.of( "connection", "other", "path", "x" ) );
    assertEquals( 403, r.getStatus() );
    assertEquals( "NOT_COVERED", code( r ) );
    verify( service, never() ).find( anyString(), eq( "other" ) );
  }

  @Test
  public void aConnectionGrantedForReadingIsNotWritten() throws Exception {
    String id = bound();
    Response r = post( "mkdir", id, Map.of( "connection", "vault", "path", "x" ) );
    assertEquals( 403, r.getStatus() );
    assertEquals( "NOT_COVERED", code( r ) );
    String w = "connection=vault&path=x";
    Response write = resource.vfsWrite( "vault", "x", null, null, InputStream.nullInputStream(),
      request( "PUT", "write", w, GrantSignatures.unsigned( 0 ), id, key, w, 0 ) );
    assertEquals( 403, write.getStatus() );
    verify( service, never() ).write( anyString(), anyString(), anyString(), any(), anyLong(), any(), anyBoolean() );
  }

  @Test
  public void aConnectionKeptOnTheServerIsRefused() throws Exception {
    Response r = post( "stat", bound(), Map.of( "connection", "vault", "path", "x" ) );
    assertEquals( 403, r.getStatus() );
    assertEquals( "SERVER_ONLY", code( r ) );
    verify( service, never() ).stat( anyString(), anyString(), anyString() );
  }

  @Test
  public void eachRunActsAsItsOwnOwner() throws Exception {
    String suzy = bound();
    String tiffany = bound( "tiffany", RunGrants.Family.VFS, GrantScope.Kind.VFS );
    post( "mkdir", suzy, Map.of( "connection", "sales", "path", "a" ) );
    post( "mkdir", tiffany, Map.of( "connection", "sales", "path", "b" ) );
    verify( service ).mkdir( "suzy", "id-sales", "a" );
    verify( service ).mkdir( "tiffany", "id-sales", "b" );
    verify( service, never() ).mkdir( "suzy", "id-sales", "b" );
    verify( service, never() ).mkdir( "tiffany", "id-sales", "a" );
  }

  @Test
  public void aReadOnlyShareNeverWritesThroughAGrant() throws Exception {
    String id = bound( "olga", RunGrants.Family.VFS, GrantScope.Kind.VFS );
    when( service.stat( "olga", "id-sales", "in/a.csv" ) ).thenReturn(
      new VfsEntryInfo( "in/a.csv", "a.csv", false, 3, NOW ) );
    assertEquals( 200, post( "stat", id, Map.of( "connection", "sales", "path", "in/a.csv" ) ).getStatus() );
    Response mkdir = post( "mkdir", id, Map.of( "connection", "sales", "path", "out" ) );
    assertEquals( 403, mkdir.getStatus() );
    assertEquals( "FORBIDDEN", code( mkdir ) );
    Response delete = post( "delete", id, Map.of( "connection", "sales", "path", "in/a.csv" ) );
    assertEquals( 403, delete.getStatus() );
    String w = "connection=sales&path=out%2Fb.csv";
    Response write = resource.vfsWrite( "sales", "out/b.csv", null, null, InputStream.nullInputStream(),
      request( "PUT", "write", w, GrantSignatures.unsigned( 0 ), id, key, w, 0 ) );
    assertEquals( 403, write.getStatus() );
    assertEquals( "FORBIDDEN", code( write ) );
    verify( service, never() ).mkdir( anyString(), anyString(), anyString() );
    verify( service, never() ).delete( anyString(), anyString(), anyString() );
    verify( service, never() ).write( anyString(), anyString(), anyString(), any(), anyLong(), any(), anyBoolean() );
  }

  @Test
  public void anEndedRunsGrantIsRefused() throws Exception {
    String id = bound();
    grants.revoke( "run-suzy" );
    Response r = post( "stat", id, Map.of( "connection", "sales", "path", "x" ) );
    assertEquals( 401, r.getStatus() );
  }

  @Test
  public void theStoragesAnswerIsPassedOn() throws Exception {
    String id = bound();
    when( service.stat( "suzy", "id-sales", "gone" ) ).thenThrow(
      new VfsConnectionException( VfsConnectionException.Kind.NOT_FOUND, "There is no such file." ) );
    Response r = post( "stat", id, Map.of( "connection", "sales", "path", "gone" ) );
    assertEquals( 404, r.getStatus() );
    assertEquals( "NOT_FOUND", code( r ) );
    Response unknown = post( "rename", id, Map.of( "connection", "sales", "path", "x" ) );
    assertTrue( unknown.getStatus() == 404 || unknown.getStatus() == 403 );
  }
}
