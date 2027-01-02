/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the API shows of a brand (CWBA-1483), as docs/api/brand-v1.openapi.yaml: the public view (anyone, also before
 * sign-in: names, logos, colours, font, sign-in texts, links, legal) and the bootstrap view (after sign-in: also e-mail,
 * reports, layout, and for Manage Branding users the problem flag). Texts are in one language with the top-level ones
 * as fallback; "localized" itself is never returned.
 */
public final class BrandView {

  public static final String HELIX = "Helix";
  public static final String HELIX_FONT = "Plus Jakarta Sans";
  static final List<String> LOGO_SLOTS = List.of( "mark", "wordmarkLight", "wordmarkDark", "favicon", "appleTouch" );

  private BrandView() {
  }

  /**
   * @param contextPath the web app's path, e.g. /pentaho
   * @param language    the wanted language tag (de, pt-BR); null for the top-level texts
   */
  public static Map<String, Object> publicView( BrandService.Snapshot s, JsonNode tokenMap, String contextPath,
                                                String language ) {
    JsonNode b = s.pack().brand();
    JsonNode loc = localized( b, language );
    String api = contextPath + "/api/helix/brand";
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "schema", BrandSchema.VERSION );
    m.put( "tenant", s.tenant() );
    m.put( "id", text( b, "id" ) );
    m.put( "revision", s.revision() );
    m.put( "hash", s.hash() );
    m.put( "isDefault", s.isDefault() );
    String name = pick( loc, "name", b.path( "name" ) );
    m.put( "name", name == null ? HELIX : name );
    String shortName = pick( loc, "shortName", b.path( "shortName" ) );
    m.put( "shortName", shortName != null ? shortName : name != null ? name : HELIX );
    m.put( "tagline", pick( loc, "tagline", b.path( "tagline" ) ) );
    m.put( "language", loc.isMissingNode() || language == null ? "en" : languageKey( b, language ) );
    Map<String, Object> logos = new LinkedHashMap<>();
    for ( String slot : LOGO_SLOTS ) {
      // browsers show SVG marks and word marks; favicons and the apple-touch icon get the PNG drawing (CWBA-1494)
      logos.put( slot, RASTER_SLOTS.contains( slot ) ? rasterUrl( s, api, b.path( "logos" ).path( slot ) )
        : url( s, api, b.path( "logos" ).path( slot ) ) );
    }
    m.put( "logos", logos );
    m.put( "css", contextPath + "/api/helix/brand.css?v=" + s.hash() );
    m.put( "colors", colors( b, tokenMap ) );
    m.put( "font", font( b.path( "fonts" ).path( "sans" ) ) );
    // the same for everyone, so public: the sign-in page can match the console (CWBA-1499)
    Map<String, Object> shared = new LinkedHashMap<>();
    shared.put( "navPosition", BrandNav.navPosition( b ) );
    shared.put( "railCollapsed", BrandNav.railCollapsed( b ) );
    m.put( "layout", shared );
    Map<String, Object> signin = new LinkedHashMap<>();
    signin.put( "claim", pick( loc, "claim", b.path( "signin" ).path( "claim" ) ) );
    signin.put( "subClaim", pick( loc, "subClaim", b.path( "signin" ).path( "subClaim" ) ) );
    signin.put( "notice", pick( loc, "notice", b.path( "signin" ).path( "notice" ) ) );
    signin.put( "panel", url( s, api, b.path( "signin" ).path( "panel" ) ) );
    m.put( "signin", signin );
    Map<String, Object> links = new LinkedHashMap<>();
    for ( String k : List.of( "help", "support", "supportEmail", "status" ) ) {
      links.put( k, text( b.path( "links" ), k ) );
    }
    m.put( "links", links );
    Map<String, Object> legal = new LinkedHashMap<>();
    legal.put( "footer", pick( loc, "legalFooter", b.path( "legal" ).path( "footer" ) ) );
    legal.put( "terms", text( b.path( "legal" ), "terms" ) );
    legal.put( "privacy", text( b.path( "legal" ), "privacy" ) );
    m.put( "legal", legal );
    return m;
  }

  /** The bootstrap's brand block for a user with no roles known (no navigation rule applies but "*"). */
  public static Map<String, Object> bootstrapView( BrandService.Snapshot s, JsonNode tokenMap, String contextPath,
                                                   String language, boolean canManageBranding ) {
    return bootstrapView( s, tokenMap, contextPath, language, canManageBranding, List.of() );
  }

  /**
   * The bootstrap's brand block: the public view plus e-mail, reports, layout, and the problem for managers. The layout
   * holds the navigation worked out for this user ({@code layout.nav}, {@link BrandNav#resolve}), never the rules.
   */
  public static Map<String, Object> bootstrapView( BrandService.Snapshot s, JsonNode tokenMap, String contextPath,
                                                   String language, boolean canManageBranding,
                                                   java.util.Collection<String> roles ) {
    Map<String, Object> m = publicView( s, tokenMap, contextPath, language );
    JsonNode b = s.pack().brand();
    JsonNode loc = localized( b, language );
    String api = contextPath + "/api/helix/brand";
    Map<String, Object> email = new LinkedHashMap<>();
    email.put( "senderName", text( b.path( "email" ), "senderName" ) );
    email.put( "footer", pick( loc, "emailFooter", b.path( "email" ).path( "footer" ) ) );
    m.put( "email", email );
    Map<String, Object> reports = new LinkedHashMap<>();
    reports.put( "pdfCreator", text( b.path( "reports" ), "pdfCreator" ) );
    String slot = b.path( "reports" ).path( "companyLogo" ).asText( "pdf" );
    reports.put( "companyLogo", rasterUrl( s, api, b.path( "logos" ).path( slot ) ) );
    m.put( "reports", reports );
    Map<String, Object> layout = new LinkedHashMap<>();
    layout.put( "navPosition", BrandNav.navPosition( b ) );
    layout.put( "railCollapsed", BrandNav.railCollapsed( b ) );
    JsonNode banner = b.path( "layout" ).path( "homeBanner" );
    if ( banner.isObject() ) {
      Map<String, Object> hb = new LinkedHashMap<>();
      hb.put( "text", pick( loc, "bannerText", banner.path( "text" ) ) );
      hb.put( "linkText", pick( loc, "bannerLinkText", banner.path( "linkText" ) ) );
      hb.put( "linkUrl", text( banner, "linkUrl" ) );
      layout.put( "homeBanner", hb );
    } else {
      layout.put( "homeBanner", null );
    }
    layout.put( "nav", BrandNav.resolve( b, language, roles, canManageBranding ) );
    layout.put( "home", BrandNav.home( b, language, roles ) );
    m.put( "layout", layout );
    m.put( "problem", canManageBranding ? s.problem() : null );
    return m;
  }

  /** The base colours after defaults, and the chart colours; null when the pack sets no colours. */
  static Map<String, Object> colors( JsonNode brand, JsonNode tokenMap ) {
    JsonNode c = brand.path( "colors" );
    if ( !c.isObject() || c.size() == 0 ) {
      return null;
    }
    BrandTokens t = BrandTokens.of( brand, tokenMap );
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "light", t.baseColors( "light" ) );
    m.put( "dark", t.baseColors( "dark" ) );
    List<String> chart = new ArrayList<>();
    c.path( "chart" ).forEach( n -> chart.add( n.asText().toLowerCase( Locale.ROOT ) ) );
    m.put( "chart", chart );
    return m;
  }

  static String font( JsonNode sans ) {
    if ( sans.isTextual() ) {
      return sans.asText();
    }
    if ( sans.isObject() ) {
      return sans.path( "family" ).asText( HELIX_FONT );
    }
    return HELIX_FONT;
  }

  /** Slots shown where SVG can't go: they get PNG (an SVG logo's drawing). */
  static final List<String> RASTER_SLOTS = List.of( "favicon", "appleTouch", "email", "pdf" );

  private static String rasterUrl( BrandService.Snapshot s, String api, JsonNode path ) {
    if ( !path.isTextual() ) {
      return null;
    }
    String asset = s.rasterAsset( path.asText() );
    return asset == null ? null : api + "/assets/" + asset;
  }

  private static String url( BrandService.Snapshot s, String api, JsonNode path ) {
    if ( !path.isTextual() ) {
      return null;
    }
    String asset = s.asset( path.asText() );
    return asset == null ? null : api + "/assets/" + asset;
  }

  private static String text( JsonNode n, String field ) {
    JsonNode v = n.path( field );
    return v.isTextual() ? v.asText() : null;
  }

  private static String pick( JsonNode localized, String field, JsonNode fallback ) {
    JsonNode v = localized.path( field );
    if ( v.isTextual() ) {
      return v.asText();
    }
    return fallback.isTextual() ? fallback.asText() : null;
  }

  /** The pack's texts for a language: the exact tag (pt-BR), else its language (pt); missing when none. */
  static JsonNode localized( JsonNode brand, String language ) {
    String key = language == null ? null : languageKey( brand, language );
    return key == null ? com.fasterxml.jackson.databind.node.MissingNode.getInstance()
      : brand.path( "localized" ).path( key );
  }

  private static String languageKey( JsonNode brand, String language ) {
    JsonNode l = brand.path( "localized" );
    String tag = language.replace( '_', '-' );
    if ( l.has( tag ) ) {
      return tag;
    }
    String lang = tag.contains( "-" ) ? tag.substring( 0, tag.indexOf( '-' ) ) : tag;
    lang = lang.toLowerCase( Locale.ROOT );
    return l.has( lang ) ? lang : null;
  }
}
