/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.filters;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.File;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import com.crosswalkdata.platform.security.authorization.PermissionCheck;
import com.crosswalkdata.platform.security.authorization.RoleCheck;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * CWBA-1483: the published brand, its style sheet and its files are open before sign-in (the sign-in page shows them);
 * nothing else under /api/helix/brand is. Only GET, exact case, a file only by its hash.
 */
public class BrandAccessTest {

  private static final File SOLUTIONS = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );

  private GenericApplicationContext context;
  private AuthorizationFilter apiFilter;

  @Before
  public void setUp() {
    context = new GenericApplicationContext();
    new XmlBeanDefinitionReader( context ).loadBeanDefinitions( new FileSystemResource( new File( SOLUTIONS, "applicationContext-spring-security.xml" ) ) );
    RequestMatcher none = r -> false;
    context.registerBean( "roleVoter", RoleCheck.class, () -> new RoleCheck( "" ) );
    context.registerBean( "authorizationPolicyVoter", PermissionCheck.class, () -> new PermissionCheck( mock( IAuthorizationPolicy.class ), "VOTE_AUTHZ_POLICY_" ) );
    context.registerBean( "requireJsConfigRequestMatcher", RequestMatcher.class, () -> none );
    AuthenticationManager signedIn = a -> a;
    context.registerBean( "authenticationManager", AuthenticationManager.class, () -> signedIn );
    apiFilter = (AuthorizationFilter) context.getBeanFactory().getBean( "filterInvocationInterceptorForWS" );
    SecurityContextHolder.getContext().setAuthentication(
      new AnonymousAuthenticationToken( "key", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private boolean allowed( String method, String path, String query ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( method, "/pentaho/api" + path );
    request.setServletPath( "/api" );
    request.setPathInfo( path );
    request.setQueryString( query );
    try {
      apiFilter.doFilter( request, new MockHttpServletResponse(), new MockFilterChain() );
      return true;
    } catch ( AccessDeniedException e ) {
      return false;
    }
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
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "somebody", "", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );
    assertTrue( allowed( "GET", "/helix/brand/draft", null ) );
    assertTrue( allowed( "POST", "/helix/brand/publish", null ) );
  }
}
