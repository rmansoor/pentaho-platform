/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.platform.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * How browsers may keep a plugin's static files (CWBA-1230). A plugin's files used to go out with
 * {@code Cache-Control: max-age=<settings/max-age>} (a day for reporting, a month for some) and nothing to check them
 * by, at addresses with no version in them. After an upgrade, a browser kept the old JS and CSS until that ran out.
 *
 * <p>Now every file goes out with an ETag made from its bytes and {@code Cache-Control: no-cache}. The browser keeps the
 * file and asks each time whether it changed. Most answers are a 304 with no body. After an upgrade the ETag differs,
 * and the new file comes back.
 */
public final class PluginFileCaching {

  public static final String CACHE_CONTROL = "no-cache";

  private PluginFileCaching() {
  }

  /** A strong ETag for these bytes: the first 128 bits of their SHA-256, quoted. */
  public static String etag( byte[] bytes ) {
    try {
      byte[] digest = MessageDigest.getInstance( "SHA-256" ).digest( bytes );
      return '"' + HexFormat.of().formatHex( digest, 0, 16 ) + '"';
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( "SHA-256 is missing from this Java", e );
    }
  }

  /**
   * Whether an If-None-Match header names this ETag, so a 304 is the answer. A list of tags, weak tags ({@code W/"..."})
   * and {@code *} all count, as RFC 9110 says for If-None-Match.
   */
  public static boolean notModified( String ifNoneMatch, String etag ) {
    if ( ifNoneMatch == null || etag == null ) {
      return false;
    }
    String opaque = opaque( etag );
    for ( String tag : ifNoneMatch.split( "," ) ) {
      String t = tag.trim();
      if ( "*".equals( t ) || opaque.equals( opaque( t ) ) ) {
        return true;
      }
    }
    return false;
  }

  private static String opaque( String tag ) {
    return tag.startsWith( "W/" ) ? tag.substring( 2 ) : tag;
  }

  /** For tests and logs: the tag a text would get. */
  static String etag( String text ) {
    return etag( text.getBytes( StandardCharsets.UTF_8 ) );
  }
}
