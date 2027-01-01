/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Contrast rules (CWBA-1481): after the tokens are worked out, each pair in the token map's "contrast" list must reach
 * 4.5:1 (text: an error, blocks Publish) or 3:1 (non-text: a warning), in every theme the pack changes. Each problem
 * names the base colour to change and suggests the nearest one that passes: the same colour made darker or lighter by
 * the smallest step that works.
 */
public final class BrandContrast {

  public static final double TEXT = 4.5;
  public static final double NON_TEXT = 3.0;

  /** Which base colour moves a pair: the one the first token mostly comes from. */
  static final Map<String, String> MOVES = Map.ofEntries(
    Map.entry( "--hx-fg", "fg" ), Map.entry( "--hx-fg-muted", "fg" ), Map.entry( "--hx-fg-soft", "fg" ),
    Map.entry( "--hx-accent-ink", "accent" ), Map.entry( "--hx-accent", "accent" ), Map.entry( "--hx-focus", "accent" ),
    Map.entry( "--hx-rail-fg", "rail" ), Map.entry( "--hx-rail-fg-strong", "accent" ),
    Map.entry( "--hx-border-strong", "border" ) );

  private BrandContrast() {
  }

  /** Errors (text pairs) and warnings (non-text pairs) of a brand.json that fits the schema. */
  public static void check( JsonNode brand, JsonNode tokenMap, List<BrandProblem> errors, List<BrandProblem> warnings ) {
    BrandTokens t = BrandTokens.of( brand, tokenMap );
    for ( String theme : List.of( "light", "dark" ) ) {
      if ( !t.changes( theme ) ) {
        continue;
      }
      Map<String, String> tokens = t.derive( theme );
      pairs( brand, tokenMap, theme, tokens, "text", TEXT, "CONTRAST_TEXT", errors );
      pairs( brand, tokenMap, theme, tokens, "nonText", NON_TEXT, "CONTRAST_NON_TEXT", warnings );
    }
  }

  private static void pairs( JsonNode brand, JsonNode map, String theme, Map<String, String> tokens, String kind,
                             double min, String rule, List<BrandProblem> out ) {
    for ( JsonNode pair : map.path( "contrast" ).path( kind ) ) {
      String a = pair.get( 0 ).asText();
      String b = pair.get( 1 ).asText();
      double r = ratio( tokens, a, b );
      if ( r >= min ) {
        continue;
      }
      String base = MOVES.getOrDefault( a, "fg" );
      // in dark, the active rail item uses the light accent
      String baseTheme = "dark".equals( theme ) && "--hx-rail-active-bg".equals( b ) ? "light" : theme;
      String suggestion = suggest( brand, map, baseTheme, base, theme, a, b, min );
      out.add( new BrandProblem( "colors." + baseTheme + "." + base, theme, rule,
        String.format( java.util.Locale.ROOT, "%s on %s is %.2f:1 in the %s theme; at least %.1f:1 is needed", a, b, r,
          theme, min ), List.of( a, b ), r, min, suggestion ) );
    }
  }

  static double ratio( Map<String, String> tokens, String a, String b ) {
    return BrandTokens.contrast( BrandTokens.rgb( tokens.get( a ) ), BrandTokens.rgb( tokens.get( b ) ) );
  }

  /**
   * The nearest colour for {@code base} in {@code baseTheme} that makes the pair pass in {@code theme}: the current value
   * mixed with black or white by the smallest step (1 % at a time). Null when none does.
   */
  static String suggest( JsonNode brand, JsonNode map, String baseTheme, String base, String theme, String a, String b,
                         double min ) {
    String current = BrandTokens.of( brand, map ).baseColors( baseTheme ).get( base );
    int[] rgb = BrandTokens.rgb( current );
    for ( int step = 1; step <= 100; step++ ) {
      double t = step / 100.0;
      for ( int[] toward : new int[][] { { 0, 0, 0 }, { 255, 255, 255 } } ) {
        int[] c = new int[ 3 ];
        for ( int i = 0; i < 3; i++ ) {
          c[ i ] = (int) Math.floor( rgb[ i ] + ( toward[ i ] - rgb[ i ] ) * t + 0.5 );
        }
        String candidate = BrandTokens.hex( c );
        ObjectNode tried = brand.deepCopy();
        ObjectNode colors = tried.has( "colors" ) ? (ObjectNode) tried.get( "colors" ) : tried.putObject( "colors" );
        ObjectNode palette = colors.has( baseTheme ) ? (ObjectNode) colors.get( baseTheme ) : colors.putObject( baseTheme );
        if ( !palette.has( "accent" ) ) {
          palette.put( "accent", BrandTokens.of( brand, map ).baseColors( baseTheme ).get( "accent" ) );
        }
        palette.put( base, candidate );
        if ( ratio( BrandTokens.of( tried, map ).derive( theme ), a, b ) >= min ) {
          return candidate;
        }
      }
    }
    return null;
  }

  /** All problems as one list, for tests. */
  public static List<BrandProblem> all( JsonNode brand, JsonNode tokenMap ) {
    List<BrandProblem> e = new ArrayList<>();
    List<BrandProblem> w = new ArrayList<>();
    check( brand, tokenMap, e, w );
    e.addAll( w );
    return e;
  }
}
