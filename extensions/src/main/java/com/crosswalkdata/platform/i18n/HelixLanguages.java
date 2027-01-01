/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.i18n;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Helix's languages (CWBA-1457), one list for the console, the Studio pages and the sign-in page.
 * <p>
 * The list is the console's {@code helix-console/src/i18n/languages.json}, which the extensions jar carries as
 * {@code com/crosswalkdata/platform/i18n/languages.json}. The matching rules are the console's {@code languageOf}:
 * a region that is listed first ({@code pt-BR}), then the language alone; Chinese by script (Taiwan, Hong Kong, Macau
 * and Hant go to {@code zh-TW}, the rest to {@code zh-CN}), so a Traditional Chinese reader never gets Simplified.
 * <p>
 * Which language a page uses:
 * <ul>
 *   <li>the sign-in page: the language picked with its switch ({@code ?lang=}, then kept in the {@value #COOKIE} cookie),
 *   else the browser's first listed language, else English ({@link #signInLanguage});</li>
 *   <li>after sign-in ({@code GET /api/system/locale}): the user's saved language, else the one picked on this
 *   browser's sign-in page, else the browser's first listed language ({@link #startLocale}).</li>
 * </ul>
 */
public final class HelixLanguages {

  /** This browser's language, as picked on the sign-in page or saved in the language dialog: a listed code. */
  public static final String COOKIE = "helix_lang";
  /** The sign-in page's language switch. */
  public static final String PARAM = "lang";
  static final String RESOURCE = "/com/crosswalkdata/platform/i18n/languages.json";
  private static final int COOKIE_AGE = 365 * 24 * 60 * 60;
  private static final Set<String> TRADITIONAL = Set.of( "tw", "hk", "mo", "hant" );

  /** One listed language: its code ("zh-CN"), its own name, its default number/date locale, and whether texts may be missing. */
  public record Language( String code, String name, String locale, boolean preview ) { }

  private static final List<Language> LANGUAGES = load();

  private HelixLanguages() { }

  private static List<Language> load() {
    try ( InputStream in = HelixLanguages.class.getResourceAsStream( RESOURCE ) ) {
      if ( in == null ) {
        throw new IllegalStateException( "Missing " + RESOURCE + ": the extensions jar is built without the console's list" );
      }
      List<Language> list = new ObjectMapper().configure( DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false )
        .readValue( in, new TypeReference<List<Language>>() { } );
      return Collections.unmodifiableList( list );
    } catch ( IOException e ) {
      throw new UncheckedIOException( e );
    }
  }

  /** The listed languages, English first. */
  public static List<Language> list() {
    return LANGUAGES;
  }

  private static String listed( String code ) {
    for ( Language l : LANGUAGES ) {
      if ( l.code().equalsIgnoreCase( code ) ) {
        return l.code();
      }
    }
    return null;
  }

  /** "de_DE" / "de-DE" / "de" / "zh-Hant-HK" to a listed language's code, or null. */
  public static String languageOf( String locale ) {
    if ( locale == null || locale.isBlank() ) {
      return null;
    }
    String[] parts = locale.trim().toLowerCase( Locale.ROOT ).split( "[-_#]" );
    String code = parts[ 0 ];
    if ( code.isEmpty() ) {
      return null;
    }
    if ( "zh".equals( code ) ) {
      for ( String p : parts ) {
        if ( TRADITIONAL.contains( p ) ) {
          return listed( "zh-tw" );
        }
      }
      return listed( "zh-cn" );
    }
    String regional = parts.length > 1 ? listed( code + "-" + parts[ 1 ] ) : null;
    return regional != null ? regional : listed( code );
  }

  /** A Java locale's language, with its script ("zh_TW_#Hant" and "zh-Hant" both count as Traditional). */
  static String languageOf( Locale locale ) {
    return locale == null ? null : languageOf( locale.toLanguageTag() );
  }

  /** The browser's first locale (Accept-Language, in its order) that is a listed language, or null. */
  public static Locale firstListed( List<Locale> browser ) {
    if ( browser != null ) {
      for ( Locale l : browser ) {
        if ( languageOf( l ) != null ) {
          return l;
        }
      }
    }
    return null;
  }

  /** The Java locale for a listed code ("zh-CN" to zh_CN). */
  public static Locale toLocale( String code ) {
    return Locale.forLanguageTag( code );
  }

  /**
   * The sign-in page's language: {@code picked} (the switch), else {@code cookie} (this browser's last choice), else
   * the browser's first listed language, else English. Always a listed code.
   */
  public static String signInLanguage( String picked, String cookie, List<Locale> browser ) {
    String lang = languageOf( picked );
    if ( lang == null ) {
      lang = languageOf( cookie );
    }
    if ( lang == null ) {
      lang = languageOf( firstListed( browser ) );
    }
    return lang != null ? lang : "en";
  }

  /**
   * What {@code GET /api/system/locale} answers when the session has no language of its own: the saved language
   * ({@code saved}, the user setting "user_selected_language") when it is listed; else this browser's sign-in choice;
   * else the browser's first listed locale (with its region: "fr_CA"); else {@code fallback} unchanged, so an unlisted
   * locale still gives its number formats. A saved language that is no longer listed counts as none.
   */
  public static String startLocale( String saved, String cookie, List<Locale> browser, Locale fallback ) {
    if ( languageOf( saved ) != null ) {
      return saved.trim().replace( '-', '_' );
    }
    String picked = languageOf( cookie );
    if ( picked != null ) {
      return picked.replace( '-', '_' );
    }
    Locale first = firstListed( browser );
    if ( first != null ) {
      return first.toString();
    }
    return fallback != null ? fallback.toString() : "en";
  }

  /** The {@value #COOKIE} cookie of the request, or null. */
  public static String cookie( HttpServletRequest request ) {
    Cookie[] cookies = request != null ? request.getCookies() : null;
    if ( cookies != null ) {
      for ( Cookie c : cookies ) {
        if ( COOKIE.equals( c.getName() ) ) {
          return c.getValue();
        }
      }
    }
    return null;
  }

  /** The request's Accept-Language locales, in the browser's order. */
  public static List<Locale> browserLocales( HttpServletRequest request ) {
    return request == null ? List.of() : Collections.list( request.getLocales() );
  }

  /**
   * Keeps {@code locale}'s listed language as this browser's language, for the sign-in page after sign-out. Only a
   * listed code is written, so the cookie never carries anything else. Nothing when it is already the same.
   */
  public static void remember( HttpServletRequest request, HttpServletResponse response, String locale ) {
    String code = languageOf( locale );
    if ( request == null || response == null || code == null || code.equals( cookie( request ) ) ) {
      return;
    }
    Cookie c = new Cookie( COOKIE, code );
    String path = request.getContextPath();
    c.setPath( path == null || path.isEmpty() ? "/" : path );
    c.setMaxAge( COOKIE_AGE );
    c.setHttpOnly( true );
    c.setSecure( request.isSecure() );
    c.setAttribute( "SameSite", "Lax" );
    response.addCookie( c );
  }
}
