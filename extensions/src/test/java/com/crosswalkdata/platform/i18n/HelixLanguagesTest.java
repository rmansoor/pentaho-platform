/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.i18n;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-1457: one language list, and the order in which the sign-in page and a new session pick a language. */
public class HelixLanguagesTest {

  private static final Locale FR = Locale.forLanguageTag( "fr-FR" );
  private static final Locale JA = Locale.forLanguageTag( "ja-JP" );
  private static final Locale DE = Locale.GERMANY;

  @Test
  public void theListIsTheConsolesFileEnglishFirst() throws Exception {
    // the console's file, as the build copies it into the jar
    List<?> console = new ObjectMapper().readValue(
      Files.readAllBytes( Path.of( "../helix-console/src/i18n/languages.json" ) ), List.class );
    assertEquals( console.size(), HelixLanguages.list().size() );
    for ( int i = 0; i < console.size(); i++ ) {
      Map<?, ?> c = (Map<?, ?>) console.get( i );
      HelixLanguages.Language l = HelixLanguages.list().get( i );
      assertEquals( c.get( "code" ), l.code() );
      assertEquals( c.get( "name" ), l.name() );
      assertEquals( c.get( "locale" ), l.locale() );
      assertEquals( c.get( "preview" ), l.preview() );
    }
    assertEquals( "en", HelixLanguages.list().get( 0 ).code() );
  }

  @Test
  public void matchesRegionsAndChineseScriptsAsTheConsoleDoes() {
    assertEquals( "de", HelixLanguages.languageOf( "de_CH" ) );
    assertEquals( "fr", HelixLanguages.languageOf( "fr-CA" ) );
    assertEquals( "es", HelixLanguages.languageOf( "ES" ) );
    assertEquals( "zh-CN", HelixLanguages.languageOf( "zh_CN" ) );
    assertEquals( "zh-CN", HelixLanguages.languageOf( "zh-Hans-SG" ) );
    assertNull( HelixLanguages.languageOf( "xx_YY" ) );
    assertNull( HelixLanguages.languageOf( "" ) );
    assertNull( HelixLanguages.languageOf( (String) null ) );
    // Traditional Chinese is never shown Simplified: zh-TW when it is listed, else nothing
    String traditional = HelixLanguages.list().stream().anyMatch( l -> l.code().equals( "zh-TW" ) ) ? "zh-TW" : null;
    assertEquals( traditional, HelixLanguages.languageOf( "zh_TW" ) );
    assertEquals( traditional, HelixLanguages.languageOf( Locale.forLanguageTag( "zh-Hant-HK" ) ) );
  }

  @Test
  public void signInPageUsesTheSwitchThenThisBrowsersChoiceThenTheBrowsersFirstListedLanguage() {
    assertEquals( "fr", HelixLanguages.signInLanguage( null, null, List.of( FR, Locale.ENGLISH ) ) );
    // an unlisted first language is skipped
    assertEquals( "de", HelixLanguages.signInLanguage( null, null, List.of( Locale.forLanguageTag( "xx" ), DE ) ) );
    assertEquals( "es", HelixLanguages.signInLanguage( null, "es", List.of( FR ) ) );
    assertEquals( "zh-CN", HelixLanguages.signInLanguage( "zh-CN", "es", List.of( FR ) ) );
    // anything not listed is ignored, down to English
    assertEquals( "fr", HelixLanguages.signInLanguage( "<script>", "xx", List.of( FR ) ) );
    assertEquals( "en", HelixLanguages.signInLanguage( null, null, List.of( Locale.forLanguageTag( "xx" ) ) ) );
    assertEquals( "en", HelixLanguages.signInLanguage( null, null, List.of() ) );
  }

  @Test
  public void aNewSessionStartsInTheSavedLanguageOnAnyBrowser() {
    assertEquals( "de", HelixLanguages.startLocale( "de", "fr", List.of( FR ), FR ) );
    assertEquals( "zh_CN", HelixLanguages.startLocale( "zh_CN", null, List.of( FR ), FR ) );
    assertEquals( "de_DE", HelixLanguages.startLocale( "de-DE", null, List.of( FR ), FR ) );
  }

  @Test
  public void withNothingSavedTheSignInChoiceThenTheBrowsersFirstListedLanguage() {
    assertEquals( "es", HelixLanguages.startLocale( null, "es", List.of( FR ), FR ) );
    assertEquals( "fr_FR", HelixLanguages.startLocale( "", null, List.of( JA, FR ), JA ) );
    // a saved language that is not listed (an old PUC choice) counts as none
    assertEquals( "fr_FR", HelixLanguages.startLocale( "xx", null, List.of( FR ), FR ) );
    // nothing listed: the request's locale as it is, for its number formats
    assertEquals( "ja_JP", HelixLanguages.startLocale( null, null, List.of( JA ), JA ) );
    assertEquals( "en", HelixLanguages.startLocale( null, null, List.of(), null ) );
  }

  @Test
  public void remembersOnlyAListedLanguageForTheContextPath() {
    HttpServletRequest request = mock( HttpServletRequest.class );
    HttpServletResponse response = mock( HttpServletResponse.class );
    when( request.getContextPath() ).thenReturn( "/pentaho" );
    when( request.isSecure() ).thenReturn( true );
    HelixLanguages.remember( request, response, "zh_CN" );
    ArgumentCaptor<Cookie> cookie = ArgumentCaptor.forClass( Cookie.class );
    verify( response ).addCookie( cookie.capture() );
    assertEquals( HelixLanguages.COOKIE, cookie.getValue().getName() );
    assertEquals( "zh-CN", cookie.getValue().getValue() );
    assertEquals( "/pentaho", cookie.getValue().getPath() );
    assertTrue( cookie.getValue().isHttpOnly() );
    assertTrue( cookie.getValue().getSecure() );
    assertEquals( "Lax", cookie.getValue().getAttribute( "SameSite" ) );

    HttpServletResponse none = mock( HttpServletResponse.class );
    HelixLanguages.remember( request, none, "xx" );
    when( request.getCookies() ).thenReturn( new Cookie[] { new Cookie( HelixLanguages.COOKIE, "de" ) } );
    HelixLanguages.remember( request, none, "de_DE" );
    verify( none, never() ).addCookie( any() );
    assertFalse( "de".equals( HelixLanguages.cookie( null ) ) );
    assertEquals( "de", HelixLanguages.cookie( request ) );
  }
}
