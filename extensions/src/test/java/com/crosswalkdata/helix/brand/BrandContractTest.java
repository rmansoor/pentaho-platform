/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.BeforeClass;
import org.junit.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * The brand pack contract (CWBA-1479): brand-pack-v1.schema.json, token-map-v1.json, the OpenAPI file, the sample
 * packs and the mock responses agree with each other and with the console's design tokens (theme.css).
 */
public class BrandContractTest {

  static final String RES = "/com/crosswalkdata/helix/brand/";
  static final ObjectMapper JSON = new ObjectMapper();
  static final Path REPO = Paths.get( "" ).toAbsolutePath().getParent();
  static final Path DOCS = REPO.resolve( "docs" );
  static final Path SAMPLES = DOCS.resolve( "brand/samples" );
  static final Path MOCK = DOCS.resolve( "brand/mock" );
  static final Path THEME = REPO.resolve( "helix-console/packages/ui/src/theme.css" );
  static final List<String> SAMPLE_NAMES = List.of( "acme-analytics", "lakeside-health" );
  static final long MAX_IMAGE_BYTES = 512 * 1024;
  static final int MAX_PIXELS_SIDE = 2048;

  static JsonSchema schema;
  static JsonNode tokenMap;

  @BeforeClass
  public static void load() throws Exception {
    try ( InputStream in = BrandContractTest.class.getResourceAsStream( RES + "brand-pack-v1.schema.json" ) ) {
      assertNotNull( "schema on the class path", in );
      JsonNode node = JSON.readTree( in );
      schema = JsonSchemaFactory.getInstance( SpecVersion.VersionFlag.V202012 ).getSchema( node );
    }
    try ( InputStream in = BrandContractTest.class.getResourceAsStream( RES + "token-map-v1.json" ) ) {
      assertNotNull( "token map on the class path", in );
      tokenMap = JSON.readTree( in );
    }
  }

  static JsonNode sample( String name ) throws Exception {
    return JSON.readTree( SAMPLES.resolve( name ).resolve( "brand.json" ).toFile() );
  }

  static Set<ValidationMessage> validate( JsonNode brand ) {
    return schema.validate( brand );
  }

  // ---------------------------------------------------------------- schema

  @Test
  public void theSchemaIsAValid2020_12Schema() throws Exception {
    JsonNode raw;
    try ( InputStream in = BrandContractTest.class.getResourceAsStream( RES + "brand-pack-v1.schema.json" ) ) {
      raw = JSON.readTree( in );
    }
    JsonSchemaFactory f = JsonSchemaFactory.getInstance( SpecVersion.VersionFlag.V202012 );
    JsonSchema meta = f.getSchema( java.net.URI.create( "https://json-schema.org/draft/2020-12/schema" ) );
    assertEquals( Set.of(), meta.validate( raw ) );
  }

  /** The word marks show the whole name: nothing is drawn in their last columns (lane C saw "Acme Analytic" cut off). */
  @Test
  public void theWordMarksAreNotCutOff() throws Exception {
    for ( String file : List.of( "wordmark-light.png", "wordmark-dark.png", "email.png", "pdf.jpg" ) ) {
      BufferedImage im = ImageIO.read( SAMPLES.resolve( "acme-analytics/logos/" + file ).toFile() );
      int background = im.getRGB( im.getWidth() - 1, 0 );
      for ( int x = im.getWidth() - 8; x < im.getWidth(); x++ ) {
        for ( int y = 0; y < im.getHeight(); y++ ) {
          int p = im.getRGB( x, y );
          boolean same = p == background || Math.abs( ( p & 0xff ) - ( background & 0xff ) ) < 24
            && Math.abs( ( p >> 8 & 0xff ) - ( background >> 8 & 0xff ) ) < 24
            && Math.abs( ( p >> 16 & 0xff ) - ( background >> 16 & 0xff ) ) < 24
            && Math.abs( ( p >>> 24 ) - ( background >>> 24 ) ) < 24;
          assertTrue( file + " has ink at x=" + x + ", y=" + y, same );
        }
      }
    }
  }

