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

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.helix.plugins.sign.TrustedKeys;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;

/**
 * Every refusal of the server's install and upgrade checks, with its reason and message, for both stage and preview,
 * compared with a recorded list (CWBA-716). The list was recorded before PluginStager moved to the shared
 * PackageCheck, so a change in what is refused, in which reason comes first, or in the wording fails here. Cases that
 * fail several checks at once pin the order of the checks.
 */
public class PluginStagerRefusalsTest {

  static final String EXPECTED = "plugin-stager-refusals.txt";
  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  Path system;
  Path uploads;
  PluginManagerFolders folders;
  KeyPair key;

  interface Setup {
    void run() throws Exception;
  }

  interface Pkg {
    TestHpk make() throws Exception;
  }

  @Before
  public void setUp() throws Exception {
    key = TestHpk.newKey();
  }

  void fresh() throws Exception {
    Path root = tmp.newFolder().toPath();
    system = Files.createDirectories( root.resolve( "system" ) );
    uploads = Files.createDirectories( root.resolve( "uploads" ) );
    folders = new PluginManagerFolders( system );
    Files.createDirectories( folders.root() );
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "test-key", key ) );
    provides( "1.0.0" );
  }

  void provides( String helix ) throws Exception {
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"" + helix
      + "\",\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
  }

  void installed( String id, String version ) throws Exception {
    Path dir = Files.createDirectories( system.resolve( id ) );
    Files.writeString( dir.resolve( "plugin.xml" ), "<plugin name=\"" + id + "\"/>" );
    Files.createDirectories( folders.manifest( id ).getParent() );
    Files.writeString( folders.manifest( id ), "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"" + id
      + "\",\"version\":\"" + version + "\",\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\","
      + "\"requires\":{\"helix\":\">=1.0.0\"}}" );
  }

  TestHpk tampered() throws Exception {
    // signed, then a file changed with SHA256SUMS left as signed: the checksum no longer matches
    return TestHpk.server( "sales", "1.0.0" ).signedBy( key ).freezeSums().text( "server/lib/sales.jar", "changed" );
  }

  TestHpk needsNewerHelix( String id, String version ) {
    return TestHpk.server( id, version ).text( "helix-plugin.json", "{\"manifestVersion\":1,\"id\":\"" + id
      + "\",\"name\":\"Plugin " + id + "\",\"version\":\"" + version + "\",\"vendor\":\"Test\",\"kind\":\"server\","
      + "\"license\":\"none\",\"requires\":{\"helix\":\">=3.0.0\"}}" );
  }

  /** One line per case and call: "name | stage INSTALL | REASON: message; ...", or "ok". */
  String run( String name, Setup setup, Pkg pkg, String fileName, PluginStager.Action action, boolean allowUnsigned )
    throws Exception {
    StringBuilder out = new StringBuilder();
    for ( String call : new String[] { "stage", "preview" } ) {
      fresh();
      setup.run();
      TestHpk p = pkg.make();
      Path file = p.write( uploads );
      String upload = fileName == null ? p.fileName() : fileName;
      PluginStager stager = new PluginStager( folders, TrustedKeys.read( folders.trustedKeys() ), allowUnsigned,
        Limits.DEFAULT, CLOCK );
      String result;
      try {
        if ( call.equals( "stage" ) ) {
          stager.stage( file, upload, action, "admin", "upload" );
        } else {
          stager.preview( file, upload );
        }
        result = "ok";
      } catch ( PackageRefusedException e ) {
        List<String> parts = new ArrayList<>();
        for ( Refusal r : e.refusals() ) {
          parts.add( r.reason() + ": " + r.message().replace( system.toString(), "<system>" )
            .replace( uploads.toString(), "<uploads>" ) );
        }
        result = String.join( "; ", parts );
      }
      out.append( name ).append( " | " ).append( call ).append( call.equals( "stage" ) ? " " + action : "" )
        .append( " | " ).append( result ).append( '\n' );
    }
    return out.toString();
  }

  String all() throws Exception {
    PluginStager.Action in = PluginStager.Action.INSTALL;
    PluginStager.Action up = PluginStager.Action.UPGRADE;
    Setup none = () -> { };
    StringBuilder b = new StringBuilder();
    b.append( run( "signed", none, () -> TestHpk.server( "sales", "1.0.0" ).signedBy( key ), null, in, false ) );
    b.append( run( "unsigned", none, () -> TestHpk.server( "sales", "1.0.0" ), null, in, false ) );
    b.append( run( "unsigned, allowed", none, () -> TestHpk.server( "sales", "1.0.0" ), null, in, true ) );
    b.append( run( "untrusted signer", none, () -> TestHpk.server( "sales", "1.0.0" ).signedBy( TestHpk.newKey() ),
      null, in, false ) );
    b.append( run( "untrusted signer, unsigned allowed", none,
      () -> TestHpk.server( "sales", "1.0.0" ).signedBy( TestHpk.newKey() ), null, in, true ) );
    b.append( run( "changed after signing", none, this::tampered, null, in, false ) );
    b.append( run( "changed after signing, unsigned allowed", none, this::tampered, null, in, true ) );
    b.append( run( "re-summed after signing", none,
      () -> TestHpk.server( "sales", "1.0.0" ).signedBy( key ).text( "server/lib/sales.jar", "changed" ), null, in,
      false ) );
    b.append( run( "renamed upload", none, () -> TestHpk.server( "sales", "1.0.0" ).signedBy( key ),
      "other-1.0.0.hpk", in, false ) );
    b.append( run( "library", none, () -> TestHpk.of( "common", "1.0.0", "library" ).signedBy( key ), null, in,
      false ) );
    b.append( run( "install over installed", () -> installed( "sales", "1.0.0" ),
      () -> TestHpk.server( "sales", "1.1.0" ).signedBy( key ), null, in, false ) );
    b.append( run( "upgrade of missing", none, () -> TestHpk.server( "sales", "1.0.0" ).signedBy( key ), null, up,
      false ) );
    b.append( run( "same version", () -> installed( "sales", "1.0.0" ),
      () -> TestHpk.server( "sales", "1.0.0" ).signedBy( key ), null, up, false ) );
    b.append( run( "downgrade", () -> installed( "sales", "1.2.0" ),
      () -> TestHpk.server( "sales", "1.1.0" ).signedBy( key ), null, up, false ) );
    b.append( run( "unreadable installed manifest", () -> {
      installed( "sales", "1.2.0" );
      Files.writeString( folders.manifest( "sales" ), "{broken" );
    }, () -> TestHpk.server( "sales", "1.3.0" ).signedBy( key ), null, up, false ) );
    b.append( run( "change waiting", () -> new PluginStager( folders, TrustedKeys.read( folders.trustedKeys() ), false,
      Limits.DEFAULT, CLOCK ).stage( TestHpk.server( "sales", "1.0.0" ).signedBy( key ).write( uploads ),
      "sales-1.0.0.hpk", in, "admin", "upload" ), () -> TestHpk.server( "sales", "1.0.1" ).signedBy( key ), null, in,
      false ) );
    b.append( run( "needs newer helix", none, () -> needsNewerHelix( "sales", "1.0.0" ).signedBy( key ), null, in,
      false ) );
    b.append( run( "no provides.json", () -> Files.delete( folders.provides() ),
      () -> TestHpk.server( "sales", "1.0.0" ).signedBy( key ), null, in, false ) );
    // several failures at once: which check speaks first
    b.append( run( "unsigned + installed", () -> installed( "sales", "1.0.0" ),
      () -> TestHpk.server( "sales", "1.1.0" ), null, in, false ) );
    b.append( run( "untrusted + no provides.json", () -> Files.delete( folders.provides() ),
      () -> TestHpk.server( "sales", "1.0.0" ).signedBy( TestHpk.newKey() ), null, in, false ) );
    b.append( run( "installed + needs newer helix", () -> installed( "sales", "1.0.0" ),
      () -> needsNewerHelix( "sales", "1.1.0" ).signedBy( key ), null, in, false ) );
    b.append( run( "downgrade + needs newer helix", () -> installed( "sales", "1.2.0" ),
      () -> needsNewerHelix( "sales", "1.1.0" ).signedBy( key ), null, up, false ) );
    b.append( run( "library carrying server files", none, () -> TestHpk.of( "common", "1.0.0", "library" )
      .text( "server/plugin.xml", "<plugin name=\"common\"/>" ).signedBy( key ), null, in, false ) );
    b.append( run( "library + installed", () -> installed( "common", "1.0.0" ),
      () -> TestHpk.of( "common", "1.1.0", "library" ).signedBy( key ), null, in, false ) );
    b.append( run( "waiting + no provides.json", () -> {
      new PluginStager( folders, TrustedKeys.read( folders.trustedKeys() ), false, Limits.DEFAULT, CLOCK )
        .stage( TestHpk.server( "sales", "1.0.0" ).signedBy( key ).write( uploads ), "sales-1.0.0.hpk", in, "admin",
          "upload" );
      Files.delete( folders.provides() );
    }, () -> TestHpk.server( "sales", "1.0.1" ).signedBy( key ), null, in, false ) );
    b.append( run( "pdi-only, signed", none, () -> TestHpk.pdi( "steps", "1.0.0", false ).signedBy( key ), null, in,
      false ) );
    b.append( run( "pdi-only, unsigned", none, () -> TestHpk.pdi( "steps", "1.0.0", false ), null, in, false ) );
    return b.toString();
  }

  @Test
  public void theServerRefusesExactlyWhatItRefusedBefore() throws Exception {
    String actual = all();
    String update = System.getProperty( "helix.refusals.update" );
    if ( update != null ) {
      Files.writeString( Path.of( update ), actual );
    }
    String expected;
    try ( InputStream in = getClass().getResourceAsStream( EXPECTED ) ) {
      expected = new String( in.readAllBytes(), StandardCharsets.UTF_8 );
    }
    List<String> e = Stream.of( expected.split( "\n" ) ).toList();
    List<String> a = Stream.of( actual.split( "\n" ) ).toList();
    for ( int i = 0; i < Math.max( e.size(), a.size() ); i++ ) {
      assertEquals( "line " + ( i + 1 ), i < e.size() ? e.get( i ) : null, i < a.size() ? a.get( i ) : null );
    }
  }
}
