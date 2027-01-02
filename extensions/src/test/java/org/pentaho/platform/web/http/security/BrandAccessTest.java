/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import jakarta.servlet.Filter;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;

/**
 * CWBA-1483: the published brand, its style sheet and its files are open before sign-in (the sign-in page shows them);
 * nothing else under /api/helix/brand is. Only GET, exact case, a file only by its hash.
 * <p>
 * helix-10.1: the web-service chain's {@code filterInvocationInterceptorForWS} is still a FilterSecurityInterceptor,
 * so the requests go through the real chain of {@link SecurityChainTestContext}.
 */
public class BrandAccessTest {

  private static GenericApplicationContext ctx;
  private boolean signedIn;

  @BeforeClass
  public static void load() {
    ctx = SecurityChainTestContext.load();
  }

  @AfterClass
  public static void close() {
    ctx.close();
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private boolean allowed( String method, String path, String query ) {
    FilterChainProxy proxy = new FilterChainProxy( new DefaultSecurityFilterChain( AnyRequestMatcher.INSTANCE,
      ctx.getBean( "anonymousProcessingFilter", Filter.class ),
      ctx.getBean( "exceptionTranslationFilterForWS", Filter.class ),
      ctx.getBean( "filterInvocationInterceptorForWS", Filter.class ) ) );
    SecurityContextHolder.clearContext();
    if ( signedIn ) {
      SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken( "somebody", "", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );
    }
    MockHttpServletRequest request = new MockHttpServletRequest( method, "/pentaho/api" + path );
    request.setServletPath( "/api" );
    request.setPathInfo( path );
    request.setQueryString( query );
    MockFilterChain terminal = new MockFilterChain();
    try {
      proxy.doFilter( request, new MockHttpServletResponse(), terminal );
    } catch ( Exception e ) {
      throw new AssertionError( e );
    }
    return terminal.getRequest() != null;
  }

  @Test
  public void thePublicBrandIsOpenSignedOut() throws Exception {
    assertTrue( allowed( "GET", "/helix/brand", null ) );
    assertTrue( allowed( "GET", "/helix/brand.css", null ) );
    assertTrue( allowed( "GET", "/helix/brand.css", "v=a1b2c3d4e5f60718" ) );
    assertTrue( allowed( "GET", "/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.png", null ) );
    assertTrue( "SVG logos (CWBA-1494)", allowed( "GET", "/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.svg",
      null ) );
    assertTrue( allowed( "GET", "/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.woff2", null ) );
  }

  @Test
  public void everythingElseNeedsASignIn() throws Exception {
    String[] paths = { "/helix/brand/status", "/helix/brand/draft", "/helix/brand/draft/brand.css",
      "/helix/brand/draft/files/logos/mark.png", "/helix/brand/revisions", "/helix/brand/export", "/helix/brand/nav",
      "/helix/brand/assets/../draft", "/helix/brand/assets/x.png", "/helix/brand/assets/0D4C7A9B1E2F30415263748596A7B8C9.png",
      "/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.gif", "/helix/BRAND", "/helix/brand.css/x",
      "/helix/brandx", "/helix/bootstrap" };
    for ( String path : paths ) {
      assertFalse( path, allowed( "GET", path, null ) );
    }
    for ( String method : new String[] { "POST", "PUT", "DELETE" } ) {
      assertFalse( method, allowed( method, "/helix/brand", null ) );
      assertFalse( method, allowed( method, "/helix/brand/publish", null ) );
      assertFalse( method, allowed( method, "/helix/brand/import", null ) );
    }
  }

  @Test
  public void signedInReachesTheResourceWhichChecksManageBranding() throws Exception {
    signedIn = true;
    assertTrue( allowed( "GET", "/helix/brand/draft", null ) );
    assertTrue( allowed( "POST", "/helix/brand/publish", null ) );
  }
}