  @Test
  public void bothSamplesFitTheSchema() throws Exception {
    for ( String s : SAMPLE_NAMES ) {
      assertEquals( s, Set.of(), validate( sample( s ) ) );
    }
  }

  @Test
  public void theSmallestPackIsTheSchemaNumberAlone() throws Exception {
    assertEquals( Set.of(), validate( JSON.readTree( "{\"schema\":1}" ) ) );
  }

  /** Changes to the full sample ("/path=json", "/path=" removes) that the schema must refuse. */
  static Map<String, String> badCases() throws Exception {
    Map<String, String> cases = new LinkedHashMap<>();
    cases.put( "no schema", "/schema=" );
    cases.put( "newer schema", "/schema=2" );
    cases.put( "unknown top-level field", "/script=\"alert(1)\"" );
    cases.put( "unknown colour", "/colors/light/danger=\"#ff0000\"" );
    cases.put( "markup in a text", "/name=\"<b>Acme</b>\"" );
    cases.put( "control character in a text", "/signin/notice=\"a\\u0007b\"" );
    cases.put( "empty text", "/shortName=\"\"" );
    cases.put( "name too long", "/name=\"" + "x".repeat( 61 ) + "\"" );
    cases.put( "http link", "/links/help=\"http://docs.acme.example\"" );
    cases.put( "javascript link", "/links/support=\"javascript:alert(1)\"" );
    cases.put( "protocol-relative link", "/legal/terms=\"//evil.example/terms\"" );
    cases.put( "backslash link", "/legal/privacy=\"/\\\\evil.example\"" );
    cases.put( "data link", "/layout/homeBanner/linkUrl=\"data:text/html,x\"" );
    cases.put( "short colour", "/colors/light/fg=\"#fff\"" );
    cases.put( "named colour", "/colors/light/bg=\"white\"" );
    cases.put( "css in a colour", "/colors/dark/accent=\"#000000;}body{display:none\"" );
    cases.put( "theme without accent", "/colors/dark/accent=" );
    cases.put( "13 chart colours", "/colors/chart=" + JSON.writeValueAsString( java.util.Collections.nCopies( 13, "#112233" ) ) );
    cases.put( "logo outside logos/", "/logos/mark=\"../mark.png\"" );
    cases.put( "logo in another folder", "/logos/mark=\"signin/panel.jpg\"" );
    cases.put( "svg sign-in panel (SVG is for logos only)", "/signin/panel=\"signin/panel.svg\"" );
    cases.put( "absolute logo path", "/logos/favicon=\"/etc/passwd\"" );
    cases.put( "font not on the list", "/fonts/sans=\"Comic Sans MS\"" );
    cases.put( "uploaded font without licence", "/fonts/sans={\"family\":\"Acme Sans\",\"files\":[\"fonts/acme.woff2\"]}" );
    cases.put( "five font files", "/fonts/sans={\"family\":\"Acme Sans\",\"licenseConfirmed\":true,\"files\":"
      + "[\"fonts/a.woff2\",\"fonts/b.woff2\",\"fonts/c.woff2\",\"fonts/d.woff2\",\"fonts/e.woff2\"]}" );
    cases.put( "ttf font", "/fonts/sans={\"family\":\"Acme Sans\",\"licenseConfirmed\":true,\"files\":[\"fonts/a.ttf\"]}" );
    cases.put( "bad language tag", "/localized/german={\"name\":\"Acme\"}" );
    cases.put( "unknown localized text", "/localized/de/script=\"x\"" );
    cases.put( "bad e-mail", "/links/supportEmail=\"not an address\"" );
    cases.put( "banner without text", "/layout/homeBanner={\"linkText\":\"Open\"}" );
    cases.put( "negative revision", "/revision=-1" );
    cases.put( "bad id", "/id=\"Acme Analytics\"" );
    cases.put( "company logo not a slot", "/reports/companyLogo=\"logos/pdf.jpg\"" );

    return cases;
  }

