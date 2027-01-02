/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;

import jakarta.servlet.Filter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Pins S7: which filters each URL pattern of the real {@code filterChainProxy} bean runs, and in what order.
 */
public class FilterChainSelectionPinTest {

  private static GenericApplicationContext ctx;
  private static FilterChainProxy proxy;

  @BeforeClass
  public static void load() {
    ctx = SecurityChainTestContext.load();
    proxy = ctx.getBean( "filterChainProxy", FilterChainProxy.class );
  }

  @AfterClass
  public static void close() {
    ctx.close();
  }

  private static List<String> names( String url ) {
    List<Filter> filters = proxy.getFilters( url );
    assertTrue( "no chain matches " + url, filters != null );
    List<String> result = new ArrayList<>();
    for ( Filter filter : filters ) {
      String found = null;
      for ( String beanName : ctx.getBeanNamesForType( Filter.class ) ) {
        if ( ctx.getBean( beanName ) == filter ) {
          found = beanName;
          break;
        }
      }
      assertTrue( "filter not a bean: " + filter, found != null );
      result.add( found );
    }
    return result;
  }

  private static List<String> list( String... names ) {
    return Arrays.asList( names );
  }

  @Test
  public void chainsAreDeclaredInThisOrder() {
    List<SecurityFilterChain> chains = proxy.getFilterChains();
    assertEquals( 7, chains.size() );
  }

  @Test
  public void csrfTokenEndpointOnlyRunsCsrfAndCors() {
    assertEquals( list( "csrfGateFilter", "corsFilter" ), names( "/api/csrf/token" ) );
  }

  @Test
  public void webservicesChain() {
    List<String> expected = list(
      "csrfGateFilter", "corsFilter", "securityContextHolderAwareRequestFilterForWS",
      "httpSessionPentahoSessionContextIntegrationFilter", "httpSessionContextIntegrationFilter",
      "authenticationExtensionFilter", "basicProcessingFilter", "anonymousProcessingFilter", "sessionMgmtFilter", "mdcFilter",
      "exceptionTranslationFilterForWS", "filterInvocationInterceptorForWS" );
    assertEquals( expected, names( "/webservices/userrolelistservice" ) );
  }

  @Test
  public void apiReposChainEndsWithPreFlightAndUsesLoginEntryPoint() {
    List<String> expected = list(
      "csrfGateFilter", "corsFilter", "securityContextHolderAwareRequestFilterForWS",
      "httpSessionPentahoSessionContextIntegrationFilter", "httpSessionContextIntegrationFilter",
      "authenticationExtensionFilter", "basicProcessingFilter", "requestParameterProcessingFilter", "anonymousProcessingFilter",
      "sessionMgmtFilter", "mdcFilter", "exceptionTranslationFilter", "filterInvocationInterceptorForWS",
      "preFlightFilter" );
    assertEquals( expected, names( "/api/repos/:public/file.prpt/generatedContent" ) );
  }

  @Test
  public void apiChain() {
    List<String> expected = list(
      "csrfGateFilter", "corsFilter", "securityContextHolderAwareRequestFilterForWS",
      "httpSessionPentahoSessionContextIntegrationFilter", "httpSessionContextIntegrationFilter",
      "authenticationExtensionFilter", "basicProcessingFilter", "requestParameterProcessingFilter", "anonymousProcessingFilter",
      "sessionMgmtFilter", "mdcFilter", "exceptionTranslationFilterForWS", "filterInvocationInterceptorForWS" );
    assertEquals( expected, names( "/api/mantle/settings" ) );
  }

  @Test
  public void reportingJobsChainHasPreFlight() {
    List<String> expected = list(
      "csrfGateFilter", "corsFilter", "securityContextHolderAwareRequestFilterForWS",
      "httpSessionPentahoSessionContextIntegrationFilter", "httpSessionContextIntegrationFilter",
      "authenticationExtensionFilter", "basicProcessingFilter", "requestParameterProcessingFilter", "anonymousProcessingFilter",
      "sessionMgmtFilter", "mdcFilter", "exceptionTranslationFilterForWS", "filterInvocationInterceptorForWS",
      "preFlightFilter" );
    assertEquals( expected, names( "/plugin/reporting/api/jobs/1/status" ) );
  }

  @Test
  public void pluginChain() {
    List<String> expected = list(
      "csrfGateFilter", "corsFilter", "securityContextHolderAwareRequestFilterForWS",
      "httpSessionPentahoSessionContextIntegrationFilter", "httpSessionContextIntegrationFilter",
      "authenticationExtensionFilter", "basicProcessingFilter", "requestParameterProcessingFilter", "anonymousProcessingFilter",
      "sessionMgmtFilter", "mdcFilter", "exceptionTranslationFilterForWS", "filterInvocationInterceptorForWS" );
    assertEquals( expected, names( "/plugin/data-access/api/datasource" ) );
  }

  @Test
  public void catchAllChainHasFormLoginAndLogout() {
    List<String> expected = list(
      "csrfGateFilter", "corsFilter", "securityContextHolderAwareRequestFilter",
      "httpSessionPentahoSessionContextIntegrationFilter", "httpSessionContextIntegrationFilter",
      "httpSessionReuseDetectionFilter", "authenticationExtensionFilter", "logoutFilter", "authenticationProcessingFilter",
      "basicProcessingFilter", "requestParameterProcessingFilter", "anonymousProcessingFilter",
      "sessionMgmtFilter", "mdcFilter", "exceptionTranslationFilter", "filterInvocationInterceptor" );
    assertEquals( expected, names( "/Home" ) );
    assertEquals( expected, names( "/j_spring_security_check" ) );
    assertEquals( expected, names( "/Logout" ) );
  }

  @Test
  public void filterBeansAreTheExpectedTypes() {
    assertSame( PentahoBasicProcessingFilter.class, ctx.getBean( "basicProcessingFilter" ).getClass() );
    assertSame( RequestParameterAuthenticationFilter.class,
      ctx.getBean( "requestParameterProcessingFilter" ).getClass() );
    assertSame( PreventBruteForceUsernamePasswordAuthenticationFilter.class,
      ctx.getBean( "authenticationProcessingFilter" ).getClass() );
    assertEquals( "org.springframework.security.web.context.SecurityContextPersistenceFilter",
      ctx.getBean( "httpSessionContextIntegrationFilter" ).getClass().getName() );
    assertEquals( "org.springframework.security.web.access.intercept.FilterSecurityInterceptor",
      ctx.getBean( "filterInvocationInterceptor" ).getClass().getName() );
  }
}
