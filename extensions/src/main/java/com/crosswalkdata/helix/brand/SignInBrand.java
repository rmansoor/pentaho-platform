/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.owasp.encoder.Encode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The brand on the sign-in page, PUCLogin.jsp (CWBA-1484): name, logo, favicon, colours and sign-in texts of the
 * published brand. The page is public, so only the public view is used ({@link BrandView#publicView}). Every method
 * returns text ready for the page: HTML escaped, URLs only of this server's brand files, colours only as the token
 * rules work them out. With the Helix default (or when the brand can't be read) the page is exactly as before: no
 * extra style, the Helix mark and texts. Never throws: a broken brand never blocks sign-in.
 */
public final class SignInBrand {

  private static final Logger log = LoggerFactory.getLogger( SignInBrand.class );

  /** The sign-in bundles' placeholder for the product's name. */
  public static final String PRODUCT = "{product}";
  public static final String DEFAULT_FAVICON = "/pentaho-style/favicon.ico";

  /**
   * The page's own colour variables (PUCLogin.jsp :root) and the brand token each comes from, per theme. With
   * Helix's tokens these give the page's values exactly (SignInBrandTest checks it).
   */
  static final Map<String, String> LIGHT = vars( "--hx-surface" );
  static final Map<String, String> DARK = vars( "--hx-bg" );

  private static final Pattern COLOR = Pattern.compile( "#[0-9a-f]{6}|rgb\\(\\d{1,3} \\d{1,3} \\d{1,3} / [0-9.]{1,6}\\)" );
  private static final String ASSETS = "(/[A-Za-z0-9_.-]+)*/api/helix/brand/assets/[0-9a-f]{32}\\.";
  private static final Pattern ASSET = Pattern.compile( ASSETS + "(png|jpg|ico)" );
  /**
   * The mark may also be an SVG (CWBA-1510): the server's rewritten copy, shown in an img (no script runs there) and
   * served with the sandbox CSP and nosniff. The favicon, apple-touch icon and panel are the PNG drawings or images.
   */
  private static final Pattern MARK = Pattern.compile( ASSETS + "(png|jpg|svg)" );

  private final boolean isDefault;
  private final String name;
  private final String mark;
  private final String favicon;
  private final String appleTouch;
  private final String panel;
  private final String claim;
  private final String subClaim;
  private final String notice;
  private final String style;

  private static Map<String, String> vars( String bg ) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put( "--bg", bg );
    m.put( "--surface", "--hx-surface" );
    m.put( "--ink", "--hx-fg" );
    m.put( "--soft", "--hx-fg-soft" );
    m.put( "--muted", "--hx-fg-muted" );
    m.put( "--line", "--hx-border-strong" );
    m.put( "--accent", "--hx-accent" );
    m.put( "--accent-hover", "--hx-accent-hover" );
    m.put( "--accent-ink", "--hx-accent-ink" );
    m.put( "--focus", "--hx-focus" );
    m.put( "--panel", "--hx-rail-bg" );
    m.put( "--panel-ink", "--hx-rail-fg-strong" );
    m.put( "--panel-soft", "--hx-rail-fg" );
    m.put( "--panel-line", "--hx-rail-divider" );
    m.put( "--panel-mark", "--hx-rail-mark" );
    return m;
  }

  private SignInBrand( boolean isDefault, String name, String mark, String favicon, String appleTouch, String panel,
                       String claim, String subClaim, String notice, String style ) {
    this.isDefault = isDefault;
    this.name = name;
    this.mark = mark;
    this.favicon = favicon;
    this.appleTouch = appleTouch;
    this.panel = panel;
    this.claim = claim;
    this.subClaim = subClaim;
    this.notice = notice;
    this.style = style;
  }

  /** Helix's own sign-in page. */
  public static SignInBrand helix() {
    return new SignInBrand( true, BrandView.HELIX, null, DEFAULT_FAVICON, null, null, null, null, null, "" );
  }

  /** The published brand of this server, in the page's language; Helix's own when it can't be read. */
  public static SignInBrand current( String contextPath, String language ) {
    try {
      BrandService s = BrandService.forServer();
      return of( s.published(), s.tokenMap(), contextPath, language );
    } catch ( RuntimeException | LinkageError e ) {
      log.warn( "Sign-in page: the brand can't be read, so Helix's own look is shown: {}", e.toString() );
      return helix();
    }
  }

  static SignInBrand of( BrandService.Snapshot s, JsonNode tokenMap, String contextPath, String language ) {
    try {
      if ( s == null || s.isDefault() ) {
        return helix();
      }
      Map<String, Object> v = BrandView.publicView( s, tokenMap, contextPath == null ? "" : contextPath, language );
      @SuppressWarnings( "unchecked" )
      Map<String, Object> logos = (Map<String, Object>) v.get( "logos" );
      @SuppressWarnings( "unchecked" )
      Map<String, Object> signin = (Map<String, Object>) v.get( "signin" );
      String favicon = rasterAsset( logos.get( "favicon" ) );
      return new SignInBrand( false, text( v.get( "name" ) ), markAsset( logos.get( "mark" ) ),
        favicon != null ? favicon : DEFAULT_FAVICON, rasterAsset( logos.get( "appleTouch" ) ),
        rasterAsset( signin.get( "panel" ) ),
        text( signin.get( "claim" ) ), text( signin.get( "subClaim" ) ), text( signin.get( "notice" ) ),
        style( s.pack().brand(), tokenMap ) );
    } catch ( RuntimeException e ) {
      log.warn( "Sign-in page: the brand can't be shown, so Helix's own look is shown: {}", e.toString() );
      return helix();
    }
  }

  /** The page's colour variables and font for the brand's changed themes; "" when it changes none. */
  static String style( JsonNode brand, JsonNode tokenMap ) {
    StringBuilder out = new StringBuilder();
    BrandTokens t = BrandTokens.of( brand, tokenMap );
    if ( t.changes( "light" ) ) {
      out.append( ":root{" ).append( declarations( t.derive( "light" ), LIGHT ) ).append( '}' );
    }
    if ( t.changes( "dark" ) ) {
      out.append( "@media (prefers-color-scheme:dark){:root{" ).append( declarations( t.derive( "dark" ), DARK ) )
        .append( "}}" );
    }
    String font = BrandCss.fontStack( brand.path( "fonts" ).path( "sans" ) );
    if ( font != null && !brand.path( "fonts" ).path( "sans" ).isObject() ) {
      // the fixed list only: uploaded fonts are not served to the sign-in page yet
      out.append( "body{font-family:" ).append( font ).append( '}' );
    }
    return out.toString();
  }

  private static String declarations( Map<String, String> tokens, Map<String, String> vars ) {
    StringBuilder out = new StringBuilder();
    for ( Map.Entry<String, String> e : vars.entrySet() ) {
      String value = tokens.get( e.getValue() );
      if ( value != null && COLOR.matcher( value ).matches() ) {
        out.append( e.getKey() ).append( ':' ).append( value ).append( ';' );
      }
    }
    return out.toString();
  }

  static String rasterAsset( Object url ) {
    return url instanceof String && ASSET.matcher( (String) url ).matches() ? (String) url : null;
  }

  static String markAsset( Object url ) {
    return url instanceof String && MARK.matcher( (String) url ).matches() ? (String) url : null;
  }

  private static String text( Object o ) {
    return o instanceof String && !( (String) o ).isBlank() ? (String) o : null;
  }

  // ------------------------------------------------------------------ for the page (all escaped)

  public boolean isDefault() {
    return isDefault;
  }

  /** The product's name, HTML escaped. */
  public String name() {
    return Encode.forHtml( name );
  }

  /** A bundle text with {product} replaced by the escaped name. The bundle text is trusted HTML (as before). */
  public String product( String bundleText ) {
    return bundleText == null ? null : bundleText.replace( PRODUCT, name() );
  }

  /** The mark's URL for an img src, escaped; null keeps the Helix mark. */
  public String markUrl() {
    return mark == null ? null : Encode.forHtmlAttribute( mark );
  }

  /** The favicon's URL, escaped. */
  public String faviconUrl() {
    return Encode.forHtmlAttribute( favicon );
  }

  /** The apple-touch icon's URL, escaped; null when none. */
  public String appleTouchUrl() {
    return appleTouch == null ? null : Encode.forHtmlAttribute( appleTouch );
  }

  /** The claim, escaped; or the bundle's (trusted) text. */
  public String claim( String bundleText ) {
    return claim == null ? bundleText : Encode.forHtml( claim );
  }

  public String subClaim( String bundleText ) {
    return subClaim == null ? bundleText : Encode.forHtml( subClaim );
  }

  /** The notice under the form, escaped; null when none. */
  public String notice() {
    return notice == null ? null : Encode.forHtml( notice );
  }

  /** CSS to add to the page's style: colours, font and panel image; "" for Helix. */
  public String style() {
    if ( isDefault ) {
      return "";
    }
    StringBuilder out = new StringBuilder( style );
    // the Helix artwork is drawn in Helix's colours: a brand shows its own panel image, or the plain panel colour
    out.append( ".panel svg.art{display:none}" );
    if ( panel != null ) {
      out.append( ".panel{background:var(--panel) url(\"" ).append( panel )
        .append( "\") center/cover no-repeat}" );
    }
    if ( mark != null ) {
      out.append( ".brand img{width:30px;height:30px;object-fit:contain;border-radius:6px}" );
    }
    return out.toString();
  }
}