  @Test
  public void badPacksAreRefused() throws Exception {
    Map<String, String> cases = badCases();
    JsonNode good = sample( "acme-analytics" );
    List<String> accepted = new ArrayList<>();
    for ( Map.Entry<String, String> c : cases.entrySet() ) {
      JsonNode bad = apply( good.deepCopy(), c.getValue() );
      if ( validate( bad ).isEmpty() ) {
        accepted.add( c.getKey() );
      }
    }
    assertEquals( "accepted but should be refused", List.of(), accepted );
  }

  /** "/a/b=<json>" sets a.b to the JSON value; "/a/b=" removes it. Missing objects on the way are created. */
  static JsonNode apply( JsonNode root, String change ) throws Exception {
    int eq = change.indexOf( '=' );
    String[] path = change.substring( 1, eq ).split( "/" );
    String value = change.substring( eq + 1 );
    ObjectNode parent = (ObjectNode) root;
    for ( int i = 0; i < path.length - 1; i++ ) {
      JsonNode next = parent.get( path[ i ] );
      if ( next == null || !next.isObject() ) {
        next = parent.putObject( path[ i ] );
      }
      parent = (ObjectNode) next;
    }
    String last = path[ path.length - 1 ];
    if ( value.isEmpty() ) {
      parent.remove( last );
    } else {
      parent.set( last, JSON.readTree( value ) );
    }
    return root;
  }

  // ---------------------------------------------------------------- sample files

  @Test
  public void everyFileASampleNamesIsThereAndEveryFileThereIsNamed() throws Exception {
    for ( String s : SAMPLE_NAMES ) {
      Path dir = SAMPLES.resolve( s );
      Set<String> named = new TreeSet<>( namedFiles( sample( s ) ) );
      named.add( "brand.json" );
      Set<String> present;
      try ( Stream<Path> files = Files.walk( dir ) ) {
        present = files.filter( Files::isRegularFile )
          .map( p -> dir.relativize( p ).toString().replace( '\\', '/' ) )
          .collect( Collectors.toCollection( TreeSet::new ) );
      }
      assertEquals( s, named, present );
    }
  }

  static List<String> namedFiles( JsonNode brand ) {
    List<String> out = new ArrayList<>();
    brand.path( "logos" ).forEach( n -> out.add( n.asText() ) );
    if ( brand.path( "signin" ).has( "panel" ) ) {
      out.add( brand.path( "signin" ).path( "panel" ).asText() );
    }
    JsonNode sans = brand.path( "fonts" ).path( "sans" );
    sans.path( "files" ).forEach( n -> out.add( n.asText() ) );
    brand.path( "client" ).forEach( n -> out.add( n.asText() ) );
    return out;
  }

  @Test
  public void sampleImagesAreRealPngOrJpegWithinTheLimits() throws Exception {
    for ( String s : SAMPLE_NAMES ) {
      JsonNode brand = sample( s );
      for ( String file : namedFiles( brand ) ) {
        byte[] bytes = Files.readAllBytes( SAMPLES.resolve( s ).resolve( file ) );
        assertTrue( file + " at most 512 KB", bytes.length <= MAX_IMAGE_BYTES );
        boolean png = bytes.length > 8 && ( bytes[ 0 ] & 0xff ) == 0x89 && bytes[ 1 ] == 'P' && bytes[ 2 ] == 'N'
          && bytes[ 3 ] == 'G';
        boolean jpeg = bytes.length > 3 && ( bytes[ 0 ] & 0xff ) == 0xff && ( bytes[ 1 ] & 0xff ) == 0xd8
          && ( bytes[ 2 ] & 0xff ) == 0xff;
        assertTrue( file + " is PNG or JPEG by its bytes", png || jpeg );
        assertEquals( file + " type matches its name", file.endsWith( ".png" ), png );
        BufferedImage im = ImageIO.read( new ByteArrayInputStream( bytes ) );
        assertNotNull( file + " decodes", im );
        assertTrue( file, im.getWidth() <= MAX_PIXELS_SIDE && im.getHeight() <= MAX_PIXELS_SIDE );
      }
      JsonNode logos = brand.path( "logos" );
      assertSize( s, logos.path( "favicon" ).asText( null ), 32, 32 );
      assertSize( s, logos.path( "appleTouch" ).asText( null ), 180, 180 );
      String mark = logos.path( "mark" ).asText( null );
      if ( mark != null ) {
        BufferedImage im = ImageIO.read( SAMPLES.resolve( s ).resolve( mark ).toFile() );
        assertEquals( "mark is square", im.getWidth(), im.getHeight() );
        assertTrue( "mark at least 128 px", im.getWidth() >= 128 );
      }
    }
  }

