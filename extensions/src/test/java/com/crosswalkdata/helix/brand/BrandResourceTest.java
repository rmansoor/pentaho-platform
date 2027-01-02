/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The brand API (CWBA-1483): public reads, Manage Branding for the rest, status codes and headers. */
public class BrandResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final ObjectMapper JSON = new ObjectMapper();

  BrandService service;
  boolean manager = true;
  String language;
  List<String> roles = List.of();
  String user = "suzy";
  final List<String> permissionChecks = new ArrayList<>();
  BrandResource api;
  BrandCssResource css;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    service = new BrandService( tmp.getRoot().toPath().resolve( "helix-brand" ), BrandStore.DEFAULT_TENANT,
      new BrandServiceTest.TestClock(), new BrandValidator() );
    api = new BrandResource( service, new BrandResource.Caller() {
      @Override
      public boolean canManageBranding() {
        permissionChecks.add( "check" );
        return manager;
      }

      @Override
      public String user() {
        return user;
      }

      @Override
      public List<String> roles() {
        return roles;
      }

      @Override
      public String contextPath() {
        return "/pentaho";
      }

      @Override
      public String language() {
        return language;
      }
    } );
    css = new BrandCssResource( service );
  }

  static InputStream in( String s ) {
    return new ByteArrayInputStream( s.getBytes( StandardCharsets.UTF_8 ) );
  }

  static JsonNode body( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  void publishSample( String name ) throws Exception {
    Response r = api.importPack( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( name ), false ) ),
      false );
    assertEquals( r.getEntity().toString(), 200, r.getStatus() );
    assertEquals( 200, api.publish( in( "" ) ).getStatus() );
  }

  @Test
  public void theDefaultBrandIsTheContractsExample() throws Exception {
    Response r = api.getBrand( null );
    assertEquals( 200, r.getStatus() );
    JsonNode expected = JSON.readTree( BrandContractTest.MOCK.resolve( "default.brand.json" ).toFile() );
    assertEquals( expected, body( r ) );
    assertEquals( "public, max-age=60", r.getHeaderString( "Cache-Control" ) );
    assertEquals( "\"" + BrandService.DEFAULT_HASH + "\"", r.getHeaderString( "ETag" ) );
  }

  @Test
  public void thePublicBrandHasOnlyPublicFields() throws Exception {
    publishSample( "acme-analytics" );
    JsonNode b = body( api.getBrand( null ) );
    assertEquals( "Acme Analytics", b.path( "name" ).asText() );
    assertEquals( 1, b.path( "revision" ).asInt() );
    assertTrue( b.path( "logos" ).path( "mark" ).asText().matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );
    for ( String hidden : List.of( "email", "reports", "localized", "problem", "storage", "client", "fonts" ) ) {
      assertFalse( hidden, b.has( hidden ) );
    }
    // of the layout only what is the same for everyone (CWBA-1499)
    List<String> layout = new ArrayList<>();
    b.path( "layout" ).fieldNames().forEachRemaining( layout::add );
    assertEquals( List.of( "navPosition", "railCollapsed" ), layout );
    assertEquals( "/pentaho/api/helix/brand.css?v=" + b.path( "hash" ).asText(), b.path( "css" ).asText() );
  }

  @Test
  public void textsComeInTheRequestsLanguage() throws Exception {
    publishSample( "acme-analytics" );
    JsonNode brand = BrandContractTest.sample( "acme-analytics" );
    String lang = brand.path( "localized" ).fieldNames().next();
    language = lang;
    JsonNode b = body( api.getBrand( null ) );
    assertEquals( lang, b.path( "language" ).asText() );
    JsonNode loc = brand.path( "localized" ).path( lang );
    if ( loc.has( "name" ) ) {
      assertEquals( loc.path( "name" ).asText(), b.path( "name" ).asText() );
    }
    language = "xx";
    assertEquals( "Acme Analytics", body( api.getBrand( null ) ).path( "name" ).asText() );
  }

  @Test
  public void aMatchingETagGives304() throws Exception {
    publishSample( "lakeside-health" );
    Response r = api.getBrand( null );
    String tag = r.getHeaderString( "ETag" );
    assertEquals( 304, api.getBrand( tag ).getStatus() );
    assertEquals( 304, api.getBrand( "W/" + tag ).getStatus() );
    assertEquals( 200, api.getBrand( "\"0000000000000000\"" ).getStatus() );
    Response c = css.getCss( null );
    assertEquals( 200, c.getStatus() );
    assertEquals( "nosniff", c.getHeaderString( "X-Content-Type-Options" ) );
    assertTrue( c.getMediaType().toString().startsWith( "text/css" ) );
    assertTrue( c.getEntity().toString().contains( "--hx-accent" ) );
    assertEquals( 304, css.getCss( c.getHeaderString( "ETag" ) ).getStatus() );
  }

  @Test
  public void assetsAreServedByHashWithSafeHeaders() throws Exception {
    publishSample( "lakeside-health" );
    String url = body( api.getBrand( null ) ).path( "logos" ).path( "mark" ).asText();
    String file = url.substring( url.lastIndexOf( '/' ) + 1 );
    Response r = api.getAsset( file );
    assertEquals( 200, r.getStatus() );
    assertEquals( "image/png", r.getMediaType().toString() );
    assertEquals( BrandResource.IMMUTABLE, r.getHeaderString( "Cache-Control" ) );
    assertEquals( "nosniff", r.getHeaderString( "X-Content-Type-Options" ) );
    assertEquals( BrandResource.ASSET_CSP, r.getHeaderString( "Content-Security-Policy" ) );
    assertEquals( file.substring( 0, 32 ), BrandPack.assetName( (byte[]) r.getEntity() ).substring( 0, 32 ) );
    for ( String bad : List.of( "../current.json", "current.json", file.replace( ".png", ".jpg" ),
      "00000000000000000000000000000000.png", file.toUpperCase(), file + "/x" ) ) {
      assertEquals( bad, 404, api.getAsset( bad ).getStatus() );
    }
  }

  @Test
  public void withoutManageBrandingEveryAdminCallIs403BeforeAnythingIsRead() throws Exception {
    publishSample( "acme-analytics" );
    api.saveDraft( in( "{\"schema\":1,\"name\":\"Secret draft\"}" ) );
    manager = false;
    byte[] zip = BrandZipTest.zip( BrandZipTest.sampleEntries( "lakeside-health" ), false );
    List<Response> refused = List.of( api.getStatus(), api.getDraft(), api.saveDraft( in( "{\"schema\":1}" ) ),
      api.discardDraft(), api.getDraftCss(), api.getDraftFile( "logos/mark.png" ),
      api.putDraftFile( "logos/mark.png", new ByteArrayInputStream( BrandImagesTest.png( 4, 4 ) ) ),
      api.deleteDraftFile( "logos/mark.png" ), api.publish( in( "" ) ), api.getRevisions(),
      api.revert( in( "{\"revision\":1}" ) ), api.reset( in( "" ) ), api.export( null, null ),
      api.importPack( new ByteArrayInputStream( zip ), false ) );
    for ( Response r : refused ) {
      assertEquals( 403, r.getStatus() );
      assertNull( r.getEntity() );
    }
    manager = true;
    assertEquals( "Secret draft", body( api.getDraft() ).path( "brand" ).path( "name" ).asText() );
    assertEquals( 1, body( api.getStatus() ).path( "revision" ).asInt() );
    // the public calls need no permission
    permissionChecks.clear();
    manager = false;
    assertEquals( 200, api.getBrand( null ).getStatus() );
    assertEquals( List.of(), permissionChecks );
  }

  @Test
  public void theDraftRoundTrip() throws Exception {
    JsonNode none = body( api.getDraft() );
    assertFalse( none.path( "draft" ).asBoolean() );
    String cc = api.getDraft().getHeaderString( "Cache-Control" );
    assertTrue( cc, cc.contains( "no-store" ) && cc.contains( "private" ) );
    Response up = api.putDraftFile( "logos/mark.png", new ByteArrayInputStream( BrandImagesTest.png( 64, 64 ) ) );
    assertEquals( 200, up.getStatus() );
    assertEquals( "/pentaho/api/helix/brand/draft/files/logos/mark.png",
      body( up ).path( "files" ).path( "logos/mark.png" ).asText() );
    Response saved = api.saveDraft( in( "{\"schema\":1,\"name\":\"Acme\",\"logos\":{\"mark\":\"logos/mark.png\"},"
      + "\"colors\":{\"light\":{\"accent\":\"#0b6e4f\"}}}" ) );
    JsonNode d = body( saved );
    assertTrue( d.path( "draft" ).asBoolean() );
    assertTrue( d.path( "validation" ).path( "ok" ).asBoolean() );
    assertEquals( "#0b6e4f", d.path( "tokens" ).path( "light" ).path( "--hx-accent" ).asText() );
    assertEquals( "suzy", d.path( "savedBy" ).asText() );
    Response file = api.getDraftFile( "logos/mark.png" );
    assertEquals( 200, file.getStatus() );
    assertEquals( "image/png", file.getMediaType().toString() );
    assertEquals( 404, api.getDraftFile( "logos/none.png" ).getStatus() );
    assertEquals( 404, api.getDraftFile( "../current.json" ).getStatus() );
    assertTrue( api.getDraftCss().getEntity().toString().contains( "files/logos/mark.png" )
      || api.getDraftCss().getEntity().toString().contains( "--hx-accent: #0b6e4f" ) );
    assertEquals( 204, api.deleteDraftFile( "logos/mark.png" ).getStatus() );
    assertEquals( 204, api.discardDraft().getStatus() );
    assertFalse( body( api.getDraft() ).path( "draft" ).asBoolean() );
  }

  @Test
  public void badDraftsAndFilesGetTheirStatus() throws Exception {
    assertEquals( 422, api.saveDraft( in( "{not json" ) ).getStatus() );
    assertEquals( 422, api.saveDraft( in( "{\"schema\":2}" ) ).getStatus() );
    assertEquals( 422, api.saveDraft( in( "[1]" ) ).getStatus() );
    Response big = api.saveDraft( new ByteArrayInputStream( new byte[ BrandResource.MAX_BRAND_JSON + 1 ] ) );
    assertEquals( 413, big.getStatus() );
    // saved with problems: work is not lost, Publish refuses it
    Response withProblems = api.saveDraft( in( "{\"schema\":1,\"name\":\"<script>\"}" ) );
    assertEquals( 200, withProblems.getStatus() );
    assertFalse( body( withProblems ).path( "validation" ).path( "ok" ).asBoolean() );
    Response pub = api.publish( in( "" ) );
    assertEquals( 422, pub.getStatus() );
    assertEquals( "SCHEMA", body( pub ).path( "errors" ).path( 0 ).path( "rule" ).asText() );

    Response svg = api.putDraftFile( "logos/mark.png", in( "<svg onload=alert(1)/>" ) );
    assertEquals( 422, svg.getStatus() );
    assertEquals( "IMAGE_TYPE", body( svg ).path( "errors" ).path( 0 ).path( "rule" ).asText() );
    assertEquals( 413, api.putDraftFile( "logos/mark.png",
      new ByteArrayInputStream( new byte[ BrandImages.MAX_BYTES + 1 ] ) ).getStatus() );
    for ( String bad : List.of( "../../current.json", "logos/Mark.png", "logos/mark.svg", "fonts/a.woff2", "brand.json",
      "logos/../x.png" ) ) {
      assertEquals( bad, 422, api.putDraftFile( bad, new ByteArrayInputStream( BrandImagesTest.png( 4, 4 ) ) )
        .getStatus() );
    }
    assertFalse( Files.exists( tmp.getRoot().toPath().resolve( "current.json" ) ) );
  }

  @Test
  public void publishRevertResetAndConflicts() throws Exception {
    assertEquals( 404, api.publish( in( "" ) ).getStatus() );
    publishSample( "lakeside-health" );
    api.saveDraft( in( "{\"schema\":1,\"name\":\"Second\"}" ) );
    assertEquals( 409, api.publish( in( "{\"expectedRevision\":0}" ) ).getStatus() );
    Response ok = api.publish( in( "{\"expectedRevision\":1}" ) );
    assertEquals( 200, ok.getStatus() );
    assertEquals( 2, body( ok ).path( "revision" ).asInt() );
    assertEquals( 400, api.publish( in( "not json" ) ).getStatus() );

    Response reset = api.reset( in( "{}" ) );
    assertEquals( 200, reset.getStatus() );
    assertTrue( body( reset ).path( "isDefault" ).asBoolean() );
    assertEquals( "Helix", body( api.getBrand( null ) ).path( "name" ).asText() );

    assertEquals( 400, api.revert( in( "{}" ) ).getStatus() );
    assertEquals( 404, api.revert( in( "{\"revision\":99}" ) ).getStatus() );
    Response back = api.revert( in( "{\"revision\":1,\"expectedRevision\":3}" ) );
    assertEquals( 200, back.getStatus() );
    assertEquals( BrandContractTest.sample( "lakeside-health" ).path( "name" ).asText(),
      body( api.getBrand( null ) ).path( "name" ).asText() );

    JsonNode revs = body( api.getRevisions() );
    assertEquals( 4, revs.path( 0 ).path( "revision" ).asInt() );
    assertTrue( revs.path( 0 ).path( "current" ).asBoolean() );
    assertEquals( "revert", revs.path( 0 ).path( "action" ).asText() );
    assertEquals( "suzy", revs.path( 0 ).path( "publishedBy" ).asText() );
    assertEquals( "reset", revs.path( 1 ).path( "action" ).asText() );
    assertTrue( revs.path( 1 ).path( "isDefault" ).asBoolean() );
  }

  @Test
  public void importAndExport() throws Exception {
    byte[] zip = BrandZipTest.zip( BrandZipTest.sampleEntries( "acme-analytics" ), false );
    Response dry = api.importPack( new ByteArrayInputStream( zip ), true );
    assertEquals( 200, dry.getStatus() );
    assertFalse( body( dry ).path( "applied" ).asBoolean() );
    assertFalse( body( api.getStatus() ).path( "draft" ).asBoolean() );
    Response real = api.importPack( new ByteArrayInputStream( zip ), false );
    assertTrue( body( real ).path( "applied" ).asBoolean() );
    assertEquals( 0, body( api.getStatus() ).path( "revision" ).asInt() );

    Response exp = api.export( "draft", null );
    assertEquals( 200, exp.getStatus() );
    assertEquals( "attachment; filename=\"acme-analytics-draft.zip\"", exp.getHeaderString( "Content-Disposition" ) );
    assertTrue( BrandZip.read( new ByteArrayInputStream( (byte[]) exp.getEntity() ) ).ok() );
    assertEquals( 404, api.export( null, 5 ).getStatus() );
    assertEquals( 400, api.export( "everything", null ).getStatus() );

    Map<String, byte[]> evil = BrandZipTest.sampleEntries( "lakeside-health" );
    evil.put( "../../evil.png", BrandImagesTest.png( 4, 4 ) );
    Response refused = api.importPack( new ByteArrayInputStream( BrandZipTest.zip( evil, false ) ), false );
    assertEquals( 422, refused.getStatus() );
    assertEquals( "ZIP_PATH", body( refused ).path( "errors" ).path( 0 ).path( "rule" ).asText() );
    assertEquals( 422, api.importPack( null, false ).getStatus() );
  }

  /** Every call of the contract (docs/api/brand-v1.openapi.yaml) has its method here, and nothing more. */
  @Test
  public void theResourcesServeExactlyTheContractsCalls() throws Exception {
    java.util.Set<String> contract = new java.util.TreeSet<>();
    JsonNode paths = BrandContractTest.openApi().path( "paths" );
    paths.fieldNames().forEachRemaining( p -> paths.path( p ).fieldNames().forEachRemaining(
      m -> contract.add( m.toUpperCase( java.util.Locale.ROOT ) + " " + p.replace( "{path}", "{path: .+}" ) ) ) );
    java.util.Set<String> served = new java.util.TreeSet<>();
    for ( Class<?> c : List.of( BrandResource.class, BrandCssResource.class ) ) {
      String root = c.getAnnotation( jakarta.ws.rs.Path.class ).value().substring( "/helix".length() );
      for ( java.lang.reflect.Method m : c.getDeclaredMethods() ) {
        jakarta.ws.rs.Path sub = m.getAnnotation( jakarta.ws.rs.Path.class );
        for ( Class<? extends java.lang.annotation.Annotation> verb : List.of( jakarta.ws.rs.GET.class,
          jakarta.ws.rs.PUT.class, jakarta.ws.rs.POST.class, jakarta.ws.rs.DELETE.class ) ) {
          if ( m.isAnnotationPresent( verb ) ) {
            served.add( verb.getSimpleName() + " " + root + ( sub == null ? "" : sub.value() ) );
          }
        }
      }
    }
    assertEquals( contract, served );
  }

  @Test
  public void aFontNeedsTheLicenceConfirmedAndEndsUpInBrandCss() throws Exception {
    byte[] font = BrandFontTest.font();
    Response noLicence = api.putDraftFile( "fonts/acme-sans.woff2", new ByteArrayInputStream( font ) );
    assertEquals( 422, noLicence.getStatus() );
    assertEquals( "FONT_LICENSE", body( noLicence ).path( "errors" ).path( 0 ).path( "rule" ).asText() );
    assertEquals( 422, api.putDraftFile( "fonts/acme-sans.woff2", "yes", new ByteArrayInputStream( font ) ).getStatus() );
    assertEquals( 413, api.putDraftFile( "fonts/acme-sans.woff2", "true",
      new ByteArrayInputStream( new byte[ BrandFont.MAX_BYTES + 1 ] ) ).getStatus() );
    Response ttf = api.putDraftFile( "fonts/acme-sans.woff2", "true", new ByteArrayInputStream(
      java.util.Arrays.copyOf( new byte[] { 0, 1, 0, 0 }, 64 ) ) );
    assertEquals( 422, ttf.getStatus() );
    assertEquals( "FONT_TYPE", body( ttf ).path( "errors" ).path( 0 ).path( "rule" ).asText() );
    assertEquals( 422, api.putDraftFile( "logos/mark.png", "true", new ByteArrayInputStream( font ) ).getStatus() );

    Response up = api.putDraftFile( "fonts/acme-sans.woff2", "true", new ByteArrayInputStream( font ) );
    assertEquals( up.getEntity().toString(), 200, up.getStatus() );
    Response saved = api.saveDraft( in( "{\"schema\":1,\"name\":\"Acme\",\"fonts\":{\"sans\":{\"family\":"
      + "\"Acme Sans\",\"licenseConfirmed\":true,\"files\":[\"fonts/acme-sans.woff2\"]}}}" ) );
    assertEquals( saved.getEntity().toString(), 200, saved.getStatus() );
    Response pub = api.publish( in( "" ) );
    assertEquals( pub.getEntity().toString(), 200, pub.getStatus() );

    String text = css.getCss( null ).getEntity().toString();
    assertTrue( text, text.contains( "@font-face {\n  font-family: \"Acme Sans\";" ) );
    assertTrue( text, text.contains( "--hx-font-sans: \"Acme Sans\", system-ui, sans-serif;" ) );
    java.util.regex.Matcher m = java.util.regex.Pattern.compile(
      "url\\(\"brand/assets/([0-9a-f]{32}\\.woff2)\"\\) format\\(\"woff2\"\\)" ).matcher( text );
    assertTrue( "relative to brand.css, so any context path works: " + text, m.find() );
    Response asset = api.getAsset( m.group( 1 ) );
    assertEquals( 200, asset.getStatus() );
    assertEquals( "font/woff2", asset.getMediaType().toString() );
    assertEquals( "nosniff", asset.getHeaderString( "X-Content-Type-Options" ) );
    assertEquals( BrandResource.ASSET_CSP, asset.getHeaderString( "Content-Security-Policy" ) );
    assertArrayEquals( font, (byte[]) asset.getEntity() );
    assertEquals( "Acme Sans", body( api.getBrand( null ) ).path( "font" ).asText() );
  }

  @Test
  public void aPackWithAFontImportsAndABadFontIsRefused() throws Exception {
    Map<String, byte[]> e = new java.util.LinkedHashMap<>();
    e.put( "brand.json", ( "{\"schema\":1,\"name\":\"Acme\",\"fonts\":{\"sans\":{\"family\":\"Acme Sans\","
      + "\"licenseConfirmed\":true,\"files\":[\"fonts/acme-sans.woff2\"]}}}" ).getBytes( StandardCharsets.UTF_8 ) );
    e.put( "fonts/acme-sans.woff2", BrandFontTest.font() );
    Response ok = api.importPack( new ByteArrayInputStream( BrandZipTest.zip( e, false ) ), false );
    assertEquals( ok.getEntity().toString(), 200, ok.getStatus() );
    byte[] bad = BrandFontTest.font();
    bad[ 15 ] = 1;
    e.put( "fonts/acme-sans.woff2", bad );
    Response no = api.importPack( new ByteArrayInputStream( BrandZipTest.zip( e, false ) ), false );
    assertEquals( 422, no.getStatus() );
    assertTrue( no.getEntity().toString(), no.getEntity().toString().contains( "FONT_INVALID" ) );
    e.put( "brand.json", ( "{\"schema\":1,\"fonts\":{\"sans\":{\"family\":\"Acme Sans\","
      + "\"files\":[\"fonts/acme-sans.woff2\"]}}}" ).getBytes( StandardCharsets.UTF_8 ) );
    e.put( "fonts/acme-sans.woff2", BrandFontTest.font() );
    assertEquals( "no licence confirmation in brand.json", 422,
      api.importPack( new ByteArrayInputStream( BrandZipTest.zip( e, false ) ), false ).getStatus() );
  }

  /** CWBA-1494: a pack with SVG logos; the mark stays SVG, the favicon and the e-mail logo are drawn as PNG. */
  Map<String, byte[]> svgPack( String mark ) throws Exception {
    Map<String, byte[]> e = BrandZipTest.sampleEntries( "lakeside-health" );
    com.fasterxml.jackson.databind.node.ObjectNode b = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(
      e.get( "brand.json" ) );
    com.fasterxml.jackson.databind.node.ObjectNode logos = b.with( "logos" );
    logos.put( "mark", "logos/mark.svg" );
    logos.put( "favicon", "logos/mark.svg" );
    logos.put( "email", "logos/mark.svg" );
    logos.put( "appleTouch", "logos/favicon.png" );
    e.remove( "logos/mark.png" );
    e.put( "brand.json", JSON.writeValueAsBytes( b ) );
    e.put( "logos/mark.svg", mark.getBytes( StandardCharsets.UTF_8 ) );
    return e;
  }

  @Test
  public void svgLogosAreServedSandboxedAndDrawnAsPngWhereNeeded() throws Exception {
    Response r = api.importPack( new ByteArrayInputStream( BrandZipTest.zip( svgPack( BrandSvgTest.LOGO ), false ) ),
      false );
    assertEquals( r.getEntity().toString(), 200, r.getStatus() );
    assertEquals( 200, api.publish( in( "" ) ).getStatus() );
    JsonNode logos = body( api.getBrand( null ) ).path( "logos" );
    String mark = logos.path( "mark" ).asText();
    String favicon = logos.path( "favicon" ).asText();
    assertTrue( mark, mark.matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.svg" ) );
    assertTrue( favicon, favicon.matches( "/pentaho/api/helix/brand/assets/[0-9a-f]{32}\\.png" ) );

    Response svg = api.getAsset( mark.substring( mark.lastIndexOf( '/' ) + 1 ) );
    assertEquals( 200, svg.getStatus() );
    assertEquals( "image/svg+xml", svg.getMediaType().toString() );
    assertEquals( "nosniff", svg.getHeaderString( "X-Content-Type-Options" ) );
    assertTrue( svg.getHeaderString( "Content-Security-Policy" ).contains( "sandbox" ) );
    assertTrue( svg.getHeaderString( "Content-Security-Policy" ).startsWith( "default-src 'none'" ) );
    String served = new String( (byte[]) svg.getEntity(), StandardCharsets.UTF_8 );
    assertFalse( served, served.contains( "inkscape" ) );

    Response png = api.getAsset( favicon.substring( favicon.lastIndexOf( '/' ) + 1 ) );
    assertEquals( 200, png.getStatus() );
    assertEquals( "image/png", png.getMediaType().toString() );
    assertEquals( "png", BrandPack.type( (byte[]) png.getEntity() ) );

    // the Java side (e-mail, PDF, Keycloak export) gets PNG bytes for any logo
    BrandService.Snapshot s = service.published();
    assertEquals( "png", BrandPack.type( s.raster( "logos/mark.svg" ) ) );
    assertEquals( "png", BrandPack.type( s.raster( "logos/favicon.png" ) ) );
    assertTrue( s.rasterAsset( "logos/mark.svg" ).endsWith( ".png" ) );
  }

  @Test
  public void aMaliciousSvgIsRefusedOnImportAndUpload() throws Exception {
    String bad = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\"><script>alert(1)</script></svg>";
    Response r = api.importPack( new ByteArrayInputStream( BrandZipTest.zip( svgPack( bad ), false ) ), false );
    assertEquals( 422, r.getStatus() );
    assertTrue( r.getEntity().toString(), r.getEntity().toString().contains( "SVG_UNSAFE" ) );
    Response up = api.putDraftFile( "logos/mark.svg", new ByteArrayInputStream( bad.getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( 422, up.getStatus() );
    assertTrue( up.getEntity().toString(), up.getEntity().toString().contains( "SVG_UNSAFE" ) );
    // and an SVG is for logos only
    Response panel = api.putDraftFile( "signin/panel.svg", new ByteArrayInputStream(
      BrandSvgTest.LOGO.getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( 422, panel.getStatus() );
  }

  @Test
  public void theKeycloakThemeIsForBrandManagersOnly() throws Exception {
    publishSample( "acme-analytics" );
    Response r = api.keycloakTheme( null );
    assertEquals( 200, r.getStatus() );
    assertEquals( "application/java-archive", r.getMediaType().toString() );
    String cd = r.getHeaderString( "Content-Disposition" );
    assertTrue( cd, cd.matches( "attachment; filename=\"helix-brand-keycloak-theme-[a-z0-9-]+-r1\\.jar\"" ) );
    assertEquals( "nosniff", r.getHeaderString( "X-Content-Type-Options" ) );
    Map<String, byte[]> e = BrandKeycloakThemeTest.entries( (byte[]) r.getEntity() );
    assertTrue( new String( e.get( BrandKeycloakTheme.BASE + "theme.properties" ), StandardCharsets.UTF_8 ),
      new String( e.get( BrandKeycloakTheme.BASE + "theme.properties" ), StandardCharsets.UTF_8 )
        .matches( "(?s)# Helix brand [a-z0-9-]+ revision 1 \\([0-9a-f]{1,8}\\)\n.*" ) );
    assertEquals( 404, api.keycloakTheme( "draft" ).getStatus() );
    api.saveDraft( in( "{\"schema\":1,\"name\":\"Draft Co\"}" ) );
    Response d = api.keycloakTheme( "draft" );
    assertEquals( 200, d.getStatus() );
    assertTrue( d.getHeaderString( "Content-Disposition" ).endsWith( "-draft.jar\"" ) );
    assertEquals( 400, api.keycloakTheme( "other" ).getStatus() );
    manager = false;
    assertEquals( 403, api.keycloakTheme( null ).getStatus() );
  }

  // ------------------------------------------------------------------ CWBA-1498 navigation

  @Test
  public void navGivesTheSignedInUserTheirRuleOnly() throws Exception {
    publishSample( "acme-analytics" );
    manager = false;
    roles = List.of( "Business Analyst" );
    Response r = api.getNav();
    assertEquals( 200, r.getStatus() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    JsonNode nav = body( r );
    assertEquals( 0, nav.path( "rule" ).asInt() );
    assertTrue( nav.path( "hideAreas" ).toString().contains( "schedules" ) );
    assertEquals( "/files?path=%2Fpublic%2FQuarterly", nav.path( "startPage" ).asText() );
    assertFalse( "the rules themselves stay with Manage Branding", r.getEntity().toString().contains( "\"roles\"" ) );
    assertFalse( r.getEntity().toString().contains( "Report Author" ) );
    assertTrue( "no Manage Branding needed", r.getStatus() == 200 );
  }

  @Test
  public void navNeedsASignIn() throws Exception {
    user = null;
    assertEquals( 401, api.getNav().getStatus() );
  }

  @Test
  public void navKeepsBrandingForManagers() throws Exception {
    publishSample( "acme-analytics" );
    manager = true;
    roles = List.of( "Report Author" );
    JsonNode nav = body( api.getNav() );
    assertEquals( 1, nav.path( "rule" ).asInt() );
    assertFalse( nav.path( "hideAdminTabs" ).toString().contains( "branding" ) );
  }
}
