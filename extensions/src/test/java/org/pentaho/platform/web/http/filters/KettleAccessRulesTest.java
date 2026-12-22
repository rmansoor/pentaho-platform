/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.security.PentahoSubstringRoleVoter;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.ConfigAttribute;
import org.springframework.security.access.SecurityConfig;
import org.springframework.security.access.vote.AffirmativeBased;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.pentaho.platform.engine.security.authorization.AnyCheckGrants;
import org.pentaho.platform.engine.security.authorization.PermissionCheck;
import org.pentaho.platform.engine.security.authorization.RoleCheck;
import org.pentaho.platform.web.http.security.RequestAccessManager;
import org.pentaho.platform.web.http.security.RequestAccessRule;

/** The rules for the server's own Carte, as the security file we ship has them. */
public class KettleAccessRulesTest {

  private static final File SOLUTIONS = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );
  private static final File WEB_XML = new File( "../assemblies/pentaho-war/src/main/webapp/WEB-INF/web.xml" );
  private static final String ADMINISTER = "org.pentaho.security.administerSecurity";
  private static final String CHROME = "Mozilla/5.0 (Macintosh) AppleWebKit/537.36 Chrome/143.0 Safari/537.36";
  private static final String[] PATHS = { null, "/", "/status", "/addTrans", "/addTrans/", "/sql/", "/ADDTRANS", "/addTrans;x", "/addTrans\n",
    "/status?/addTrans", "/require-js-cfg.js", "/system/kettle/x", "/fromSomePlugin", "/addTrans\r\n", "/addTrans\r", "/addTrans\t", "/addTrans\0", "\n/addTrans", "/addTrans\u2028x", "/addTrans\u0085" };

  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
  private GenericApplicationContext context;
  private AuthorizationFilter interceptor;

  @Before
  public void setUp() {
    context = new GenericApplicationContext();
    new XmlBeanDefinitionReader( context ).loadBeanDefinitions( new FileSystemResource( new File( SOLUTIONS, "applicationContext-spring-security.xml" ) ) );
    // What the file takes from elsewhere. Everything in it is created only when it's asked for.
    RequestMatcher staticFile = r -> r.getPathInfo() != null && r.getPathInfo().endsWith( "require-js-cfg.js" );
    context.registerBean( "roleVoter", RoleCheck.class, () -> new RoleCheck( "" ) );
    context.registerBean( "authorizationPolicyVoter", PermissionCheck.class, () -> new PermissionCheck( policy, "VOTE_AUTHZ_POLICY_" ) );
    context.registerBean( "requireJsConfigRequestMatcher", RequestMatcher.class, () -> staticFile );
    AuthenticationManager signedIn = a -> a;
    context.registerBean( "authenticationManager", AuthenticationManager.class, () -> signedIn );
    interceptor = (AuthorizationFilter) context.getBeanFactory().getBean( "filterInvocationInterceptor" );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private static void user( String... roles ) {
    set( new UsernamePasswordAuthenticationToken( "somebody", "", AuthorityUtils.createAuthorityList( roles ) ) );
  }

  private static void set( Authentication who ) {
    SecurityContextHolder.getContext().setAuthentication( who );
  }

  private boolean allowed( String servletPath, String path, String... headers ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/pentaho" + servletPath );
    request.setServletPath( servletPath );
    request.setPathInfo( path );
    for ( int i = 0; i < headers.length; i += 2 ) {
      request.addHeader( headers[ i ], headers[ i + 1 ] );
    }
    try {
      interceptor.doFilter( request, new MockHttpServletResponse(), new MockFilterChain() );
      return true;
    } catch ( AccessDeniedException e ) {
      return false;
    }
  }

  @Test
  public void signedOutIsRefusedWithoutAskingForAPermission() throws Exception {
    // As on the server: the permission of the anonymous user can't be looked up.
    when( policy.isAllowed( ADMINISTER ) ).thenThrow( new IllegalStateException( "unknown user" ) );
    set( new AnonymousAuthenticationToken( "key", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    for ( String path : PATHS ) {
      assertEquals( path, false, allowed( "/kettle", path ) );
      assertEquals( path, false, allowed( "/kettle", path, "User-Agent", CHROME ) );
    }
  }

  @Test
  public void ordinaryAndExecuteUsersAreRefused() throws Exception {
    when( policy.isAllowed( "org.pentaho.repository.execute" ) ).thenReturn( true );
    user( "Authenticated", "Power User" );
    for ( String path : PATHS ) {
      assertEquals( path, false, allowed( "/kettle", path ) );
      assertEquals( path, false, allowed( "/KETTLE", path ) );
    }
  }

  @Test
  public void administratorsGetThroughExceptToChangeSomethingFromABrowser() throws Exception {
    when( policy.isAllowed( ADMINISTER ) ).thenReturn( true );
    user( "Authenticated", "Administrator" );
    for ( String path : PATHS ) {
      assertEquals( path, true, allowed( "/kettle", path ) );
      assertEquals( path, path == null || path.equals( "/" ) || path.startsWith( "/status" ), allowed( "/kettle", path, "User-Agent", CHROME ) );
    }
    assertEquals( false, allowed( "/kettle", "/startJob", "Sec-Fetch-Dest", "image" ) );
  }

  @Test
  public void otherAddressesStayAsTheyWere() throws Exception {
    user( "Authenticated" );
    assertTrue( allowed( "/console", "/home", "User-Agent", CHROME ) );
    assertEquals( false, allowed( "/admin", null ) );
    set( new AnonymousAuthenticationToken( "key", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    assertTrue( allowed( "/Login", null ) );
    assertEquals( false, allowed( "/console", "/home" ) );
  }

  /**
   * The permission check was added next to the role check. It must not change what any other rule decides: every rule
   * decides as the old role voter alone did (CWBA-719: also a check that the new decision decides as the old one).
   */
  @Test
  public void everyOtherRuleDecidesAsWithTheRoleVoterAlone() {
    when( policy.isAllowed( org.mockito.ArgumentMatchers.anyString() ) ).thenReturn( true );
    AffirmativeBased before = new AffirmativeBased( List.of( new PentahoSubstringRoleVoter( "" ) ) );
    AnyCheckGrants now = (AnyCheckGrants) manager( interceptor ).getDecision();
    AuthorizationFilter services = (AuthorizationFilter) context.getBeanFactory().getBean( "filterInvocationInterceptorForWS" );
    assertSame( now, manager( services ).getDecision() );

    Set<Collection<ConfigAttribute>> rules = new LinkedHashSet<>();
    for ( AuthorizationFilter i : List.of( interceptor, services ) ) {
      for ( RequestAccessRule rule : manager( i ).getRules() ) {
        rules.add( SecurityConfig.createListFromCommaDelimitedString( rule.getAccess() ) );
      }
    }
    rules.removeIf( r -> r.stream().anyMatch( a -> a.getAttribute().startsWith( "VOTE_AUTHZ_POLICY_" ) ) );
    assertTrue( "the file's own rules: " + rules, rules.size() >= 4 );
    // Rules people have added themselves
    for ( String custom : new String[] { "Sales,Finance", "Administrator,Power User,ceo", "cn=Administrator", "Authenticated,Nobody", "ROLE_ADMIN", "vote_authz_policy_x" } ) {
      rules.add( SecurityConfig.createListFromCommaDelimitedString( custom ) );
    }

    List<Authentication> people = new ArrayList<>();
    for ( String roles : new String[] { "", "Anonymous", "Authenticated", "Authenticated,Administrator", "Authenticated,Power User", "Authenticated,Finance", "Authenticated,ceo,Sales",
      "Admin", "ROLE_ADMIN", "cn=Administrator", "VOTE_AUTHZ_POLICY_" + ADMINISTER } ) {
      List<GrantedAuthority> list = AuthorityUtils.commaSeparatedStringToAuthorityList( roles );
      people.add( new UsernamePasswordAuthenticationToken( "name and password, or an access token", null, list ) );
      people.add( new PreAuthenticatedAuthenticationToken( "single sign-on", "n/a", list ) );
      people.add( new RememberMeAuthenticationToken( "key", "another kind", list.isEmpty() ? AuthorityUtils.createAuthorityList( "x" ) : list ) );
    }
    int granted = 0;
    int refused = 0;
    for ( Collection<ConfigAttribute> rule : rules ) {
      for ( Authentication who : people ) {
        boolean expected = decide( before, who, rule );
        assertEquals( rule + " for " + who.getAuthorities(), expected, decide( now, who, rule ) );
        granted += expected ? 1 : 0;
        refused += expected ? 0 : 1;
      }
    }
    assertTrue( granted > 20 && refused > 20 );
    org.mockito.Mockito.verify( policy, org.mockito.Mockito.never() ).isAllowed( org.mockito.ArgumentMatchers.anyString() );
  }

  private static boolean decide( AffirmativeBased manager, Authentication who, Collection<ConfigAttribute> rule ) {
    try {
      manager.decide( who, new Object(), rule );
      return true;
    } catch ( AccessDeniedException e ) {
      return false;
    }
  }

  private static boolean decide( AnyCheckGrants decision, Authentication who, Collection<ConfigAttribute> rule ) {
    return decision.allows( who, rule.stream().map( ConfigAttribute::getAttribute ).toList() );
  }

  private static RequestAccessManager manager( AuthorizationFilter filter ) {
    return (RequestAccessManager) filter.getAuthorizationManager();
  }

  /** The three rules come before every other one, and the rest is untouched by them. */
  @Test
  public void theRulesForCarteComeFirst() {
    List<Collection<ConfigAttribute>> rules = new ArrayList<>();
    for ( RequestAccessRule rule : manager( interceptor ).getRules() ) {
      rules.add( SecurityConfig.createListFromCommaDelimitedString( rule.getAccess() ) );
    }
    assertEquals( "[[Authenticated], [Nobody], [VOTE_AUTHZ_POLICY_" + ADMINISTER + "]]", rules.subList( 0, 3 ).toString() );
    assertEquals( 1, rules.stream().filter( r -> r.toString().contains( "VOTE_AUTHZ_POLICY_" ) ).count() );
  }

  @Test
  public void rolesDontCountThePermissionDoes() throws Exception {
    user( "Authenticated", "Admin", "Administrator" );
    assertEquals( false, allowed( "/kettle", "/status" ) );
  }

  @Test
  public void theFilterIsMappedToTheServletItself() throws Exception {
    String xml = Files.readString( WEB_XML.toPath() );
    String mapping = xml.substring( xml.lastIndexOf( "<filter-mapping>", xml.indexOf( "<servlet-name>Carte</servlet-name>" ) ),
      xml.indexOf( "</filter-mapping>", xml.indexOf( "<servlet-name>Carte</servlet-name>" ) ) );
    assertTrue( mapping, mapping.contains( "<filter-name>Kettle Access Filter</filter-name>" ) );
    for ( String dispatcher : new String[] { "REQUEST", "FORWARD", "INCLUDE", "ASYNC" } ) {
      assertTrue( dispatcher, mapping.contains( "<dispatcher>" + dispatcher + "</dispatcher>" ) );
    }
    assertFalse( "mapped to the servlet only, so another address in <servlet-mapping> doesn't detach it: " + mapping, mapping.contains( "url-pattern" ) );
    // Every servlet of that class has the name the filter is mapped to.
    int carte = xml.indexOf( "<servlet-class>org.pentaho.di.www.CarteServlet</servlet-class>" );
    assertEquals( carte, xml.lastIndexOf( "<servlet-class>org.pentaho.di.www.CarteServlet</servlet-class>" ) );
    assertTrue( xml.substring( xml.lastIndexOf( "<servlet>", carte ), carte ).contains( "<servlet-name>Carte</servlet-name>" ) );
    assertTrue( xml.contains( "<filter-class>" + KettleAccessFilter.class.getName() + "</filter-class>" ) );
  }
}