  static void assertSize( String sample, String file, int w, int h ) throws Exception {
    if ( file == null ) {
      return;
    }
    BufferedImage im = ImageIO.read( SAMPLES.resolve( sample ).resolve( file ).toFile() );
    assertEquals( file, w + "x" + h, im.getWidth() + "x" + im.getHeight() );
  }

  // ---------------------------------------------------------------- token map vs theme.css

  /** The --hx-* declarations of theme.css for one theme: light is :root, dark is :root plus the dark block. */
  static Map<String, String> theme( boolean dark ) throws Exception {
    assertTrue( "the console's theme.css is at " + THEME, Files.isRegularFile( THEME ) );
    String css = Files.readString( THEME );
    Map<String, String> out = declarations( block( css, ":root {" ) );
    if ( dark ) {
      Map<String, String> media = declarations( block( css, ":root:not([data-theme=\"light\"]) {" ) );
      Map<String, String> attr = declarations( block( css, ":root[data-theme=\"dark\"] {" ) );
      assertEquals( "theme.css: the two dark blocks agree", attr, media );
      out.putAll( attr );
    }
    Map<String, String> resolved = new LinkedHashMap<>();
    for ( Map.Entry<String, String> e : out.entrySet() ) {
      String v = e.getValue();
      Matcher m = Pattern.compile( "^var\\((--hx-[a-z0-9-]+)\\)$" ).matcher( v );
      if ( m.matches() ) {
        v = out.get( m.group( 1 ) );
        assertNotNull( e.getKey() + " refers to a known token", v );
      }
      resolved.put( e.getKey(), v );
    }
    return resolved;
  }

  static String block( String css, String opener ) {
    int start = css.indexOf( opener );
    assertTrue( "theme.css has " + opener, start >= 0 );
    int end = css.indexOf( '}', start );
    return css.substring( start + opener.length(), end );
  }

  static Map<String, String> declarations( String block ) {
    Map<String, String> out = new LinkedHashMap<>();
    Matcher m = Pattern.compile( "(--hx-[a-z0-9-]+)\\s*:\\s*([^;]+);" ).matcher( block );
    while ( m.find() ) {
      out.put( m.group( 1 ), m.group( 2 ).trim() );
    }
    return out;
  }

  static Set<String> semanticTokens() throws Exception {
    return theme( false ).keySet().stream().filter( t -> !t.startsWith( "--hx-palette-" ) )
      .collect( Collectors.toCollection( TreeSet::new ) );
  }

  @Test
  public void theTokenMapCoversEverySemanticTokenOnce() throws Exception {
    Set<String> derived = new TreeSet<>();
    tokenMap.path( "derived" ).fieldNames().forEachRemaining( derived::add );
    Set<String> fixed = new TreeSet<>();
    tokenMap.path( "fixed" ).forEach( n -> fixed.add( n.asText() ) );
    Set<String> both = new TreeSet<>( derived );
    both.retainAll( fixed );
    assertEquals( "in derived and fixed", Set.of(), both );
    Set<String> all = new TreeSet<>( derived );
    all.addAll( fixed );
    assertEquals( "every semantic token of theme.css has a rule or is fixed", semanticTokens(), all );
    for ( String t : derived ) {
      for ( String mode : List.of( "light", "dark" ) ) {
        assertTrue( t + " " + mode, tokenMap.path( "derived" ).path( t ).path( mode ).isTextual() );
      }
    }
  }

