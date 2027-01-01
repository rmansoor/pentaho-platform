/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import org.junit.BeforeClass;
import org.junit.Test;

/** brand.css (CWBA-1480): the same selectors as theme.css, the mock's values, nothing from free text. */
public class BrandCssTest {

  static final ObjectMapper JSON = new ObjectMapper();
  static JsonNode map;

  @BeforeClass
  public static void load() throws Exception {
    BrandContractTest.load();
    map = BrandService.loadTokenMap();
  }

  static String render( String brand ) throws Exception {
    return BrandCss.render( JSON.readTree( brand ), map, "test", p -> "files/" + p );
  }

  @Test
  public void theSamplesGiveTheMockStyleSheets() throws Exception {
    for ( String s : BrandContractTest.SAMPLE_NAMES ) {
      String mine = BrandCss.render( BrandContractTest.sample( s ), map, "x", p -> p );
      String mock = Files.readString( BrandContractTest.MOCK.resolve( s + ".brand.css" ) );
      for ( String block : new String[] { ":root {", ":root:not([data-theme=\"light\"]) {", ":root[data-theme=\"dark\"] {" } ) {
        assertEquals( s + " " + block, BrandContractTest.declarations( BrandContractTest.block( mock, block ) ),
          BrandContractTest.declarations( BrandContractTest.block( mine, block ) ) );
      }
    }
  }

  @Test
  public void aPackWithoutColoursOrFontWritesNoTokens() throws Exception {
    String css = render( "{\"schema\":1,\"name\":\"Acme\"}" );
    assertFalse( css, css.contains( "--hx-" ) );
    assertFalse( css, css.contains( "{" ) );
  }

  @Test
  public void onlyDarkColoursLeaveLightAlone() throws Exception {
    String css = render( "{\"schema\":1,\"colors\":{\"dark\":{\"accent\":\"#7c93ff\"}}}" );
    assertFalse( css, css.contains( "\n:root {" ) );
    assertTrue( css, css.contains( ":root[data-theme=\"dark\"] {" ) );
  }

  @Test
  public void aFontFromTheListSetsTheFontTokens() throws Exception {
    String css = render( "{\"schema\":1,\"fonts\":{\"sans\":\"Georgia\"}}" );
    assertTrue( css, css.contains( "--font-sans: Georgia, \"Times New Roman\", serif;" ) );
    assertTrue( css, css.contains( "--hx-font-sans: Georgia" ) );
    assertFalse( render( "{\"schema\":1,\"fonts\":{\"sans\":\"Plus Jakarta Sans\"}}" ).contains( "font" ) );
  }

  @Test
  public void anUploadedFontGetsFontFaceWithItsUrl() throws Exception {
    String css = render( "{\"schema\":1,\"fonts\":{\"sans\":{\"family\":\"Acme Sans\",\"licenseConfirmed\":true,"
      + "\"files\":[\"fonts/acme-regular.woff2\"]}}}" );
    assertTrue( css, css.contains( "font-family: \"Acme Sans\";" ) );
    assertTrue( css, css.contains( "url(\"files/fonts/acme-regular.woff2\")" ) );
  }

  @Test
  public void theLabelCantCloseTheComment() throws Exception {
    String css = BrandCss.render( JSON.readTree( "{\"schema\":1}" ), map, "x */ body{display:none} /*", p -> p );
    assertEquals( 1, css.split( "\\*/", -1 ).length - 1 );
    assertFalse( css, css.contains( "display:none" ) );
  }
}
