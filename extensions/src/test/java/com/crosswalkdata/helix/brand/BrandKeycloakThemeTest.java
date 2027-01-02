/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.Before;
import org.junit.Test;

/** The Keycloak login (CWBA-1496), account (CWBA-1512) and e-mail (CWBA-1513) themes made from a brand pack. */
public class BrandKeycloakThemeTest {

  static final ObjectMapper JSON = new ObjectMapper();
  static final String B = BrandKeycloakTheme.BASE;
  static final String A = BrandKeycloakTheme.ACCOUNT;
  static final String M = BrandKeycloakTheme.EMAIL;
  JsonNode tokenMap;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    tokenMap = JSON.readTree( BrandKeycloakThemeTest.class.getResourceAsStream( "token-map-v1.json" ) );
  }

  static Map<String, byte[]> entries( byte[] jar ) throws Exception {
    Map<String, byte[]> out = new TreeMap<>();
    try ( ZipInputStream z = new ZipInputStream( new ByteArrayInputStream( jar ) ) ) {
      for ( ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
        out.put( e.getName(), z.readAllBytes() );
      }
    }
    return out;
  }

  static String text( Map<String, byte[]> e, String name ) {
    return new String( e.get( name ), StandardCharsets.UTF_8 );
  }

  static String css( Map<String, byte[]> e, String base ) {
    return text( e, base + "resources/css/helix-brand.css" );
  }

  static String mf( String pattern ) {
    return new MessageFormat( pattern ).format( new Object[ 0 ] );
  }

  static Properties props( Map<String, byte[]> e, String name ) throws Exception {
    Properties p = new Properties();
    p.load( new StringReader( new String( e.get( name ), StandardCharsets.ISO_8859_1 ) ) );
    return p;
  }

  BrandPack sample( String name ) throws Exception {
    Map<String, byte[]> entries = BrandZipTest.sampleEntries( name );
    BrandZip.Result r = BrandZip.read( new ByteArrayInputStream( BrandZipTest.zip( entries, false ) ) );
    assertTrue( r.problems().toString(), r.ok() );
    return r.pack();
  }

  @Test
  public void aPackGivesAKeycloakV2LoginTheme() throws Exception {
    byte[] jar = BrandKeycloakTheme.build( sample( "acme-analytics" ), tokenMap,
      "Helix brand acme revision 3 (a1b2c3d4)" );
    Map<String, byte[]> e = entries( jar );
    JsonNode themes = JSON.readTree( e.get( "META-INF/keycloak-themes.json" ) );
    assertEquals( "helix-brand", themes.path( "themes" ).path( 0 ).path( "name" ).asText() );
    assertEquals( "[\"login\",\"account\",\"email\"]", themes.path( "themes" ).path( 0 ).path( "types" ).toString() );
    Properties tp = props( e, B + "theme.properties" );
    assertEquals( "keycloak.v2", tp.getProperty( "parent" ) );
    assertEquals( "common/keycloak", tp.getProperty( "import" ) );
    assertEquals( "css/styles.css css/helix-brand.css", tp.getProperty( "styles" ) );
    assertTrue( text( e, B + "theme.properties" ), text( e, B + "theme.properties" ).startsWith(
      "# Helix brand acme revision 3 (a1b2c3d4)\n" ) );
    assertEquals( "png", BrandPack.type( e.get( B + "resources/img/logo.png" ) ) );
    byte[] ico = e.get( B + "resources/img/favicon.ico" );
    assertArrayEquals( new byte[] { 0, 0, 1, 0, 1, 0 }, java.util.Arrays.copyOf( ico, 6 ) );
    assertEquals( "png", BrandPack.type( java.util.Arrays.copyOfRange( ico, 22, ico.length ) ) );
    String css = text( e, B + "resources/css/helix-brand.css" );
    JsonNode acme = BrandContractTest.sample( "acme-analytics" );
    assertTrue( css, css.contains( "--hx-accent: " + acme.path( "colors" ).path( "light" ).path( "accent" ).asText()
      .toLowerCase() + ";" ) );
    assertTrue( css, css.contains( "--pf-v5-global--primary-color--100: var(--hx-accent);" ) );
    assertTrue( css, css.contains( "url(\"../img/logo.png\")" ) );
    // keycloak.v2 sets the header colour with !important (white, for its dark page); ours must win or the name is
    // white on a light page (seen in the CI screenshot)
    assertTrue( css, css.contains( "#kc-header-wrapper { color: var(--hx-fg) !important;" ) );
    assertFalse( css, css.matches( "(?s).*#kc-header-wrapper[^}]*color: (transparent|CanvasText);.*" ) );
    assertFalse( "no Keycloak page is replaced", e.keySet().stream()
      .anyMatch( n -> n.endsWith( ".ftl" ) && !n.startsWith( M ) ) );
    Properties en = props( e, B + "messages/messages_en.properties" );
    assertEquals( acme.path( "name" ).asText(), en.getProperty( "loginTitle" ) );
    assertArrayEquals( "the same pack gives the same bytes", jar, BrandKeycloakTheme.build( sample( "acme-analytics" ),
      tokenMap, "Helix brand acme revision 3 (a1b2c3d4)" ) );
  }

  @Test
  public void everyColourIsAHexValueAndDarkFollowsThePack() throws Exception {
    for ( String s : List.of( "acme-analytics", "lakeside-health" ) ) {
      Map<String, byte[]> e = entries( BrandKeycloakTheme.build( sample( s ), tokenMap, s ) );
      String css = text( e, B + "resources/css/helix-brand.css" );
      for ( String line : css.split( "\n" ) ) {
        if ( line.trim().startsWith( "--hx-" ) ) {
          assertTrue( s + ": " + line, line.trim().matches( "--hx-[a-z-]+: #[0-9a-f]{6};" ) );
        }
      }
      BrandTokens t = BrandTokens.of( sample( s ).brand(), tokenMap );
      assertEquals( s, String.valueOf( t.changes( "dark" ) ),
        props( e, B + "theme.properties" ).getProperty( "darkMode" ) );
      assertEquals( s, t.changes( "dark" ), css.contains( ".pf-v5-theme-dark {" ) );
    }
  }

  @Test
  public void hostileNamesStayText() throws Exception {
    String name = "A'cme {0} & \"Co\" = #1 \\ x ü";
    Properties p = new Properties();
    p.load( new StringReader( BrandKeycloakTheme.messages( name ) ) );
    assertTrue( "ASCII only", BrandKeycloakTheme.messages( name ).chars().allMatch( c -> c < 0x7f ) );
    assertEquals( "MessageFormat gives the name back", name, new MessageFormat( p.getProperty( "loginTitle" ) )
      .format( new Object[] { "realm" } ) );
    String html = new MessageFormat( p.getProperty( "loginTitleHtml" ) ).format( new Object[] { "realm" } );
    assertEquals( "A&#39;cme {0} &amp; &quot;Co&quot; = #1 \\ x ü", html );
    assertEquals( "no line breaks get through", 1, new MessageFormat( new Properties() {
      {
        load( new StringReader( BrandKeycloakTheme.messages( "A\nloginTitleHtml=<script>" ) ) );
      }
    }.getProperty( "loginTitleHtml" ) ).format( new Object[ 0 ] ).lines().count() );
    Properties tp = new Properties();
    tp.load( new StringReader( BrandKeycloakTheme.properties( "x\nparent=evil", false ) ) );
    assertEquals( "a label can't add a line", "keycloak.v2", tp.getProperty( "parent" ) );
  }

  @Test
  public void localizedNamesGetTheirOwnMessages() throws Exception {
    ObjectNode b = (ObjectNode) JSON.readTree( "{\"schema\":1,\"name\":\"Acme\","
      + "\"localized\":{\"de\":{\"name\":\"Acme DE\"},"
      + "\"pt-BR\":{\"claim\":\"x\"}}}" );
    Map<String, String> names = BrandKeycloakTheme.names( b );
    assertEquals( Map.of( "en", "Acme", "de", "Acme DE", "pt_BR", "Acme" ), names );
  }

  @Test
  public void svgLogosAndUploadedFontsGoIn() throws Exception {
    Map<String, byte[]> entries = BrandZipTest.sampleEntries( "lakeside-health" );
    ObjectNode b = (ObjectNode) JSON.readTree( entries.get( "brand.json" ) );
    b.with( "logos" ).put( "mark", "logos/mark.svg" ).put( "favicon", "logos/mark.svg" );
    b.with( "fonts" ).set( "sans", JSON.readTree( "{\"family\":\"Acme Sans\",\"licenseConfirmed\":true,"
      + "\"files\":[\"fonts/acme-sans.woff2\"]}" ) );
    entries.put( "brand.json", JSON.writeValueAsBytes( b ) );
    entries.put( "logos/mark.svg", BrandSvgTest.LOGO.getBytes( StandardCharsets.UTF_8 ) );
    entries.put( "fonts/acme-sans.woff2", BrandFontTest.font() );
    entries.keySet().removeIf( k -> k.startsWith( "logos/" ) && !b.toString().contains( k ) );
    BrandZip.Result r = BrandZip.read( new ByteArrayInputStream( BrandZipTest.zip( entries, false ) ) );
    assertTrue( r.problems().toString(), r.ok() );
    Map<String, byte[]> e = entries( BrandKeycloakTheme.build( r.pack(), tokenMap, "x" ) );
    assertEquals( "the SVG logo drawn", "png", BrandPack.type( e.get( B + "resources/img/logo.png" ) ) );
    assertArrayEquals( BrandFontTest.font(), e.get( B + "resources/fonts/acme-sans.woff2" ) );
    String css = text( e, B + "resources/css/helix-brand.css" );
    assertTrue( css, css.contains(
      "@font-face { font-family: \"Acme Sans\"; src: url(\"../fonts/acme-sans.woff2\")" ) );
    assertTrue( css, css.contains( "--pf-v5-global--FontFamily--text: \"Acme Sans\", system-ui, sans-serif;" ) );
  }

  @Test
  public void theHelixDefaultGivesHelixsLook() throws Exception {
    Map<String, byte[]> e = entries( BrandKeycloakTheme.build( BrandPack.helixDefault(), tokenMap, "Helix default" ) );
    assertEquals( "Helix", props( e, B + "messages/messages_en.properties" ).getProperty( "loginTitle" ) );
    String css = text( e, B + "resources/css/helix-brand.css" );
    assertTrue( css, css.contains( "--hx-accent: #3451d1;" ) );
    assertTrue( css, css.contains( ".pf-v5-theme-dark {" ) );
    assertFalse( "no logo file: Keycloak shows the name", e.containsKey( B + "resources/img/logo.png" ) );
  }

  /** CWBA-1512: the account console (keycloak.v3) gets the same colours, fonts, logo and favicon, and the name. */
  @Test
  public void theAccountConsoleGetsTheBrandToo() throws Exception {
    Map<String, byte[]> e = entries( BrandKeycloakTheme.build( sample( "acme-analytics" ), tokenMap,
      "Helix brand acme revision 3 (a1b2c3d4)" ) );
    JsonNode acme = BrandContractTest.sample( "acme-analytics" );
    Properties tp = props( e, A + "theme.properties" );
    assertEquals( "keycloak.v3", tp.getProperty( "parent" ) );
    assertEquals( "css/helix-brand.css", tp.getProperty( "styles" ) );
    assertEquals( "/img/logo.png", tp.getProperty( "logo" ) );
    assertEquals( "/img/favicon.ico", tp.getProperty( "favIcon" ) );
    assertEquals( "image/x-icon", tp.getProperty( "favIconType" ) );
    assertEquals( acme.path( "name" ).asText(), tp.getProperty( "title" ) );
    assertEquals( "pf-v5-theme-dark", tp.getProperty( "kcDarkModeClass" ) );
    assertTrue( new String( e.get( A + "theme.properties" ), StandardCharsets.ISO_8859_1 ).startsWith(
      "# Helix brand acme revision 3 (a1b2c3d4)\n" ) );
    // the top bar is the (dark) rail colour: the logo for dark backgrounds
    assertArrayEquals( sample( "acme-analytics" ).file( acme.path( "logos" ).path( "wordmarkDark" ).asText() ),
      e.get( A + "resources/img/logo.png" ) );
    assertTrue( css( e, A ), css( e, A ).contains( "--pf-v5-c-masthead--BackgroundColor: var(--hx-rail-bg);" ) );
    assertArrayEquals( e.get( B + "resources/img/favicon.ico" ), e.get( A + "resources/img/favicon.ico" ) );
    String css = text( e, A + "resources/css/helix-brand.css" );
    assertTrue( css, css.contains( "--pf-v5-global--primary-color--100: var(--hx-accent);" ) );
    assertFalse( "login-only rules stay out", css.contains( "kc-header-wrapper" ) );
    assertFalse( "no Keycloak page is replaced", e.keySet().stream()
      .anyMatch( n -> n.endsWith( ".ftl" ) && !n.startsWith( M ) ) );
  }

  @Test
  public void accountNamesAreEscapedForProperties() throws Exception {
    ObjectNode b = (ObjectNode) sample( "acme-analytics" ).brand().deepCopy();
    b.put( "name", "Zürich <Data> & Co #1" );
    String p = BrandKeycloakTheme.accountProperties( "x", b, true, true, true );
    Properties tp = new Properties();
    tp.load( new StringReader( p ) );
    assertEquals( "Zürich <Data> & Co #1", tp.getProperty( "title" ) );
    assertTrue( p, p.chars().allMatch( c -> c < 0x7f ) );
  }

  /** The dark inputs and the password toggle take the brand's page colour, not Keycloak's grey. */
  @Test
  public void darkInputsUseTheBrandColours() throws Exception {
    Map<String, byte[]> e = entries( BrandKeycloakTheme.build( sample( "lakeside-health" ), tokenMap, "x" ) );
    for ( String base : List.of( B, A ) ) {
      String css = text( e, base + "resources/css/helix-brand.css" );
      assertTrue( css, css.contains( ".pf-v5-theme-dark .pf-v5-c-form-control {"
        + " --pf-v5-c-form-control--BackgroundColor: var(--hx-bg);" ) );
      assertTrue( css, css.contains( ".pf-v5-theme-dark .pf-v5-c-button.pf-m-control {" ) );
      assertTrue( css, css.contains( "--hx-border-strong: #" ) );
    }
  }

  /** CWBA-1513: the HTML e-mails get the brand's layout: logo, colours, name and footers. */
  @Test
  public void emailsGetTheBrandsLayout() throws Exception {
    BrandPack pack = sample( "acme-analytics" );
    Map<String, byte[]> e = entries( BrandKeycloakTheme.build( pack, tokenMap,
      "Helix brand acme revision 3 (a1b2c3d4)" ) );
    JsonNode acme = BrandContractTest.sample( "acme-analytics" );
    Properties tp = props( e, M + "theme.properties" );
    assertEquals( "keycloak", tp.getProperty( "parent" ) );
    assertTrue( new String( e.get( M + "theme.properties" ), StandardCharsets.ISO_8859_1 ).startsWith(
      "# Helix brand acme revision 3 (a1b2c3d4)\n" ) );
    assertArrayEquals( "the e-mail logo", pack.file( acme.path( "logos" ).path( "email" ).asText() ),
      e.get( M + "resources/img/logo.png" ) );
    String ftl = text( e, M + "html/template.ftl" );
    assertTrue( ftl, ftl.startsWith( "<#macro emailLayout>" ) );
    assertTrue( ftl, ftl.contains( "<#nested>" ) );
    assertTrue( ftl, ftl.contains(
      "<img src=\"${url.resourcesUrl}/img/logo.png\" alt=\"${msg(\"helixBrandName\")}\"" ) );
    assertTrue( ftl, ftl.contains( "border-top:4px solid " + acme.path( "colors" ).path( "light" ).path( "accent" )
      .asText().toLowerCase() ) );
    assertTrue( ftl, ftl.contains( "${msg(\"helixBrandEmailFooter\")}" ) );
    assertTrue( ftl, ftl.contains( "${msg(\"helixBrandLegalFooter\")}" ) );
    // the pack's words only reach the template through msg(), which Keycloak escapes; no ?no_esc anywhere
    assertFalse( ftl, ftl.contains( "no_esc" ) );
    assertFalse( ftl, ftl.contains( acme.path( "name" ).asText() ) );
    assertFalse( "only the layout is replaced", e.keySet().stream().anyMatch( n -> n.startsWith( M ) && n.endsWith(
      ".ftl" ) && !n.equals( M + "html/template.ftl" ) ) );
    Properties en = props( e, M + "messages/messages_en.properties" );
    assertEquals( acme.path( "name" ).asText(), mf( en.getProperty( "helixBrandName" ) ) );
    assertEquals( acme.path( "email" ).path( "footer" ).asText(),
      mf( en.getProperty( "helixBrandEmailFooter" ) ) );
    assertEquals( acme.path( "legal" ).path( "footer" ).asText(),
      mf( en.getProperty( "helixBrandLegalFooter" ) ) );
    Properties de = props( e, M + "messages/messages_de.properties" );
    assertEquals( acme.path( "localized" ).path( "de" ).path( "emailFooter" ).asText(),
      mf( de.getProperty( "helixBrandEmailFooter" ) ) );
  }

  @Test
  public void emailWithoutLogoOrFootersShowsTheName() throws Exception {
    String ftl = BrandKeycloakTheme.emailTemplate( BrandTokens.of( BrandPack.helixDefault().brand(), tokenMap ),
      JSON.getNodeFactory().textNode( "Georgia" ), false, false, false );
    assertTrue( ftl, ftl.contains( ">${msg(\"helixBrandName\")}<" ) );
    assertFalse( ftl, ftl.contains( "<img" ) );
    assertFalse( ftl, ftl.contains( "helixBrandEmailFooter" ) );
    assertFalse( ftl, ftl.contains( "helixBrandLegalFooter" ) );
    // a double quote in the font stack would end the style attribute
    java.util.regex.Matcher st = java.util.regex.Pattern.compile( "style=\"([^\"]*)\"" ).matcher( ftl );
    while ( st.find() ) {
      assertTrue( st.group( 1 ), st.group( 1 ).endsWith( ";" ) );
    }
    assertTrue( ftl, ftl.contains( "font-family:Georgia, 'Times New Roman', serif;" ) );
  }

  @Test
  public void emailWordsAreQuotedForMessageFormat() throws Exception {
    ObjectNode b = (ObjectNode) sample( "acme-analytics" ).brand().deepCopy();
    b.put( "name", "It's {0} ${x} <#if>" );
    ( (ObjectNode) b.path( "email" ) ).put( "footer", "Don't reply {1}" );
    Map<String, String> m = BrandKeycloakTheme.emailMessages( b ).get( "en" );
    Properties p = new Properties();
    p.load( new StringReader( BrandKeycloakTheme.emailProperties( m ) ) );
    assertEquals( "It's {0} ${x} <#if>", mf( p.getProperty( "helixBrandName" ) ) );
    assertEquals( "Don't reply {1}", mf( p.getProperty( "helixBrandEmailFooter" ) ) );
  }
}
