/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Works out the console's {@code --hx-*} design tokens from a brand pack's base colours with the rules of
 * token-map-v1.json (CWBA-1479). A theme the pack sets no colours for keeps the exact Helix values; missing base colours
 * come from the map's defaults; dark without colours is worked out from light.
 *
 * <p>Rules are a tiny expression language: a base colour name ({@code accent}), {@code light.<base>}, {@code #rrggbb},
 * {@code mix(a, b, t)}, {@code ink(a)} and {@code alpha(a, t)}. Colours in and out are lower-case {@code #rrggbb};
 * {@code alpha} gives {@code rgb(r g b / t)}.
 */
public final class BrandTokens {

  public static final List<String> BASE = List.of( "accent", "rail", "bg", "surface", "fg", "border", "highlight" );
  static final int[] WHITE = { 255, 255, 255 };
  static final int[] INK_DARK = { 0x11, 0x11, 0x11 };

  private final JsonNode map;
  private final Map<String, String> light;
  private final Map<String, String> dark;
  private final boolean lightSet;
  private final boolean darkSet;

  private BrandTokens( JsonNode map, Map<String, String> light, Map<String, String> dark, boolean lightSet,
                       boolean darkSet ) {
    this.map = map;
    this.light = light;
    this.dark = dark;
    this.lightSet = lightSet;
    this.darkSet = darkSet;
  }

  /** The base colours of {@code brand} (a brand.json) after defaults, ready to derive from. */
  public static BrandTokens of( JsonNode brand, JsonNode tokenMap ) {
    JsonNode colors = brand.path( "colors" );
    boolean lightSet = colors.path( "light" ).isObject() && colors.path( "light" ).size() > 0;
    boolean darkSet = colors.path( "dark" ).isObject() && colors.path( "dark" ).size() > 0;
    Map<String, String> light = base( tokenMap.path( "defaults" ).path( "light" ), colors.path( "light" ) );
    Map<String, String> dark = base( tokenMap.path( "defaults" ).path( "dark" ), colors.path( "dark" ) );
    BrandTokens t = new BrandTokens( tokenMap, light, dark, lightSet, darkSet );
    if ( lightSet && !darkSet ) {
      Iterator<Map.Entry<String, JsonNode>> it = tokenMap.path( "darkFromLight" ).fields();
      while ( it.hasNext() ) {
        Map.Entry<String, JsonNode> e = it.next();
        dark.put( e.getKey(), hex( t.eval( e.getValue().asText(), light ) ) );
      }
    }
    return t;
  }

  private static Map<String, String> base( JsonNode defaults, JsonNode given ) {
    Map<String, String> out = new LinkedHashMap<>();
    for ( String b : BASE ) {
      String v = given.path( b ).asText( "" );
      out.put( b, ( v.isEmpty() ? defaults.path( b ).asText() : v ).toLowerCase( Locale.ROOT ) );
    }
    return out;
  }

  /** The base colours of a theme after defaults (and darkFromLight). */
  public Map<String, String> baseColors( String theme ) {
    return new LinkedHashMap<>( "dark".equals( theme ) ? dark : light );
  }

  /** True when the pack changes this theme's colours (otherwise {@link #derive} gives the Helix values). */
  public boolean changes( String theme ) {
    return lightSet || ( "dark".equals( theme ) && darkSet );
  }

  /** Every derived token of a theme ("light" or "dark"), in the map's order. */
  public Map<String, String> derive( String theme ) {
    Map<String, String> out = new LinkedHashMap<>();
    if ( !changes( theme ) ) {
      map.path( "helix" ).path( theme ).fields().forEachRemaining( e -> out.put( e.getKey(), e.getValue().asText() ) );
      return out;
    }
    Map<String, String> base = "dark".equals( theme ) ? dark : light;
    Iterator<Map.Entry<String, JsonNode>> it = map.path( "derived" ).fields();
    while ( it.hasNext() ) {
      Map.Entry<String, JsonNode> e = it.next();
      String rule = e.getValue().path( theme ).asText();
      Value v = evalValue( rule.trim(), base );
      out.put( e.getKey(), v.alpha == null ? hex( v.rgb )
        : "rgb(" + v.rgb[ 0 ] + " " + v.rgb[ 1 ] + " " + v.rgb[ 2 ] + " / " + v.alpha + ")" );
    }
    return out;
  }

  private static final class Value {
    final int[] rgb;
    final String alpha;

    Value( int[] rgb, String alpha ) {
      this.rgb = rgb;
      this.alpha = alpha;
    }
  }

  int[] eval( String rule, Map<String, String> base ) {
    return evalValue( rule.trim(), base ).rgb;
  }

  private Value evalValue( String e, Map<String, String> base ) {
    int open = e.indexOf( '(' );
    if ( open > 0 && e.endsWith( ")" ) ) {
      String fn = e.substring( 0, open );
      List<String> args = args( e.substring( open + 1, e.length() - 1 ) );
      switch ( fn ) {
        case "mix": {
          need( e, args, 3 );
          int[] a = eval( args.get( 0 ), base );
          int[] b = eval( args.get( 1 ), base );
          double t = Double.parseDouble( args.get( 2 ).trim() );
          int[] out = new int[ 3 ];
          for ( int i = 0; i < 3; i++ ) {
            out[ i ] = (int) Math.floor( a[ i ] + ( b[ i ] - a[ i ] ) * t + 0.5 );
          }
          return new Value( out, null );
        }
        case "ink": {
          need( e, args, 1 );
          int[] a = eval( args.get( 0 ), base );
          return new Value( contrast( a, WHITE ) >= contrast( a, INK_DARK ) ? WHITE : INK_DARK, null );
        }
        case "alpha": {
          need( e, args, 2 );
          String t = args.get( 1 ).trim();
          Double.parseDouble( t );
          return new Value( eval( args.get( 0 ), base ), t );
        }
        default:
          throw new IllegalArgumentException( "Unknown function in token rule: " + e );
      }
    }
    if ( e.startsWith( "#" ) ) {
      return new Value( rgb( e ), null );
    }
    if ( e.startsWith( "light." ) ) {
      return new Value( rgb( lookup( light, e.substring( 6 ), e ) ), null );
    }
    return new Value( rgb( lookup( base, e, e ) ), null );
  }

  private static String lookup( Map<String, String> base, String name, String rule ) {
    String v = base.get( name );
    if ( v == null ) {
      throw new IllegalArgumentException( "Unknown base colour in token rule: " + rule );
    }
    return v;
  }

  private static void need( String e, List<String> args, int n ) {
    if ( args.size() != n ) {
      throw new IllegalArgumentException( "Wrong number of arguments in token rule: " + e );
    }
  }

  private static List<String> args( String s ) {
    List<String> out = new ArrayList<>();
    int depth = 0;
    StringBuilder cur = new StringBuilder();
    for ( char c : s.toCharArray() ) {
      if ( c == ',' && depth == 0 ) {
        out.add( cur.toString() );
        cur.setLength( 0 );
        continue;
      }
      if ( c == '(' ) {
        depth++;
      } else if ( c == ')' ) {
        depth--;
      }
      cur.append( c );
    }
    out.add( cur.toString() );
    return out;
  }

  /** {@code #rrggbb} to channels. */
  public static int[] rgb( String hex ) {
    if ( hex == null || !hex.matches( "#[0-9a-fA-F]{6}" ) ) {
      throw new IllegalArgumentException( "Not a #rrggbb colour: " + hex );
    }
    int v = Integer.parseInt( hex.substring( 1 ), 16 );
    return new int[] { ( v >> 16 ) & 0xff, ( v >> 8 ) & 0xff, v & 0xff };
  }

  public static String hex( int[] c ) {
    return String.format( Locale.ROOT, "#%02x%02x%02x", c[ 0 ], c[ 1 ], c[ 2 ] );
  }

  /** WCAG 2 relative luminance. */
  public static double luminance( int[] c ) {
    double[] l = new double[ 3 ];
    for ( int i = 0; i < 3; i++ ) {
      double v = c[ i ] / 255.0;
      l[ i ] = v <= 0.03928 ? v / 12.92 : Math.pow( ( v + 0.055 ) / 1.055, 2.4 );
    }
    return 0.2126 * l[ 0 ] + 0.7152 * l[ 1 ] + 0.0722 * l[ 2 ];
  }

  /** WCAG 2 contrast ratio, 1 to 21. */
  public static double contrast( int[] a, int[] b ) {
    double la = luminance( a );
    double lb = luminance( b );
    return ( Math.max( la, lb ) + 0.05 ) / ( Math.min( la, lb ) + 0.05 );
  }
}
