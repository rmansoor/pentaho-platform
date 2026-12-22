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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.pentaho.helix.plugins.pkg.PluginPackage;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds .hpk packages for tests. Keys are made at run time; none is stored anywhere. */
public final class TestHpk {

  final Map<String, byte[]> files = new LinkedHashMap<>();
  final String id;
  final String version;
  private byte[] frozenSums;

  private TestHpk( String id, String version ) {
    this.id = id;
    this.version = version;
  }

  static TestHpk server( String id, String version ) {
    return of( id, version, "server" ).text( "server/plugin.xml", "<plugin name=\"" + id + "\"/>" )
      .text( "server/lib/" + id + ".jar", "jar bytes " + version );
  }

  /** A package with a pdi/ part, for Kettle 11.1 (CWBA-589): kind pdi, or both with a server/ part too. */
  static TestHpk pdi( String id, String version, boolean withServerPart ) {
    TestHpk p = new TestHpk( id, version );
    p.text( "helix-plugin.json", "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"Plugin " + id
      + "\",\"version\":\"" + version + "\",\"vendor\":\"Test\",\"kind\":\"" + ( withServerPart ? "both" : "pdi" )
      + "\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\",\"kettle\":[\"11.1\"]}}" );
    p.text( "sbom.json", "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.5\",\"components\":[]}" );
    p.text( "pdi/" + id + "-steps.jar", "step jar bytes " + version );
    if ( withServerPart ) {
      p.text( "server/plugin.xml", "<plugin name=\"" + id + "\"/>" ).text( "server/lib/" + id + ".jar", "jar bytes " + version );
    }
    return p;
  }

  /**
   * A plugin that only brings one JDBC connector (CWBA-633): the H2 jar given as its driver, a bare plugin.xml and
   * nothing else.
   */
  public static TestHpk connector( String id, String version, String connectorId, byte[] driverJar ) {
    TestHpk p = new TestHpk( id, version );
    p.text( "helix-plugin.json", "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"Plugin " + id
      + "\",\"version\":\"" + version + "\",\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\","
      + "\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},\"provides\":{\"connectors\":[\"" + connectorId + "\"]}}" );
    p.text( "sbom.json", "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.5\",\"components\":[]}" );
    p.text( "server/plugin.xml", "<plugin name=\"" + id + "\" title=\"Plugin " + id + "\"/>" );
    p.text( "server/connectors/" + connectorId + "/connector.json", "{\"descriptorVersion\":1,\"id\":\"" + connectorId
      + "\",\"name\":\"H2 " + connectorId + "\",\"category\":\"database\",\"kind\":\"jdbc\","
      + "\"jdbc\":{\"driverClass\":\"org.h2.Driver\",\"urlTemplate\":\"jdbc:h2:mem:{database}\","
      + "\"urlPrefixes\":[\"jdbc:h2:mem:\"]},"
      + "\"properties\":[{\"name\":\"database\",\"label\":\"Database\",\"type\":\"string\",\"required\":true}],"
      + "\"capabilities\":[\"read\"]}" );
    p.files.put( "server/connectors/" + connectorId + "/lib/h2.jar", driverJar );
    return p;
  }

  static TestHpk of( String id, String version, String kind ) {
    TestHpk p = new TestHpk( id, version );
    p.text( "helix-plugin.json", "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"Plugin " + id
      + "\",\"version\":\"" + version + "\",\"vendor\":\"Test\",\"kind\":\"" + kind + "\",\"license\":\"none\","
      + "\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"}}" );
    p.text( "sbom.json", "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.5\",\"components\":[]}" );
    return p;
  }

  public TestHpk text( String path, String content ) {
    files.put( path, content.getBytes( StandardCharsets.UTF_8 ) );
    return this;
  }

  public String fileName() {
    return id + "-" + version + ".hpk";
  }

  /** Keeps SHA256SUMS as it is now, so a file changed afterwards no longer matches its checksum. */
  TestHpk freezeSums() {
    frozenSums = sums();
    return this;
  }

  byte[] sums() {
    if ( frozenSums != null ) {
      return frozenSums;
    }
    StringBuilder b = new StringBuilder();
    new TreeMap<>( files ).forEach( ( path, bytes ) -> {
      if ( !path.equals( "SHA256SUMS.sig" ) ) {
        b.append( PluginPackage.sha256( bytes ) ).append( "  " ).append( path ).append( '\n' );
      }
    } );
    return b.toString().getBytes( StandardCharsets.UTF_8 );
  }

  /** Signs SHA256SUMS as cosign sign-blob does: base64 of the DER signature. */
  public TestHpk signedBy( KeyPair k ) throws Exception {
    Signature s = Signature.getInstance( "SHA256withECDSA" ); // P-256 keys, from newKey()
    s.initSign( k.getPrivate() );
    s.update( sums() );
    files.put( "SHA256SUMS.sig", Base64.getEncoder().encode( s.sign() ) );
    return this;
  }

  public Path write( Path dir ) throws IOException {
    Path file = dir.resolve( fileName() );
    try ( OutputStream o = Files.newOutputStream( file ); ZipOutputStream z = new ZipOutputStream( o ) ) {
      byte[] sums = sums();
      for ( Map.Entry<String, byte[]> f : files.entrySet() ) {
        z.putNextEntry( new ZipEntry( f.getKey() ) );
        z.write( f.getValue() );
        z.closeEntry();
      }
      z.putNextEntry( new ZipEntry( "SHA256SUMS" ) );
      z.write( sums );
      z.closeEntry();
    }
    return file;
  }

  public static KeyPair newKey() throws Exception {
    KeyPairGenerator g = KeyPairGenerator.getInstance( "EC" );
    g.initialize( new ECGenParameterSpec( "secp256r1" ) );
    return g.generateKeyPair();
  }

  /** trusted-keys.json text with one active key, made from a key pair generated in the test. */
  public static String trustedKeysJson( String keyId, KeyPair k ) {
    return "{\"version\":1,\"keys\":[{\"id\":\"" + keyId + "\",\"status\":\"active\",\"publicKey\":\""
      + Base64.getEncoder().encodeToString( k.getPublic().getEncoded() ) + "\"}]}";
  }
}
