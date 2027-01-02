/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The brand on the sign-in page (CWBA-1484): Helix's page unchanged by default, the brand escaped and checked. */
public class SignInBrandTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final ObjectMapper JSON = new ObjectMapper();
  static final Path JSP = BrandContractTest.REPO.resolve( "assemblies/pentaho-war/src/main/webapp/jsp/PUCLogin.jsp" );
  static final Path BUNDLES = BrandContractTest.REPO.resolve(
    "extensions/src/main/resources/org/pentaho/platform/web/jsp/messages" );
  BrandService service;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    service = new BrandService( tmp.getRoot().toPath().resolve( "helix-brand" ), BrandStore.DEFAULT_TENANT,
      new BrandServiceTest.TestClock(), new BrandValidator() );
  }

  SignInBrand publish( String sample ) throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( sample ), false ) ),
      "admin", false );
    service.publish( "admin", null );
    return SignInBrand.of( service.published(), service.tokenMap(), "/pentaho", null );
  }

  SignInBrand publishBrand( String brandJson ) throws Exception {
    service.saveDraft( JSON.readTree( brandJson ), "admin" );
    service.publish( "admin", null );
    return SignInBrand.of( service.published(), service.tokenMap(), "/pentaho", null );
  }

  /** The page's :root variables, light or dark, as PUCLogin.jsp writes them for Helix. */
  static Map<String, String> pageVars( boolean dark ) throws Exception {
    String jsp = Files.readString( JSP );
    Matcher m = Pattern.compile( dark ? "@media \\(prefers-color-scheme:dark\\)\\{:root\\{([^}]*)\\}" : "  :root\\{([^}]*)\\}" )
      .matcher( jsp );
    assertTrue( m.find() );
    Map<String, String> out = new LinkedHashMap<>();
    for ( String decl : m.group( 1 ).split( ";" ) ) {
      String[] kv = decl.split( ":", 2 );
      if ( kv.length == 2 && kv[ 0 ].startsWith( "--" ) ) {
        out.put( kv[ 0 ].trim(), kv[ 1 ].trim() );
      }
    }
    return out;
  }

  @Ignore( "helix-10.1: waits for the Helix sign-in page (CWBA-335) and its bundles" )
  @Test
  public void withHelixTokensThePageVariablesAreThePagesOwn() throws Exception {
    JsonNode helix = service.tokenMap().path( "helix" );
    for ( boolean dark : new boolean[] { false, true } ) {
      Map<String, String> page = pageVars( dark );
      Map<String, String> vars = dark ? SignInBrand.DARK : SignInBrand.LIGHT;
      JsonNode tokens = helix.path( dark ? "dark" : "light" );
      for ( Map.Entry<String, String> e : vars.entrySet() ) {
        if ( page.containsKey( e.getKey() ) ) {
          assertEquals( ( dark ? "dark " : "light " ) + e.getKey(), page.get( e.getKey() ),
            tokens.path( e.getValue() ).asText() );
        }
      }
      if ( !dark ) {
        for ( String v : page.keySet() ) {
          assertTrue( "the page's " + v + " comes from the brand or is a status colour",
            vars.containsKey( v ) || v.startsWith( "--danger" ) || v.startsWith( "--warn" ) );
        }
      }
    }
  }

  @Test
  public void theDefaultBrandLeavesThePageAsItWas() throws Exception {
    for ( SignInBrand b : List.of( SignInBrand.helix(),
      SignInBrand.of( service.published(), service.tokenMap(), "/pentaho", "de" ) ) ) {
      assertTrue( b.isDefault() );
      assertEquals( "Helix", b.name() );
      assertEquals( "", b.style() );
      assertNull( b.markUrl() );
      assertNull( b.appleTouchUrl() );
      assertNull( b.notice() );
      assertEquals( SignInBrand.DEFAULT_FAVICON, b.faviconUrl() );
      assertEquals( "Sign in to Helix", b.product( "Sign in to {product}" ) );
      assertEquals( "Your <b>data</b>", b.claim( "Your <b>data</b>" ) );
    }
  }

  @Test
  public void aPublishedPackGivesNameLogosTextsAndColours() throws Exception {
    JsonNode sample = BrandContractTest.sample( "acme-analytics" );
    SignInBrand b = publish( "acme-analytics" );
    assertFalse( b.isDefault() );
    assertEquals( sample.path( "name" ).asText(), b.name() );
    assertTrue( b.markUrl(), b.markUrl().matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );
    assertTrue( b.faviconUrl().startsWith( "/pentaho/api/helix/brand/assets/" ) );
    assertEquals( sample.path( "signin" ).path( "claim" ).asText(), b.claim( "x" ) );
    assertEquals( sample.path( "signin" ).path( "notice" ).asText(), b.notice() );
    String css = b.style();
    String accent = sample.path( "colors" ).path( "light" ).path( "accent" ).asText().toLowerCase();
    assertTrue( css, css.startsWith( ":root{--bg:" ) );
    assertTrue( css, css.contains( "--accent:" + accent + ";" ) );
    assertTrue( css, css.contains( "@media (prefers-color-scheme:dark){:root{" ) );
    assertTrue( css, css.contains( ".panel svg.art{display:none}" ) );
    assertTrue( css, css.contains( ".panel{background:var(--panel) url(\"/pentaho/api/helix/brand/assets/" ) );
    assertEquals( "Sign in to " + sample.path( "name" ).asText(), b.product( "Sign in to {product}" ) );
  }

  @Test
  public void textsAreInThePagesLanguage() throws Exception {
    publish( "acme-analytics" );
    JsonNode localized = BrandContractTest.sample( "acme-analytics" ).path( "localized" );
    String lang = localized.fieldNames().next();
    SignInBrand b = SignInBrand.of( service.published(), service.tokenMap(), "/pentaho", lang );
    if ( localized.path( lang ).has( "claim" ) ) {
      assertEquals( localized.path( lang ).path( "claim" ).asText(), b.claim( "x" ) );
    }
    if ( localized.path( lang ).has( "name" ) ) {
      assertEquals( localized.path( lang ).path( "name" ).asText(), b.name() );
    }
  }

  @Test
  public void aBrandWithoutLogoOrColoursKeepsHelixColoursAndShowsNoHelixMark() throws Exception {
    SignInBrand b = publishBrand( "{\"schema\":1,\"name\":\"Plain Co\"}" );
    assertFalse( b.isDefault() );
    assertNull( b.markUrl() );
    assertEquals( SignInBrand.DEFAULT_FAVICON, b.faviconUrl() );
    assertEquals( ".panel svg.art{display:none}", b.style() );
    assertEquals( "x", b.claim( "x" ) );
  }

  @Test
  public void everythingFromTheBrandIsEscaped() throws Exception {
    // the schema refuses < > in texts; & and quotes are allowed and must come out escaped
    SignInBrand b = publishBrand( "{\"schema\":1,\"name\":\"Smith & \\\"Sons\\\" 'Ltd'\","
      + "\"signin\":{\"claim\":\"Tom & Jerry's\",\"subClaim\":\"A \\\"quote\\\"\",\"notice\":\"R&D only\"}}" );
    assertEquals( "Smith &amp; &#34;Sons&#34; &#39;Ltd&#39;", b.name() );
    assertEquals( "Tom &amp; Jerry&#39;s", b.claim( "x" ) );
    assertEquals( "A &#34;quote&#34;", b.subClaim( "x" ) );
    assertEquals( "R&amp;D only", b.notice() );
    assertEquals( "Sign in to Smith &amp; &#34;Sons&#34; &#39;Ltd&#39;", b.product( "Sign in to {product}" ) );
  }

  @Test
  public void aStoredPackWithUnsafeValuesNeverReachesThePage() throws Exception {
    // a pack changed on disk behind the server's back: the service refuses it (INVALID) and Helix's page is shown
    publish( "lakeside-health" );
    Path brand = tmp.getRoot().toPath().resolve( "helix-brand/default/revisions/1/brand.json" );
    ObjectNode n = (ObjectNode) JSON.readTree( brand.toFile() );
    n.put( "name", "</title><script>alert(1)</script>" );
    ( (ObjectNode) n.with( "colors" ).with( "light" ) ).put( "accent", "red;}body{display:none" );
    Files.writeString( brand, n.toString() );
    service.refresh();
    SignInBrand b = SignInBrand.of( service.published(), service.tokenMap(), "/pentaho", null );
    assertTrue( b.isDefault() );
    assertEquals( "", b.style() );
    // and the page's own escaping still holds for whatever the view gives
    assertFalse( SignInBrand.helix().product( "{product}" ).contains( "<" ) );
  }

  @Test
  public void onlyTheServersOwnBrandFilesAreLinked() throws Exception {
    publish( "acme-analytics" );
    SignInBrand odd = SignInBrand.of( service.published(), service.tokenMap(), "/pen\"aho", null );
    assertNull( "a context path that isn't plain gives no links", odd.markUrl() );
    assertEquals( SignInBrand.DEFAULT_FAVICON, odd.faviconUrl() );
    assertFalse( odd.style().contains( "url(" ) );
  }

  @Test
  public void aServerAtTheRootLinksItsFilesToo() throws Exception {
    publish( "acme-analytics" );
    SignInBrand root = SignInBrand.of( service.published(), service.tokenMap(), "", null );
    assertTrue( root.markUrl(), root.markUrl().matches( "/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );
    SignInBrand deep = SignInBrand.of( service.published(), service.tokenMap(), "/apps/helix-1", null );
    assertTrue( deep.markUrl(), deep.markUrl().startsWith( "/apps/helix-1/api/helix/brand/assets/" ) );
    SignInBrand dots = SignInBrand.of( service.published(), service.tokenMap(), "/../x", null );
    assertTrue( dots.markUrl(), dots.markUrl() == null || !dots.markUrl().contains( "\"" ) );
  }

  @Test
  public void anSvgMarkIsShownAndTheIconsAreItsPngDrawings() throws Exception {
    // CWBA-1510: the mark is the served, rewritten SVG (an img: no script runs); favicon and apple-touch are PNG
    Map<String, byte[]> e = BrandZipTest.sampleEntries( "lakeside-health" );
    com.fasterxml.jackson.databind.node.ObjectNode b = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(
      e.get( "brand.json" ) );
    b.with( "logos" ).put( "mark", "logos/mark.svg" ).put( "favicon", "logos/mark.svg" )
      .put( "appleTouch", "logos/mark.svg" );
    e.put( "brand.json", JSON.writeValueAsBytes( b ) );
    e.put( "logos/mark.svg", BrandSvgTest.LOGO.getBytes( java.nio.charset.StandardCharsets.UTF_8 ) );
    e.keySet().removeIf( k -> k.startsWith( "logos/" ) && k.endsWith( ".png" ) && !b.toString().contains( k ) );
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( e, false ) ), "admin", false );
    service.publish( "admin", null );
    SignInBrand s = SignInBrand.of( service.published(), service.tokenMap(), "/pentaho", null );
    assertTrue( s.markUrl(), s.markUrl().matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.svg" ) );
    assertTrue( s.faviconUrl(), s.faviconUrl().matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );
    assertTrue( s.appleTouchUrl(), s.appleTouchUrl().matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );
    String file = s.markUrl().substring( s.markUrl().lastIndexOf( '/' ) + 1 );
    BrandService.Asset a = service.asset( file ).orElseThrow();
    assertEquals( "svg", a.type() );
    assertFalse( "served rewritten", new String( a.bytes(), java.nio.charset.StandardCharsets.UTF_8 ).contains(
      "inkscape" ) );
  }

  @Test
  public void svgIsOnlyLinkedAsTheMark() {
    String svg = "/pentaho/api/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.svg";
    assertEquals( svg, SignInBrand.markAsset( svg ) );
    assertNull( "favicon, apple-touch and panel stay raster", SignInBrand.rasterAsset( svg ) );
    assertEquals( svg.replace( ".svg", ".png" ), SignInBrand.rasterAsset( svg.replace( ".svg", ".png" ) ) );
    assertNull( SignInBrand.markAsset( svg.replace( ".svg", ".svgz" ) ) );
    assertNull( SignInBrand.markAsset( "https://evil.example/api/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9"
      + ".svg" ) );
    assertNull( SignInBrand.markAsset( "data:image/svg+xml,<svg onload=alert(1)>" ) );
  }

  /** The last value of each variable in the brand's dark block. */
  static Map<String, String> darkVars( String css ) {
    Matcher m = Pattern.compile( "@media \\(prefers-color-scheme:dark\\)\\{:root\\{([^}]*)\\}\\}" ).matcher( css );
    assertTrue( css, m.find() );
    Map<String, String> out = new LinkedHashMap<>();
    for ( String decl : m.group( 1 ).split( ";" ) ) {
      String[] kv = decl.split( ":", 2 );
      if ( kv.length == 2 ) {
        out.put( kv[ 0 ].trim(), kv[ 1 ].trim() );
      }
    }
    return out;
  }

  static double contrast( String a, String b ) {
    return BrandTokens.contrast( BrandTokens.rgb( a ), BrandTokens.rgb( b ) );
  }

  @Test
  public void inDarkThePanelHasItsOwnColourAndTheClaimStaysReadable() throws Exception {
    // CWBA-1508: the brand's dark rail is nearly the page background; the panel takes a colour from the accent
    int checked = 0;
    for ( String accent : List.of( "#7c93ff", "#4cc38a", "#ffcc00", "#ff8a65", "#c792ea", "#f5f5f5", "#2f6fb5" ) ) {
      String css;
      try {
        css = publishBrand( "{\"schema\":1,\"name\":\"Acme\",\"colors\":{\"light\":{\"accent\":\"#3451d1\"},"
          + "\"dark\":{\"accent\":\"" + accent + "\"}}}" ).style();
      } catch ( BrandService.InvalidException e ) {
        continue; // the pack's own contrast rules refuse this accent in dark
      }
      checked++;
      Map<String, String> dark = darkVars( css );
      String panel = dark.get( "--panel" );
      assertTrue( accent + ": " + css, panel.matches( "#[0-9a-f]{6}" ) );
      assertTrue( accent + " claim " + panel + " / " + dark.get( "--panel-ink" ),
        contrast( dark.get( "--panel-ink" ), panel ) >= 4.5 );
      assertTrue( accent + " sub-claim " + panel + " / " + dark.get( "--panel-soft" ),
        contrast( dark.get( "--panel-soft" ), panel ) >= 4.5 );
      assertTrue( accent + " panel line", dark.get( "--panel-line" ).matches( "#[0-9a-f]{6}" ) );
    }
    assertTrue( "accents checked: " + checked, checked >= 4 );
    // a usual accent: the panel is clearly not the page background
    Map<String, String> dark = darkVars( publishBrand( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#3451d1\"},"
      + "\"dark\":{\"accent\":\"#7c93ff\"}}}" ).style() );
    assertTrue( dark.toString(), contrast( dark.get( "--panel" ), dark.get( "--bg" ) ) >= 1.5 );
    assertTrue( "light is unchanged", publishBrand( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#3451d1\"},"
      + "\"dark\":{\"accent\":\"#7c93ff\"}}}" ).style().startsWith( ":root{" ) );
  }

  @Test
  public void anUploadedFontIsUsedOnThePage() throws Exception {
    service.putDraftFile( "fonts/acme-sans.woff2", BrandFontTest.font(), "admin" );
    SignInBrand b = publishBrand( "{\"schema\":1,\"name\":\"Acme\",\"fonts\":{\"sans\":{\"family\":\"Acme Sans\","
      + "\"licenseConfirmed\":true,\"files\":[\"fonts/acme-sans.woff2\"]}}}" );
    String css = b.style();
    assertTrue( css, css.matches( "(?s).*@font-face\\{font-family:\"Acme Sans\";src:url\\(\"/pentaho/api/helix/brand/assets/"
      + "[0-9a-f]{32}\\.woff2\"\\) format\\(\"woff2\"\\);font-display:swap\\}.*" ) );
    assertTrue( css, css.contains( "body{font-family:\"Acme Sans\", system-ui, sans-serif}" ) );
    SignInBrand odd = SignInBrand.of( service.published(), service.tokenMap(), "/pen\"aho", null );
    assertFalse( "no font link with an odd context path", odd.style().contains( "@font-face" ) );
  }

  @Test
  public void aBrokenServiceGivesHelixsPage() {
    SignInBrand b = SignInBrand.of( null, null, "/pentaho", null );
    assertTrue( b.isDefault() );
  }

  /** {product} replaces "Helix" in the sign-in texts of every language; no sign-in text names Helix any more. */
  @Ignore( "helix-10.1: waits for the Helix sign-in page (CWBA-335) and its bundles" )
  @Test
  public void theSignInBundlesUseTheProductPlaceholder() throws Exception {
    for ( String lang : List.of( "", "_de", "_es", "_fr", "_zh_CN" ) ) {
      java.util.Properties p = new java.util.Properties();
      try ( var in = Files.newInputStream( BUNDLES.resolve( "messages" + lang + ".properties" ) ) ) {
        p.load( in );
      }
      for ( String key : p.stringPropertyNames() ) {
        if ( key.equals( "UI.PUC.TITLE" ) || key.startsWith( "UI.PUC.LOGIN.HELIX." ) || key.startsWith( "UI.PUC.LOGIN.SSO." ) ) {
          assertFalse( "messages" + lang + " " + key + " names Helix", p.getProperty( key ).contains( "Helix" ) );
        }
      }
      for ( String key : List.of( "UI.PUC.TITLE", "UI.PUC.LOGIN.HELIX.TITLE" ) ) {
        if ( p.containsKey( key ) ) {
          assertTrue( "messages" + lang + " " + key, p.getProperty( key ).contains( SignInBrand.PRODUCT ) );
        }
      }
    }
  }

  /** The page uses the brand for every place that named Helix, and never prints the brand unescaped. */
  @Ignore( "helix-10.1: waits for the Helix sign-in page (CWBA-335) and its bundles" )
  @Test
  public void thePageUsesTheBrand() throws Exception {
    String jsp = Files.readString( JSP );
    assertTrue( jsp.contains( "SignInBrand.current(" ) );
    assertFalse( "the word Helix is not written into the page any more", Pattern.compile( "^\\s*Helix\\s*$",
      Pattern.MULTILINE ).matcher( jsp ).find() );
    assertTrue( jsp.contains( "brand.faviconUrl()" ) );
    assertTrue( jsp.contains( "brand.style()" ) );
    assertTrue( jsp.contains( "brand.notice()" ) );
    assertTrue( jsp.contains( "brand.product(msg.getString(\"UI.PUC.LOGIN.HELIX.TITLE\"))" ) );
    assertTrue( jsp.contains( "brand.product(Messages.getInstance().getString(\"UI.PUC.TITLE\"))" ) );
    assertTrue( jsp.contains( "brand.product(msg.getString(\"UI.PUC.LOGIN.SSO.NO_ROLE\"))" ) );
  }
}
