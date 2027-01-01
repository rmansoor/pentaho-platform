/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.util.Map;
import org.junit.BeforeClass;
import org.junit.Test;

/** The token rules' small language and its fall-backs (CWBA-1479). */
public class BrandTokensTest {

  static final ObjectMapper JSON = new ObjectMapper();
  static JsonNode map;

  @BeforeClass
  public static void load() throws Exception {
    try ( InputStream in = BrandTokensTest.class.getResourceAsStream( BrandContractTest.RES + "token-map-v1.json" ) ) {
      map = JSON.readTree( in );
    }
  }

  static BrandTokens tokens( String brand ) throws Exception {
    return BrandTokens.of( JSON.readTree( brand ), map );
  }

  static JsonNode rules( String light, String dark ) throws Exception {
    return JSON.readTree( "{\"defaults\":" + map.path( "defaults" ) + ",\"derived\":{\"--t\":{\"light\":\"" + light
      + "\",\"dark\":\"" + dark + "\"}}}" );
  }

  static String one( String rule, String brand ) throws Exception {
    return BrandTokens.of( JSON.readTree( brand ), rules( rule, rule ) ).derive( "light" ).get( "--t" );
  }

  static final String ACCENT_ONLY = "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#336699\"}}}";

  @Test
  public void aPackWithoutColoursKeepsTheExactHelixValues() throws Exception {
    BrandTokens t = tokens( "{\"schema\":1,\"name\":\"Acme\"}" );
    for ( String mode : new String[] { "light", "dark" } ) {
      assertFalse( t.changes( mode ) );
      Map<String, String> d = t.derive( mode );
      map.path( "helix" ).path( mode ).fields().forEachRemaining( e -> assertEquals( e.getKey(), e.getValue().asText(),
        d.get( e.getKey() ) ) );
    }
  }

  @Test
  public void darkIsWorkedOutFromLightWhenOnlyLightHasColours() throws Exception {
    BrandTokens t = tokens( ACCENT_ONLY );
    assertTrue( t.changes( "dark" ) );
    // mix(#336699, #ffffff, 0.35): 51 + 204 * 0.35 = 122.4 -> 122, 102 + 153 * 0.35 = 155.55 -> 156, 153 + 102 * 0.35 = 188.7 -> 189
    assertEquals( "#7a9cbd", t.baseColors( "dark" ).get( "accent" ) );
    // mix(Helix rail #1c2150, #000000, 0.5): 14, 16.5 -> 17, 40
    assertEquals( "#0e1128", t.baseColors( "dark" ).get( "rail" ) );
    assertEquals( "#336699", t.derive( "dark" ).get( "--hx-rail-active-bg" ) );   // light.accent
  }

  @Test
  public void missingBaseColoursComeFromTheDefaults() throws Exception {
    Map<String, String> b = tokens( ACCENT_ONLY ).baseColors( "light" );
    assertEquals( "#336699", b.get( "accent" ) );
    assertEquals( map.path( "defaults" ).path( "light" ).path( "fg" ).asText(), b.get( "fg" ) );
  }

  @Test
  public void mixRoundsHalfUp() throws Exception {
    assertEquals( "#808080", one( "mix(#000000, #ffffff, 0.5)", ACCENT_ONLY ) );   // 127.5 -> 128
    assertEquals( "#000000", one( "mix(#000000, #ffffff, 0)", ACCENT_ONLY ) );
    assertEquals( "#ffffff", one( "mix(#000000, #ffffff, 1)", ACCENT_ONLY ) );
    assertEquals( "#336699", one( "accent", ACCENT_ONLY ) );
  }

  @Test
  public void inkPicksTheColourWithMoreContrast() throws Exception {
    assertEquals( "#ffffff", one( "ink(#000000)", ACCENT_ONLY ) );
    assertEquals( "#111111", one( "ink(#ffffff)", ACCENT_ONLY ) );
    assertEquals( "#111111", one( "ink(#7c93ff)", ACCENT_ONLY ) );
    assertEquals( "#ffffff", one( "ink(mix(accent, #000000, 0.2))", ACCENT_ONLY ) );
  }

  @Test
  public void alphaIsWrittenAsRgbWithOpacity() throws Exception {
    assertEquals( "rgb(255 255 255 / 0.08)", one( "alpha(ink(#000000), 0.08)", ACCENT_ONLY ) );
  }

  @Test
  public void badRulesAreRefused() throws Exception {
    for ( String bad : new String[] { "nope", "mix(accent, #ffffff)", "url(x)", "light.nope", "#fff", "alpha(accent, x)" } ) {
      try {
        one( bad, ACCENT_ONLY );
        fail( bad );
      } catch ( IllegalArgumentException expected ) {
        // refused
      }
    }
  }

  @Test
  public void contrastIsWcag() {
    assertEquals( 21.0, BrandTokens.contrast( BrandTokens.rgb( "#000000" ), BrandTokens.rgb( "#ffffff" ) ), 0.001 );
    assertEquals( 1.0, BrandTokens.contrast( BrandTokens.rgb( "#3451d1" ), BrandTokens.rgb( "#3451d1" ) ), 0.001 );
    assertEquals( 4.54, BrandTokens.contrast( BrandTokens.rgb( "#767676" ), BrandTokens.rgb( "#ffffff" ) ), 0.01 );
  }
}
