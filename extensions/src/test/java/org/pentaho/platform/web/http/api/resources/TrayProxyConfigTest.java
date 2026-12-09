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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TrayProxyConfigTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static Properties props( String... kv ) {
    Properties p = new Properties();
    for ( int i = 0; i < kv.length; i += 2 ) {
      p.setProperty( kv[ i ], kv[ i + 1 ] );
    }
    return p;
  }

  @Test
  public void aMissingFileOrEnabledFalseIsDisabled() throws Exception {
    assertFalse( TrayProxyConfig.load( tmp.getRoot().toPath().resolve( "nope.properties" ), v -> v ).isEnabled() );
    assertFalse( TrayProxyConfig.from( props( "tray.enabled", "false", "tray.url", "http://t" ), v -> v ).isEnabled() );
    assertFalse( TrayProxyConfig.from( props(), v -> v ).isEnabled() );
  }

  @Test
  public void readsTheShippedFileAsDisabled() throws Exception {
    Path shipped = Path.of( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/tray.properties" );
    assertTrue( "shipped file is present", Files.isRegularFile( shipped ) );
    assertFalse( TrayProxyConfig.load( shipped, v -> v ).isEnabled() );
  }

  @Test
  public void aCompleteConfigIsUsable() throws Exception {
    Path f = tmp.newFile( "tray.properties" ).toPath();
    Files.write( f, ( "tray.enabled=true\ntray.url=https://tray.internal:8443/\ntray.adminToken=ENC:abc\n"
      + "tray.timeoutMs=2500\n" ).getBytes( StandardCharsets.UTF_8 ) );
    TrayProxyConfig c = TrayProxyConfig.load( f, v -> v.equals( "ENC:abc" ) ? "decrypted" : v );
    assertTrue( c.isUsable() );
    assertEquals( "https://tray.internal:8443", c.getUrl() );
    assertEquals( "decrypted", c.getAdminToken() );
    assertEquals( 2500, c.getTimeoutMs() );
    assertNull( c.getProblem() );
    assertFalse( c.toString().contains( "decrypted" ) );
  }

  @Test
  public void problemsAreListedTogether() {
    TrayProxyConfig c = TrayProxyConfig.from( props( "tray.enabled", "TRUE", "tray.url", "ftp://tray",
      "tray.timeoutMs", "abc" ), v -> v );
    assertTrue( c.isEnabled() );
    assertFalse( c.isUsable() );
    assertTrue( c.getProblem(), c.getProblem().contains( "http or https" ) );
    assertTrue( c.getProblem(), c.getProblem().contains( "tray.adminToken is not set" ) );
    assertTrue( c.getProblem(), c.getProblem().contains( "tray.timeoutMs is not a number" ) );
    assertEquals( TrayProxyConfig.DEFAULT_TIMEOUT_MS, c.getTimeoutMs() );
  }

  @Test
  public void aTokenThatCantBeDecryptedIsAProblem() {
    TrayProxyConfig c = TrayProxyConfig.from( props( "tray.enabled", "true", "tray.url", "http://tray:8070",
      "tray.adminToken", "ENC:broken" ), v -> {
        throw new IllegalStateException( "bad" );
      } );
    assertFalse( c.isUsable() );
    assertTrue( c.getProblem().contains( "can't be decrypted" ) );
  }

  @Test
  public void aTinyTimeoutIsRefused() {
    TrayProxyConfig c = TrayProxyConfig.from( props( "tray.enabled", "true", "tray.url", "http://tray:8070",
      "tray.adminToken", "t", "tray.timeoutMs", "5" ), v -> v );
    assertTrue( c.getProblem().contains( "at least 100" ) );
  }
}
