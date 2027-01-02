/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.BeforeClass;
import org.junit.Test;

/** Contrast (CWBA-1481): 4.5:1 text errors, 3:1 non-text warnings, a passing colour suggested. */
public class BrandContrastTest {

  static final ObjectMapper JSON = new ObjectMapper();
  static JsonNode map;

  @BeforeClass
  public static void load() throws Exception {
    BrandContractTest.load();
    map = BrandService.loadTokenMap();
  }

  static List<BrandProblem> errors( JsonNode brand ) {
    List<BrandProblem> e = new ArrayList<>();
    BrandContrast.check( brand, map, e, new ArrayList<>() );
    return e;
  }

  static List<BrandProblem> warnings( JsonNode brand ) {
    List<BrandProblem> w = new ArrayList<>();
    BrandContrast.check( brand, map, new ArrayList<>(), w );
    return w;
  }

  @Test
  public void theSamplesAndAPackWithoutColoursPass() throws Exception {
    for ( String s : BrandContractTest.SAMPLE_NAMES ) {
      assertEquals( s, List.of(), BrandContrast.all( BrandContractTest.sample( s ), map ) );
    }
    assertEquals( List.of(), BrandContrast.all( JSON.readTree( "{\"schema\":1,\"name\":\"x\"}" ), map ) );
  }

  @Test
  public void lowTextContrastIsAnErrorWithAPassingSuggestion() throws Exception {
    ObjectNode brand = (ObjectNode) JSON.readTree(
      "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#3451d1\",\"fg\":\"#9a9a9a\"}}}" );
    List<BrandProblem> e = errors( brand );
    BrandProblem fg = e.stream().filter( p -> p.tokens().equals( List.of( "--hx-fg", "--hx-bg" ) ) ).findFirst().get();
    assertEquals( "colors.light.fg", fg.field() );
    assertEquals( "light", fg.theme() );
    assertEquals( "CONTRAST_TEXT", fg.rule() );
    assertTrue( fg.ratio() < 4.5 );
    assertEquals( 4.5, fg.required(), 0 );
    assertNotNull( fg.suggestion() );
    ( (ObjectNode) brand.path( "colors" ).path( "light" ) ).put( "fg", fg.suggestion() );
    assertTrue( errors( brand ).stream().noneMatch( p -> p.tokens().equals( List.of( "--hx-fg", "--hx-bg" ) ) ) );
  }

  @Test
  public void theSuggestionIsTheNearestPassingColour() throws Exception {
    JsonNode brand = JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#3451d1\",\"fg\":\"#808080\"}}}" );
    BrandProblem p = errors( brand ).stream().filter( x -> "--hx-fg".equals( x.tokens().get( 0 ) ) ).findFirst().get();
    // darker by the smallest step: one step less must still fail
    int[] s = BrandTokens.rgb( p.suggestion() );
    assertTrue( p.suggestion(), s[ 0 ] < 0x80 );
    assertTrue( BrandTokens.contrast( s, BrandTokens.rgb( "#f7f8fc" ) ) >= 4.5 );
    int[] lessDark = { s[ 0 ] + 2, s[ 1 ] + 2, s[ 2 ] + 2 };
    assertTrue( BrandTokens.contrast( lessDark, BrandTokens.rgb( "#f7f8fc" ) ) < 4.5 );
  }

  @Test
  public void lowNonTextContrastIsOnlyAWarning() throws Exception {
    // a dim dark-theme accent: white text on it reads well, but as a control colour it hardly stands out
    JsonNode brand = JSON.readTree( "{\"schema\":1,\"colors\":{\"dark\":{\"accent\":\"#3a3f8f\"}}}" );
    assertEquals( List.of(), errors( brand ) );
    List<BrandProblem> w = warnings( brand );
    assertTrue( w.toString(), w.stream().anyMatch( p -> p.tokens().equals( List.of( "--hx-accent", "--hx-surface" ) ) ) );
    assertTrue( w.stream().allMatch( p -> "CONTRAST_NON_TEXT".equals( p.rule() ) && "dark".equals( p.theme() ) ) );
  }

  @Test
  public void aPaleAccentFailsTheActiveRailItem() throws Exception {
    // the rail's white text sits on the accent when an item is active
    JsonNode brand = JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#ffd54f\"}}}" );
    assertTrue( errors( brand ).stream().anyMatch( p -> p.tokens().equals(
      List.of( "--hx-rail-fg-strong", "--hx-rail-active-bg" ) ) && "colors.light.accent".equals( p.field() ) ) );
  }

  @Test
  public void darkThemeProblemsSayDark() throws Exception {
    JsonNode brand = JSON.readTree( "{\"schema\":1,\"colors\":{\"dark\":{\"accent\":\"#7c93ff\",\"fg\":\"#303030\"}}}" );
    List<BrandProblem> e = errors( brand );
    assertTrue( e.toString(), e.stream().anyMatch( p -> "dark".equals( p.theme() ) && "colors.dark.fg".equals( p.field() ) ) );
    assertTrue( e.stream().noneMatch( p -> "light".equals( p.theme() ) ) );
  }
}
