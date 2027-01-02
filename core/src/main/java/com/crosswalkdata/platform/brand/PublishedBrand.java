/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.brand;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.regex.Pattern;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * The published brand, read-only, for server-side code in plugins (CWBA-1509), such as the Dashboards PDF. Call
 * {@link #current()}; it never throws. Without a brand, or when the brand can't be read, it is Helix's own
 * ({@link #isDefault()} true).
 * <p>
 * The brand lives in the extensions module ({@code com.crosswalkdata.helix.brand.BrandPublished}), found with
 * {@link ServiceLoader} as {@link com.crosswalkdata.platform.email.EmailBrand} is. Only public fields of the brand are
 * here; every value is checked again on the way in (colours {@code #rrggbb}, logos PNG or JPEG by their bytes).
 */
public final class PublishedBrand {

  private static final Log log = LogFactory.getLog( PublishedBrand.class );

  public static final String HELIX = "Helix";

  /** The colour keys of {@link #colors()}: the light theme's tokens. */
  public static final List<String> COLOR_KEYS = List.of( "accent", "bg", "surface", "fg", "fgMuted", "border" );

  /** Helix's own light colours (the console's tokens). */
  public static final Map<String, String> HELIX_COLORS = colors( "#3451d1", "#f7f8fc", "#ffffff", "#1a1d3a", "#5b6079",
    "#e1e4ef" );

  /** The fonts a brand may name (the brand pack's fixed list). */
  public static final List<String> FONTS = List.of( "system-ui", "Arial", "Helvetica", "Verdana", "Georgia",
    "Times New Roman" );

  private static final Pattern HEX = Pattern.compile( "#[0-9a-f]{6}" );
  private static final int MAX_LOGO = 2 * 1024 * 1024;

  /** Gives the published brand; may return null or throw (then Helix's own is used). */
  public interface Provider {
    PublishedBrand published();
  }

  /** A logo: PNG or JPEG bytes and their media type. */
  public static final class Logo {
    private final byte[] bytes;
    private final String mediaType;

    private Logo( byte[] bytes, String mediaType ) {
      this.bytes = bytes;
      this.mediaType = mediaType;
    }

    /** A copy of the bytes. */
    public byte[] bytes() {
      return bytes.clone();
    }

    /** image/png or image/jpeg. */
    public String mediaType() {
      return mediaType;
    }

    /** The logo, or null when the bytes are not PNG or JPEG (SVG included: ask for the drawn PNG). */
    public static Logo of( byte[] bytes ) {
      if ( bytes == null || bytes.length == 0 || bytes.length > MAX_LOGO ) {
        return null;
      }
      String type = mediaTypeOf( bytes );
      return type == null ? null : new Logo( bytes.clone(), type );
    }

    static String mediaTypeOf( byte[] b ) {
      if ( b.length >= 8 && ( b[ 0 ] & 0xff ) == 0x89 && b[ 1 ] == 'P' && b[ 2 ] == 'N' && b[ 3 ] == 'G'
        && b[ 4 ] == 0x0d && b[ 5 ] == 0x0a && b[ 6 ] == 0x1a && b[ 7 ] == 0x0a ) {
        return "image/png";
      }
      if ( b.length >= 3 && ( b[ 0 ] & 0xff ) == 0xff && ( b[ 1 ] & 0xff ) == 0xd8 && ( b[ 2 ] & 0xff ) == 0xff ) {
        return "image/jpeg";
      }
      return null;
    }
  }

  private static final PublishedBrand HELIX_BRAND = new PublishedBrand( true, HELIX, HELIX, HELIX_COLORS, List.of(),
    null, null, null, HELIX, null );

  private static volatile Provider provider;
  private static volatile boolean loaded;

  private final boolean isDefault;
  private final String name;
  private final String shortName;
  private final Map<String, String> colors;
  private final List<String> chart;
  private final String font;
  private final Logo wordmark;
  private final Logo mark;
  private final String pdfCreator;
  private final Logo companyLogo;

  private PublishedBrand( boolean isDefault, String name, String shortName, Map<String, String> colors,
                          List<String> chart, String font, Logo wordmark, Logo mark, String pdfCreator,
                          Logo companyLogo ) {
    this.isDefault = isDefault;
    this.name = name;
    this.shortName = shortName;
    this.colors = colors;
    this.chart = chart;
    this.font = font;
    this.wordmark = wordmark;
    this.mark = mark;
    this.pdfCreator = pdfCreator;
    this.companyLogo = companyLogo;
  }

  /**
   * A brand from its parts, for the provider. Every value is checked: a text that is blank gives Helix's, a colour
   * that is not {@code #rrggbb} gives Helix's, chart colours that are not are left out, a font not on the fixed list
   * gives null, logos must be PNG or JPEG ({@link Logo#of}).
   */
  public static PublishedBrand of( String name, String shortName, Map<String, String> colors, List<String> chart,
                                   String font, Logo wordmark, Logo mark ) {
    return of( name, shortName, colors, chart, font, wordmark, mark, null, null );
  }

  /**
   * As {@link #of(String, String, Map, List, String, Logo, Logo)}, with the reports' fields (CWBA-1493): the PDF
   * Creator (blank gives the name) and the company logo (null gives the word mark).
   */
  public static PublishedBrand of( String name, String shortName, Map<String, String> colors, List<String> chart,
                                   String font, Logo wordmark, Logo mark, String pdfCreator, Logo companyLogo ) {
    String n = line( name );
    String s = line( shortName );
    Map<String, String> c = new LinkedHashMap<>();
    for ( String k : COLOR_KEYS ) {
      String v = colors == null ? null : lower( colors.get( k ) );
      c.put( k, v != null && HEX.matcher( v ).matches() ? v : HELIX_COLORS.get( k ) );
    }
    List<String> series = chart == null ? List.of()
      : chart.stream().map( PublishedBrand::lower ).filter( v -> v != null && HEX.matcher( v ).matches() ).limit( 12 )
        .toList();
    String creator = line( pdfCreator );
    return new PublishedBrand( false, n != null ? n : HELIX, s != null ? s : n != null ? n : HELIX,
      Collections.unmodifiableMap( c ), series, font != null && FONTS.contains( font ) ? font : null, wordmark,
      mark, creator != null ? creator : n != null ? n : HELIX, companyLogo != null ? companyLogo : wordmark );
  }

  /** Helix's own brand. */
  public static PublishedBrand helix() {
    return HELIX_BRAND;
  }

  /** The published brand; Helix's own when there is none or it can't be read. Never throws, never null. */
  public static PublishedBrand current() {
    Provider p = provider();
    if ( p == null ) {
      return HELIX_BRAND;
    }
    try {
      PublishedBrand b = p.published();
      return b == null ? HELIX_BRAND : b;
    } catch ( RuntimeException | LinkageError e ) {
      log.warn( "The published brand can't be read, so Helix's own is used: " + e );
      return HELIX_BRAND;
    }
  }

  /** For tests, and for a server that registers the brand itself; null goes back to the {@link ServiceLoader} one. */
  public static void setProvider( Provider p ) {
    provider = p;
    loaded = p != null;
  }

  static Provider provider() {
    if ( !loaded ) {
      synchronized ( PublishedBrand.class ) {
        if ( !loaded ) {
          try {
            Iterator<Provider> it = ServiceLoader.load( Provider.class, PublishedBrand.class.getClassLoader() )
              .iterator();
            provider = it.hasNext() ? it.next() : null;
          } catch ( RuntimeException | LinkageError e ) {
            log.warn( "The brand can't be loaded, so Helix's own is used: " + e );
            provider = null;
          }
          loaded = true;
        }
      }
    }
    return provider;
  }

  private static Map<String, String> colors( String... v ) {
    Map<String, String> m = new LinkedHashMap<>();
    for ( int i = 0; i < COLOR_KEYS.size(); i++ ) {
      m.put( COLOR_KEYS.get( i ), v[ i ] );
    }
    return Collections.unmodifiableMap( m );
  }

  private static String lower( String v ) {
    return v == null ? null : v.trim().toLowerCase( java.util.Locale.ROOT );
  }

  private static String line( String v ) {
    if ( v == null ) {
      return null;
    }
    String s = v.replaceAll( "\\p{Cntrl}", " " ).replaceAll( "\\s+", " " ).trim();
    return s.isEmpty() ? null : s;
  }

  // ------------------------------------------------------------------ the brand

  /** True for Helix's own brand (none published, or it can't be read). */
  public boolean isDefault() {
    return isDefault;
  }

  /** The product's name ("Helix" by default). Plain text: escape it for HTML. */
  public String name() {
    return name;
  }

  /** The short name (the name when none). */
  public String shortName() {
    return shortName;
  }

  /** The light theme's colours by {@link #COLOR_KEYS}, each {@code #rrggbb}; Helix's where the brand sets none. */
  public Map<String, String> colors() {
    return colors;
  }

  /** One colour of {@link #colors()}. */
  public String color( String key ) {
    return colors.get( key );
  }

  /** The chart series ({@code #rrggbb}, at most 12); empty when the brand sets none (use your own). */
  public List<String> chart() {
    return chart;
  }

  /** The font from the fixed list ({@link #FONTS}); null for the product's own font. */
  public String font() {
    return font;
  }

  /** The word mark for light backgrounds, PNG or JPEG; null when none (use your own). */
  public Logo wordmark() {
    return wordmark;
  }

  /** The square mark, PNG or JPEG; null when none (use your own). */
  public Logo mark() {
    return mark;
  }

  /** For reports (CWBA-1493): the PDF Creator, the pack's {@code reports.pdfCreator} or else the name. Plain text. */
  public String pdfCreator() {
    return pdfCreator;
  }

  /**
   * For reports (CWBA-1493): the "Company logo", PNG or JPEG: the logo the pack's {@code reports.companyLogo} names
   * ({@code pdf} by default; an SVG logo gives its PNG drawing), else the light word mark; null when none.
   */
  public Logo companyLogo() {
    return companyLogo;
  }
}
