/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.web.http.api.resources;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.platform.api.usersettings.IUserSettingService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.test.platform.engine.core.MicroPlatform;
import org.springframework.util.Assert;

import com.crosswalkdata.platform.i18n.HelixLanguages;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.usersettings.pojo.IUserSetting;
import org.pentaho.platform.util.messages.LocaleHelper;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SystemResourceTest {
  SystemResource systemResource;
  private static MicroPlatform platform;
  private static IUserSettingService settings = mock( IUserSettingService.class );

  @BeforeClass
  public static void initPlatform() throws Exception {
    platform = new MicroPlatform();
    platform.defineInstance( IUserSettingService.class, settings );
    platform.start();
  }

  @Before
  public void setup() {
    PentahoSessionHolder.setSession( null );
    systemResource = new SystemResource();
  }

  @After
  public void teardown() {
    systemResource = null;
    reset( settings );
    LocaleHelper.setThreadLocaleOverride( null );
    LocaleHelper.setThreadLocaleBase( null );
  }

  @AfterClass
  public static void shutdownPlatform() {
    platform.stop();
  }

  @Test
  public void testSetLocaleOverride() {
    Response resp = null;
    try {
      resp = systemResource.setLocaleOverride( "en_US" );
    } catch ( Exception e ) {

    }
    Assert.notNull( resp, "Response must not be null" );
  }

  /** A signed-in request whose browser asks for {@code browser}, in that order. */
  private HttpServletRequest browser( Locale... browser ) {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getLocales() ).thenReturn( Collections.enumeration( List.of( browser ) ) );
    when( request.getContextPath() ).thenReturn( "/pentaho" );
    systemResource.httpServletRequest = request;
    systemResource.httpServletResponse = mock( HttpServletResponse.class );
    LocaleHelper.setThreadLocaleBase( browser.length > 0 ? browser[ 0 ] : null );
    return request;
  }

  private void saved( String value ) {
    IUserSetting setting = mock( IUserSetting.class );
    when( setting.getSettingValue() ).thenReturn( value );
    when( settings.getUserSetting( eq( LocaleHelper.USER_LOCALE_SETTING ), isNull() ) ).thenReturn( setting );
  }

  @Test
  public void languagesAreTheOneList() {
    List<HelixLanguages.Language> languages = systemResource.getLanguages();
    assertEquals( HelixLanguages.list(), languages );
    assertEquals( "en", languages.get( 0 ).code() );
  }

  @Test
  public void aNewSessionUsesTheSavedLanguageOnAFrenchBrowser() {
    browser( Locale.FRANCE );
    saved( "de" );
    assertEquals( "de", systemResource.getLocale().getEntity() );
    // the rest of the request (and, through the session, the server-rendered pages) follow it
    assertEquals( Locale.GERMAN, LocaleHelper.getThreadLocaleOverride() );
    verify( systemResource.httpServletResponse ).addCookie( any( Cookie.class ) );
  }

  @Test
  public void withNothingSavedTheBrowsersFirstListedLanguage() {
    browser( Locale.forLanguageTag( "ja-JP" ), Locale.FRANCE );
    assertEquals( "fr_FR", systemResource.getLocale().getEntity() );
    verify( systemResource.httpServletResponse, never() ).addCookie( any( Cookie.class ) );
  }

  @Test
  public void withNothingSavedTheLanguagePickedOnThisBrowsersSignInPage() {
    HttpServletRequest request = browser( Locale.FRANCE );
    when( request.getCookies() ).thenReturn( new Cookie[] { new Cookie( HelixLanguages.COOKIE, "es" ) } );
    assertEquals( "es", systemResource.getLocale().getEntity() );
  }

  @Test
  public void theSessionsOwnLanguageStillWins() {
    browser( Locale.FRANCE );
    saved( "de" );
    LocaleHelper.setThreadLocaleOverride( Locale.SIMPLIFIED_CHINESE );
    assertEquals( "zh_CN", systemResource.getLocale().getEntity() );
  }
}
