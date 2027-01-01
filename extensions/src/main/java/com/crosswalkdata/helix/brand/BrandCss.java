/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.function.Function;

/**
 * brand.css (CWBA-1480): the pack's tokens with the same selectors as the console's theme.css, so loading it after the
 * bundle overrides the Helix values and the per-user light/dark/system choice keeps working. A theme the pack leaves
 * alone is not written; the Helix default is a comment only. Every value comes from {@link BrandTokens} or the schema's
 * checked fields (colours #rrggbb, font names from a fixed list), never from free text.
 */
public final class BrandCss {

  static final Map<String, String> FONT_STACKS = Map.of(
    "system-ui", "system-ui, sans-serif",
    "Arial", "Arial, Helvetica, sans-serif",
    "Helvetica", "Helvetica, Arial, sans-serif",
    "Verdana", "Verdana, Geneva, sans-serif",
    "Georgia", "Georgia, \"Times New Roman\", serif",
    "Times New Roman", "\"Times New Roman\", Times, serif" );

  private BrandCss() {
  }

  /**
   * @param brand    brand.json (already checked against the schema)
   * @param tokenMap token-map-v1.json
   * @param label    the first comment line, e.g. "Helix brand acme revision 3 (a1b2...)"; only [A-Za-z0-9 ().-] kept
   * @param fileUrl  the served URL of a pack file (for uploaded fonts)
   */
  public static String render( JsonNode brand, JsonNode tokenMap, String label, Function<String, String> fileUrl ) {
    StringBuilder css = new StringBuilder();
    css.append( "/* " ).append( label.replaceAll( "[^A-Za-z0-9 ().-]", "" ) ).append( " */\n" );
    BrandTokens t = BrandTokens.of( brand, tokenMap );
    JsonNode chart = brand.path( "colors" ).path( "chart" );
    String font = fontStack( brand.path( "fonts" ).path( "sans" ) );
    StringBuilder root = new StringBuilder();
    if ( t.changes( "light" ) ) {
      declarations( root, t.derive( "light" ), "  " );
    }
    for ( int i = 0; i < chart.size(); i++ ) {
      String c = chart.get( i ).asText().toLowerCase( java.util.Locale.ROOT );
      BrandTokens.rgb( c ); // refuses anything but #rrggbb
      root.append( "  --hx-chart-" ).append( i + 1 ).append( ": " ).append( c ).append( ";\n" );
    }
    if ( font != null ) {
      root.append( "  --hx-font-sans: " ).append( font ).append( ";\n" );
      root.append( "  --font-sans: " ).append( font ).append( ";\n" );
    }
    JsonNode sans = brand.path( "fonts" ).path( "sans" );
    if ( sans.isObject() ) {
      for ( JsonNode f : sans.path( "files" ) ) {
        css.append( "\n@font-face {\n  font-family: \"" ).append( family( sans ) ).append( "\";\n  src: url(\"" )
          .append( fileUrl.apply( f.asText() ) ).append( "\") format(\"woff2\");\n  font-display: swap;\n}\n" );
      }
    }
    if ( root.length() > 0 ) {
      css.append( "\n:root {\n" ).append( root ).append( "}\n" );
    }
    if ( t.changes( "dark" ) ) {
      Map<String, String> dark = t.derive( "dark" );
      StringBuilder d = new StringBuilder();
      declarations( d, dark, "    " );
      css.append( "\n@media (prefers-color-scheme: dark) {\n  :root:not([data-theme=\"light\"]) {\n" ).append( d )
        .append( "  }\n}\n" );
      StringBuilder a = new StringBuilder();
      declarations( a, dark, "  " );
      css.append( "\n:root[data-theme=\"dark\"] {\n" ).append( a ).append( "}\n" );
    }
    return css.toString();
  }

  private static void declarations( StringBuilder out, Map<String, String> tokens, String indent ) {
    for ( Map.Entry<String, String> e : tokens.entrySet() ) {
      out.append( indent ).append( e.getKey() ).append( ": " ).append( e.getValue() ).append( ";\n" );
    }
  }

  /** The font-family value, or null for the Helix font. */
  static String fontStack( JsonNode sans ) {
    if ( sans.isTextual() ) {
      return FONT_STACKS.get( sans.asText() );
    }
    if ( sans.isObject() ) {
      return "\"" + family( sans ) + "\", system-ui, sans-serif";
    }
    return null;
  }

  private static String family( JsonNode sans ) {
    // the schema allows letters, digits, spaces and hyphens only; keep it that way here too
    return sans.path( "family" ).asText().replaceAll( "[^A-Za-z0-9 -]", "" );
  }
}
