/* SPDX-FileCopyrightText: 2026 CrossWalk Data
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
import org.pentaho.platform.engine.security.authorization.PermissionCheck;
import org.pentaho.platform.engine.security.authorization.RoleCheck;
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
 * CWBA-1019: GET /api/repo/files/import/extensions is for signed-in users only. It falls under the shipped rule
 * "\A/api/.*\Z" = Authenticated; signed out, the /api chain's filter refuses it and the entry point answers 401.
 */
public class ImportExtensionsAccessTest {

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
    // the filter at the end of the /api/** chain
    apiFilter = (AuthorizationFilter) context.getBeanFactory().getBean( "filterInvocationInterceptorForWS" );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private boolean allowed() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/pentaho/api/repo/files/import/extensions" );
    request.setServletPath( "/api" );
    request.setPathInfo( "/repo/files/import/extensions" );
    try {
      apiFilter.doFilter( request, new MockHttpServletResponse(), new MockFilterChain() );
      return true;
    } catch ( AccessDeniedException e ) {
      return false;
    }
  }

  @Test
  public void signedOutIsRefused() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
      new AnonymousAuthenticationToken( "key", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    assertFalse( allowed() );
  }

  @Test
  public void signedInIsAllowed() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "somebody", "", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );
    assertTrue( allowed() );
  }
}
