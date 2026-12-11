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


package org.pentaho.platform.tray;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.function.UnaryOperator;

/**
 * Settings for the Tray proxy, from {@code pentaho-solutions/system/helix-tray/tray.properties}:
 *
 * <pre>
 * tray.enabled=true
 * tray.url=https://tray.internal:8443
 * tray.adminToken=ENC:...   (or plain text)
 * tray.timeoutMs=5000
 * </pre>
 *
 * The admin token is never exposed by this class's {@link #toString()}.
 */
public final class TrayProxyConfig {

  public static final String FILE = "system/helix-tray/tray.properties";
  static final int DEFAULT_TIMEOUT_MS = 5000;

  private static final TrayProxyConfig DISABLED = new TrayProxyConfig( false, null, null, DEFAULT_TIMEOUT_MS, null );

  private final boolean enabled;
  private final String url;
  private final String adminToken;
  private final int timeoutMs;
  /** Why an enabled config can't be used, or null. */
  private final String problem;

  private TrayProxyConfig( boolean enabled, String url, String adminToken, int timeoutMs, String problem ) {
    this.enabled = enabled;
    this.url = url;
    this.adminToken = adminToken;
    this.timeoutMs = timeoutMs;
    this.problem = problem;
  }

  public static TrayProxyConfig disabled() {
    return DISABLED;
  }

  /**
   * Reads the settings. {@code decrypt} turns an {@code ENC:} value into plain text (PasswordHelper in production).
   * A missing file means disabled.
   */
  public static TrayProxyConfig load( Path file, UnaryOperator<String> decrypt ) {
    if ( file == null || !Files.isRegularFile( file ) ) {
      return DISABLED;
    }
    Properties p = new Properties();
    try ( InputStream in = Files.newInputStream( file ) ) {
      p.load( in );
    } catch ( IOException e ) {
      return new TrayProxyConfig( true, null, null, DEFAULT_TIMEOUT_MS, "can't read " + file + ": " + e.getMessage() );
    }
    return from( p, decrypt );
  }

  static TrayProxyConfig from( Properties p, UnaryOperator<String> decrypt ) {
    boolean enabled = "true".equalsIgnoreCase( trim( p.getProperty( "tray.enabled" ) ) );
    if ( !enabled ) {
      return DISABLED;
    }
    String url = trim( p.getProperty( "tray.url" ) );
    String rawToken = trim( p.getProperty( "tray.adminToken" ) );
    int timeout = DEFAULT_TIMEOUT_MS;
    String timeoutValue = trim( p.getProperty( "tray.timeoutMs" ) );
    StringBuilder problems = new StringBuilder();
    if ( timeoutValue != null ) {
      try {
        timeout = Integer.parseInt( timeoutValue );
        if ( timeout < 100 ) {
          problems.append( "tray.timeoutMs must be at least 100; " );
          timeout = DEFAULT_TIMEOUT_MS;
        }
      } catch ( NumberFormatException e ) {
        problems.append( "tray.timeoutMs is not a number; " );
      }
    }
    if ( url == null ) {
      problems.append( "tray.url is not set; " );
    } else {
      try {
        URI uri = new URI( url );
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase( Locale.ROOT );
        if ( ( !scheme.equals( "http" ) && !scheme.equals( "https" ) ) || uri.getHost() == null ) {
          problems.append( "tray.url must be an http or https URL; " );
        }
      } catch ( Exception e ) {
        problems.append( "tray.url is not a valid URL; " );
      }
      if ( url.endsWith( "/" ) ) {
        url = url.substring( 0, url.length() - 1 );
      }
    }
    String token = null;
    if ( rawToken == null ) {
      problems.append( "tray.adminToken is not set; " );
    } else {
      try {
        token = decrypt.apply( rawToken );
      } catch ( RuntimeException e ) {
        problems.append( "tray.adminToken can't be decrypted; " );
      }
      if ( token != null && token.isEmpty() ) {
        problems.append( "tray.adminToken is empty; " );
        token = null;
      }
    }
    String problem = problems.length() == 0 ? null : problems.substring( 0, problems.length() - 2 );
    return new TrayProxyConfig( true, url, token, timeout, problem );
  }

  private static String trim( String s ) {
    if ( s == null ) {
      return null;
    }
    String t = s.trim();
    return t.isEmpty() ? null : t;
  }

  public boolean isEnabled() {
    return enabled;
  }

  /** Enabled and complete. */
  public boolean isUsable() {
    return enabled && problem == null;
  }

  /** Tray base URL without a trailing slash. */
  public String getUrl() {
    return url;
  }

  String getAdminToken() {
    return adminToken;
  }

  public int getTimeoutMs() {
    return timeoutMs;
  }

  public String getProblem() {
    return problem;
  }

  @Override
  public String toString() {
    return enabled ? "TrayProxyConfig[url=" + url + ", timeoutMs=" + timeoutMs + ", adminToken="
      + ( adminToken == null ? "none" : "****" ) + ( problem == null ? "" : ", problem=" + problem ) + "]"
      : "TrayProxyConfig[disabled]";
  }
}