  @Test
  public void theTokenMapsHelixValuesAreThoseOfThemeCss() throws Exception {
    for ( String mode : List.of( "light", "dark" ) ) {
      Map<String, String> css = theme( "dark".equals( mode ) );
      JsonNode helix = tokenMap.path( "helix" ).path( mode );
      Set<String> names = new TreeSet<>();
      helix.fieldNames().forEachRemaining( names::add );
      Set<String> derived = new TreeSet<>();
      tokenMap.path( "derived" ).fieldNames().forEachRemaining( derived::add );
      assertEquals( mode + ": a Helix value for every derived token", derived, names );
      for ( String t : names ) {
        assertEquals( mode + " " + t, css.get( t ).toLowerCase(), helix.path( t ).asText().toLowerCase() );
      }
      JsonNode defaults = tokenMap.path( "defaults" ).path( mode );
      for ( String base : List.of( "accent", "rail", "bg", "surface", "fg", "border", "highlight" ) ) {
        String token = "rail".equals( base ) ? "--hx-rail-bg" : "--hx-" + base;
        assertEquals( mode + " default " + base, css.get( token ).toLowerCase(), defaults.path( base ).asText() );
      }
    }
  }

  @Test
  public void everyRuleIsWellFormedAndGivesAColour() throws Exception {
    BrandTokens t = BrandTokens.of( JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#123456\"}}}" ), tokenMap );
    for ( String mode : List.of( "light", "dark" ) ) {
      Map<String, String> values = t.derive( mode );
      assertEquals( tokenMap.path( "derived" ).size(), values.size() );
      values.forEach( ( k, v ) -> assertTrue( mode + " " + k + "=" + v,
        v.matches( "#[0-9a-f]{6}" ) || v.matches( "rgb\\(\\d{1,3} \\d{1,3} \\d{1,3} / [0-9.]+\\)" ) ) );
    }
  }

  @Test
  public void helixAndBothSamplesPassTheContrastRules() throws Exception {
    List<String> fails = new ArrayList<>();
    for ( String mode : List.of( "light", "dark" ) ) {
      Map<String, String> helix = new LinkedHashMap<>();
      tokenMap.path( "helix" ).path( mode ).fields().forEachRemaining( e -> helix.put( e.getKey(), e.getValue().asText() ) );
      fails.addAll( contrastFails( "helix", mode, helix ) );
      for ( String s : SAMPLE_NAMES ) {
        fails.addAll( contrastFails( s, mode, BrandTokens.of( sample( s ), tokenMap ).derive( mode ) ) );
      }
    }
    assertEquals( List.of(), fails );
  }

  @Test
  public void aPackWithLowContrastFailsTheRules() throws Exception {
    JsonNode grey = JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#bbbbbb\",\"fg\":\"#999999\"}}}" );
    List<String> fails = contrastFails( "grey", "light", BrandTokens.of( grey, tokenMap ).derive( "light" ) );
    assertTrue( fails.toString(), fails.stream().anyMatch( f -> f.contains( "--hx-fg/--hx-bg" ) ) );
    assertTrue( fails.toString(), fails.stream().anyMatch( f -> f.contains( "--hx-accent/--hx-surface" ) ) );
  }

  static List<String> contrastFails( String who, String mode, Map<String, String> tokens ) {
    List<String> out = new ArrayList<>();
    for ( String[] kind : new String[][] { { "text", "4.5" }, { "nonText", "3" } } ) {
      double min = Double.parseDouble( kind[ 1 ] );
      for ( JsonNode pair : tokenMap.path( "contrast" ).path( kind[ 0 ] ) ) {
        String a = pair.get( 0 ).asText(), b = pair.get( 1 ).asText();
        double r = BrandTokens.contrast( BrandTokens.rgb( tokens.get( a ) ), BrandTokens.rgb( tokens.get( b ) ) );
        if ( r < min ) {
          out.add( who + " " + mode + " " + a + "/" + b + " " + String.format( "%.2f", r ) );
        }
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- mocks

  @Test
  public void theMockStyleSheetsAreWhatTheRulesGive() throws Exception {
    for ( String s : SAMPLE_NAMES ) {
      String css = Files.readString( MOCK.resolve( s + ".brand.css" ) );
      BrandTokens t = BrandTokens.of( sample( s ), tokenMap );
      Map<String, String> light = declarations( block( css, ":root {" ) );
      Map<String, String> media = declarations( block( css, ":root:not([data-theme=\"light\"]) {" ) );
      Map<String, String> attr = declarations( block( css, ":root[data-theme=\"dark\"] {" ) );
      Map<String, String> expectLight = new LinkedHashMap<>( t.derive( "light" ) );
      JsonNode chart = sample( s ).path( "colors" ).path( "chart" );
      for ( int i = 0; i < chart.size(); i++ ) {
        expectLight.put( "--hx-chart-" + ( i + 1 ), chart.get( i ).asText().toLowerCase() );
      }
      assertEquals( s + " light", expectLight, light );
      assertEquals( s + " dark (media)", t.derive( "dark" ), media );
      assertEquals( s + " dark (attribute)", t.derive( "dark" ), attr );
    }
  }

  @SuppressWarnings( "unchecked" )
  static JsonNode openApi() throws Exception {
    Object yaml = new Yaml().load( Files.readString( DOCS.resolve( "api/brand-v1.openapi.yaml" ) ) );
    return JSON.valueToTree( (Map<String, Object>) yaml );
  }

  @Test
  public void theMockResponsesAreTheOpenApiExamples() throws Exception {
    JsonNode api = openApi();
    JsonNode examples = api.path( "components" ).path( "examples" );
    assertEquals( JSON.readTree( MOCK.resolve( "acme-analytics.brand.json" ).toFile() ),
      examples.path( "AcmePublic" ).path( "value" ) );
    assertEquals( JSON.readTree( MOCK.resolve( "default.brand.json" ).toFile() ),
      examples.path( "DefaultPublic" ).path( "value" ) );
  }

  @Test
  public void theMockResponsesHaveTheRequiredFieldsAndMatchTheSample() throws Exception {
    JsonNode schemas = openApi().path( "components" ).path( "schemas" );
    JsonNode acme = JSON.readTree( MOCK.resolve( "acme-analytics.brand.json" ).toFile() );
    JsonNode bootstrap = JSON.readTree( MOCK.resolve( "acme-analytics.bootstrap-brand.json" ).toFile() );
    JsonNode def = JSON.readTree( MOCK.resolve( "default.brand.json" ).toFile() );
    for ( JsonNode r : schemas.path( "PublicBrand" ).path( "required" ) ) {
      for ( JsonNode mock : List.of( acme, def, bootstrap ) ) {
        assertTrue( r.asText(), mock.has( r.asText() ) );
      }
    }
    // the public mock has public fields only; the bootstrap block is the public brand plus the signed-in groups
    for ( String privateGroup : List.of( "email", "reports", "problem", "localized" ) ) {
      assertFalse( privateGroup, acme.has( privateGroup ) );
      assertFalse( privateGroup, def.has( privateGroup ) );
    }
    // of the layout, only what is the same for everyone is public (CWBA-1499)
    for ( JsonNode mock : List.of( acme, def ) ) {
      List<String> keys = new ArrayList<>();
      mock.path( "layout" ).fieldNames().forEachRemaining( keys::add );
      assertEquals( List.of( "navPosition", "railCollapsed" ), keys );
    }
    ObjectNode publicPart = bootstrap.deepCopy();
    publicPart.remove( List.of( "email", "reports", "problem" ) );
    ObjectNode shared = ( (ObjectNode) publicPart.path( "layout" ) ).deepCopy();
    shared.retain( "navPosition", "railCollapsed" );
    publicPart.set( "layout", shared );
    assertEquals( acme, publicPart );

    JsonNode sample = sample( "acme-analytics" );
    assertEquals( sample.path( "name" ), acme.path( "name" ) );
    assertEquals( sample.path( "shortName" ), acme.path( "shortName" ) );
    assertEquals( sample.path( "colors" ), acme.path( "colors" ) );
    assertEquals( sample.path( "links" ), acme.path( "links" ) );
    assertEquals( sample.path( "legal" ), acme.path( "legal" ) );
    assertEquals( sample.path( "email" ), bootstrap.path( "email" ) );
    // the bootstrap has the layout's tier 1 as is, and the navigation worked out for one user (here a Business
    // Analyst), never the rules (CWBA-1498)
    assertEquals( sample.path( "layout" ).path( "railCollapsed" ), bootstrap.path( "layout" ).path( "railCollapsed" ) );
    assertEquals( sample.path( "layout" ).path( "homeBanner" ), bootstrap.path( "layout" ).path( "homeBanner" ) );
    assertFalse( bootstrap.path( "layout" ).has( "roles" ) );
    assertEquals( JSON.valueToTree( BrandNav.resolve( sample, null, List.of( "Business Analyst" ), false ) ),
      bootstrap.path( "layout" ).path( "nav" ) );
    // the home page the same way (CWBA-1497), and the navigation position as is (CWBA-1499)
    assertEquals( JSON.valueToTree( BrandNav.home( sample, null, List.of( "Business Analyst" ) ) ),
      bootstrap.path( "layout" ).path( "home" ) );
    assertEquals( sample.path( "layout" ).path( "navPosition" ), bootstrap.path( "layout" ).path( "navPosition" ) );
    assertEquals( sample.path( "layout" ).path( "navPosition" ), acme.path( "layout" ).path( "navPosition" ) );
    assertTrue( acme.path( "css" ).asText().endsWith( "?v=" + acme.path( "hash" ).asText() ) );
    for ( Iterator<JsonNode> it = acme.path( "logos" ).elements(); it.hasNext(); ) {
      assertTrue( it.next().asText().matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );
    }
    assertTrue( def.path( "isDefault" ).asBoolean() );
    assertEquals( 0, def.path( "revision" ).asInt() );
    def.path( "logos" ).forEach( n -> assertTrue( n.isNull() ) );
  }

  @Test
  public void theApiHasEveryCallTheContractNames() throws Exception {
    JsonNode paths = openApi().path( "paths" );
    Map<String, List<String>> expected = new LinkedHashMap<>();
    expected.put( "/brand", List.of( "get" ) );
    expected.put( "/brand.css", List.of( "get" ) );
    expected.put( "/brand/assets/{file}", List.of( "get" ) );
    expected.put( "/brand/status", List.of( "get" ) );
    expected.put( "/brand/draft", List.of( "get", "put", "delete" ) );
    expected.put( "/brand/draft/files/{path}", List.of( "get", "put", "delete" ) );
    expected.put( "/brand/draft/brand.css", List.of( "get" ) );
    expected.put( "/brand/publish", List.of( "post" ) );
    expected.put( "/brand/revisions", List.of( "get" ) );
    expected.put( "/brand/revert", List.of( "post" ) );
    expected.put( "/brand/reset", List.of( "post" ) );
    expected.put( "/brand/export", List.of( "get" ) );
    expected.put( "/brand/keycloak-theme.jar", List.of( "get" ) ); // CWBA-1496
    expected.put( "/brand/nav", List.of( "get" ) ); // CWBA-1498
    expected.put( "/brand/import", List.of( "post" ) );
    Set<String> names = new TreeSet<>();
    paths.fieldNames().forEachRemaining( names::add );
    assertEquals( new TreeSet<>( expected.keySet() ), names );
    expected.forEach( ( p, methods ) -> {
      for ( String m : methods ) {
        JsonNode op = paths.path( p ).path( m );
        assertTrue( p + " " + m, op.isObject() );
        boolean signedIn = "/brand/nav".equals( p ); // any signed-in user, no permission (CWBA-1498)
        boolean admin = !signedIn && !List.of( "/brand", "/brand.css", "/brand/assets/{file}" ).contains( p );
        if ( signedIn ) {
          assertTrue( p + " needs a sign-in", op.path( "responses" ).has( "401" ) );
          assertFalse( p + " needs no permission", op.path( "responses" ).has( "403" ) );
        } else if ( admin ) {
          assertTrue( p + " " + m + " answers 403 without the permission", op.path( "responses" ).has( "403" ) );
        } else if ( op.path( "responses" ).has( "403" ) || op.path( "responses" ).has( "401" ) ) {
          fail( p + " is public" );
        }
      }
    } );
  }
}
