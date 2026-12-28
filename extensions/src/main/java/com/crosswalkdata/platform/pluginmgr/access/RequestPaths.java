/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Optional;

/**
 * The path a request asks for, the way the servlets will see it (CWBA-1130, design section 5b), so a check on it can't
 * be stepped around with another spelling of the same path. Matching stays case-sensitive, as the servlets match.
 */
public final class RequestPaths {

  private RequestPaths() {
  }

  /**
   * The request URI without the context path, normalised: percent-decoded once; path parameters ({@code ;jsessionid=…})
   * removed; {@code .} and {@code ..} segments resolved; {@code //} collapsed. Empty when the path must be refused: an
   * encoded {@code /}, {@code \} or {@code .}, a backslash, a {@code ..} that leaves the root, a control character, or
   * a percent sign that doesn't decode.
   */
  public static Optional<String> normalise( String requestUri, String contextPath ) {
    if ( requestUri == null ) {
      return Optional.empty();
    }
    String raw = requestUri;
    String context = contextPath == null ? "" : contextPath;
    if ( !context.isEmpty() && raw.startsWith( context ) ) {
      raw = raw.substring( context.length() );
    }
    String lower = raw.toLowerCase( Locale.ROOT );
    if ( lower.contains( "%2f" ) || lower.contains( "%5c" ) || lower.contains( "%2e" ) || raw.indexOf( '\\' ) >= 0 ) {
      return Optional.empty();
    }
    String decoded;
    try {
      decoded = decodeOnce( raw );
    } catch ( IllegalArgumentException e ) {
      return Optional.empty();
    }
    if ( decoded.indexOf( '\\' ) >= 0 || decoded.chars().anyMatch( c -> c < 0x20 || c == 0x7f ) ) {
      return Optional.empty();
    }
    Deque<String> parts = new ArrayDeque<>();
    for ( String segment : decoded.split( "/", -1 ) ) {
      int semi = segment.indexOf( ';' );
      String s = semi >= 0 ? segment.substring( 0, semi ) : segment;
      if ( s.isEmpty() || s.equals( "." ) ) {
        continue;
      }
      if ( s.equals( ".." ) ) {
        if ( parts.isEmpty() ) {
          return Optional.empty();
        }
        parts.pollLast();
        continue;
      }
      parts.addLast( s );
    }
    StringBuilder out = new StringBuilder();
    for ( String s : parts ) {
      out.append( '/' ).append( s );
    }
    return Optional.of( out.length() == 0 ? "/" : out.toString() );
  }

  /** Percent-decoding of a path: a {@code +} stays a plus. */
  private static String decodeOnce( String s ) {
    if ( s.indexOf( '%' ) < 0 ) {
      return s;
    }
    byte[] out = new byte[ s.length() * 3 ];
    int n = 0;
    for ( int i = 0; i < s.length(); i++ ) {
      char c = s.charAt( i );
      if ( c == '%' ) {
        if ( i + 2 >= s.length() ) {
          throw new IllegalArgumentException( "bad escape" );
        }
        int hi = Character.digit( s.charAt( i + 1 ), 16 );
        int lo = Character.digit( s.charAt( i + 2 ), 16 );
        if ( hi < 0 || lo < 0 ) {
          throw new IllegalArgumentException( "bad escape" );
        }
        out[ n++ ] = (byte) ( ( hi << 4 ) + lo );
        i += 2;
      } else {
        byte[] b = String.valueOf( c ).getBytes( StandardCharsets.UTF_8 );
        if ( Character.isHighSurrogate( c ) && i + 1 < s.length() ) {
          b = s.substring( i, i + 2 ).getBytes( StandardCharsets.UTF_8 );
          i++;
        }
        System.arraycopy( b, 0, out, n, b.length );
        n += b.length;
      }
    }
    return new String( out, 0, n, StandardCharsets.UTF_8 );
  }
}
