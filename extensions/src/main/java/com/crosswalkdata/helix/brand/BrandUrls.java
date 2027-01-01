/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * URL rules beyond the schema's pattern (CWBA-1481): a link is an https URL with a host and no user name or password in
 * it (https://bank.example@evil.example), or a path on this server. Checked for every link field of brand.json.
 */
public final class BrandUrls {

  /** Where brand.json has links: group, field. */
  static final List<String[]> FIELDS = List.of( new String[] { "links", "help" }, new String[] { "links", "support" },
    new String[] { "links", "status" }, new String[] { "legal", "terms" }, new String[] { "legal", "privacy" } );

  private BrandUrls() {
  }

  /** The problem with one link, or null when it is fine. */
  public static String problem( String url ) {
    if ( url == null ) {
      return null;
    }
    if ( url.startsWith( "/" ) ) {
      if ( url.startsWith( "//" ) || url.startsWith( "/\\" ) ) {
        return "must not start with // (that is another site)";
      }
      try {
        URI u = new URI( url );
        return u.getScheme() == null && u.getHost() == null ? null : "is not a path on this server";
      } catch ( URISyntaxException e ) {
        return "is not a valid path";
      }
    }
    try {
      URI u = new URI( url );
      if ( !"https".equals( u.getScheme() == null ? null : u.getScheme().toLowerCase( Locale.ROOT ) ) ) {
        return "must start with https://";
      }
      if ( u.getHost() == null || u.getHost().isEmpty() ) {
        return "has no host name";
      }
      if ( u.getRawUserInfo() != null ) {
        return "must not hold a user name or password";
      }
      return null;
    } catch ( URISyntaxException e ) {
      return "is not a valid URL";
    }
  }

  public static void check( JsonNode brand, List<BrandProblem> errors ) {
    for ( String[] f : FIELDS ) {
      JsonNode v = brand.path( f[ 0 ] ).path( f[ 1 ] );
      String p = v.isTextual() ? problem( v.asText() ) : null;
      if ( p != null ) {
        errors.add( BrandProblem.of( f[ 0 ] + "." + f[ 1 ], "URL", f[ 0 ] + "." + f[ 1 ] + " " + p ) );
      }
    }
    JsonNode banner = brand.path( "layout" ).path( "homeBanner" ).path( "linkUrl" );
    String p = banner.isTextual() ? problem( banner.asText() ) : null;
    if ( p != null ) {
      errors.add( BrandProblem.of( "layout.homeBanner.linkUrl", "URL", "layout.homeBanner.linkUrl " + p ) );
    }
  }
}
