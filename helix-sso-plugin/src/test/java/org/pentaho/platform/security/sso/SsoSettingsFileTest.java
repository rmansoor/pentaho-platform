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
package org.pentaho.platform.security.sso;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SsoSettingsFileTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private static final String FILE = String.join( "\n",
    "# Identity providers",
    "sso.registrations=kc",
    "sso.registration.kc.issuer-uri=https://idp.example.com/realms/helix",
    "sso.registration.kc.client-id=helix",
    "# the secret",
    "sso.registration.kc.client-secret=env:KC_SECRET",
    "sso.registration.kc.bearer-audience=helix",
    "sso.registration.kc.service-account.robot=svc",
    "sso.role-map.helix-admins=Administrator",
    "sso.role-map.data\\ team=Report Author,\\",
    "    Business Analyst",
    "sso.reserved-user-names=admin",
    "" );

  private Path write( String text ) throws Exception {
    Path p = folder.newFile( "sso.properties" ).toPath();
    Files.writeString( p, text, StandardCharsets.UTF_8 );
    return p;
  }

  private static SsoSettingsFile file( Path p ) {
    return new SsoSettingsFile( p, n -> n.equals( "KC_SECRET" ) ? "s3cret" : null );
  }

  @Test
  public void editKeepsCommentsAndOtherSettings() {
    Map<String, String> changes = new LinkedHashMap<>();
    changes.put( "sso.registration.kc.client-id", "helix-server" );
    changes.put( "sso.role-map.data team", null );
    changes.put( "sso.role-map.helix-analysts", "Business Analyst" );
    String out = SsoSettingsFile.edit( FILE, changes, key -> false );
    assertEquals( String.join( "\n",
      "# Identity providers",
      "sso.registrations=kc",
      "sso.registration.kc.issuer-uri=https://idp.example.com/realms/helix",
      "sso.registration.kc.client-id=helix-server",
      "# the secret",
      "sso.registration.kc.client-secret=env:KC_SECRET",
      "sso.registration.kc.bearer-audience=helix",
      "sso.registration.kc.service-account.robot=svc",
      "sso.role-map.helix-admins=Administrator",
      "sso.reserved-user-names=admin",
      "",
      "# Added from the console's Single sign-on screen.",
      "sso.role-map.helix-analysts=Business Analyst",
      "" ), out );
  }

  @Test
  public void removesWhatThePredicateAccepts() {
    String out = SsoSettingsFile.edit( FILE, Map.of(), key -> key.startsWith( "sso.registration.kc." ) );
    assertFalse( out.contains( "sso.registration.kc" ) );
    assertTrue( out.contains( "# the secret" ) );
    assertTrue( out.contains( "sso.reserved-user-names=admin" ) );
  }

  @Test
  public void escapesKeysAndValuesSoTheyReadBack() {
    Map<String, String> changes = new LinkedHashMap<>();
    changes.put( "sso.role-map.a group=x:y", " Report Author" );
    changes.put( "sso.registration.kc.client-secret", "p\\w#d\nnext" );
    Properties p = SsoSettingsFile.parse( SsoSettingsFile.edit( FILE, changes, key -> false ) );
    assertEquals( " Report Author", p.getProperty( "sso.role-map.a group=x:y" ) );
    assertEquals( "p\\w#d\nnext", p.getProperty( "sso.registration.kc.client-secret" ) );
  }

  @Test
  public void aChangedKeySetTwiceKeepsOnlyTheNewValue() {
    String twice = "sso.default-role=A\nsso.default-role=B\n";
    Properties p = SsoSettingsFile.parse( SsoSettingsFile.edit( twice, Map.of( "sso.default-role", "C" ), key -> false ) );
    assertEquals( "C", p.getProperty( "sso.default-role" ) );
  }

  @Test
  public void writeChecksTheVersionAndTheResult() throws Exception {
    Path p = write( FILE );
    SsoSettingsFile f = file( p );
    SsoSettingsFile.Snapshot before = f.read();
    try {
      f.write( "not-the-version", Map.of(), key -> false );
      fail( "stale" );
    } catch ( SsoSettingsFile.StaleException expected ) {
      // nothing written
    }
    try {
      f.write( before.version(), Map.of( "sso.registration.kc.issuer-uri", "ftp://nowhere" ), key -> false );
      fail( "invalid" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "issuer-uri" ) );
    }
    assertEquals( FILE, Files.readString( p ) );

    SsoSettingsFile.Saved saved = f.write( before.version(), Map.of( "sso.auto-redirect", "true" ), key -> false );
    assertTrue( saved.settings().autoRedirect() );
    assertEquals( "s3cret", saved.settings().registration( "kc" ).clientSecret );
    assertNotEquals( before.version(), saved.version() );
    assertEquals( saved.version(), f.read().version() );
    if ( p.getFileSystem().supportedFileAttributeViews().contains( "posix" ) ) {
      assertEquals( "rw-------", PosixFilePermissions.toString( Files.getPosixFilePermissions( p ) ) );
    }
    try ( var files = Files.list( p.getParent() ) ) {
      assertEquals( 1, files.count() );
    }
  }
}
