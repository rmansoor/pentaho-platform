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

package org.pentaho.platform.web.http.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.security.authorization.PermissionCheck;
import org.pentaho.platform.engine.security.authorization.RoleCheck;
import org.pentaho.platform.web.http.filters.FrameAncestorsFilter;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.AntPathMatcher;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * CWBA-715: Studio Dashboards embedded in another site. Exactly seven addresses (CWBA-819: embed/issue, where a site's server asks for a token with an API key) answer without a sign-in and without a
 * session; nothing else became anonymous, and no session is made on the way through.
 */
public class EmbedAddressesTest {

  private static final File SYSTEM = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );
  private static final String BASE = "/plugin/studio-dashboards/api/embed/";
  private static final List<String> GETS = List.of( "view", "app.js", "app.css" );
  private static final List<String> POSTS = List.of( "session", "refresh", "dashboard", "issue" );
  private static final String STATELESS_FILTERS =
    "webSecurityExtensionFilter,csrfProtectionFilter,anonymousProcessingFilter,statelessExceptionTranslationFilter,"
      + "filterInvocationInterceptorForWS";

  /** Near misses of the embed addresses, and other places a careless pattern could open. */
  private static final String[] NEIGHBOURS = {
    BASE + "authorize", BASE + "authorize/consent", BASE + "keys/rotate", BASE + "settings", BASE, BASE.substring( 0, BASE.length() - 1 ),
    BASE + "view/", BASE + "View", BASE + "VIEW", BASE + "view/x", BASE + "viewx", BASE + "appxjs", BASE + "app.jsx", BASE + "app.js/x",
    BASE + "session/", BASE + "sessions", BASE + "session/x", BASE + "dashboard/../x", BASE + "dashboard;x", BASE + "dashboard%2Fx", BASE + "data", BASE + "issue/", BASE + "issues", BASE + "Issue", BASE + "grants", BASE + "grants/x/keys", BASE + "members", BASE + "file",
    BASE + "x/session", BASE + "embed/session", "/plugin/studio-dashboards/api/dashboards", "/plugin/studio-dashboards/api/alerts",
    "/plugin/studio-dashboards/embed/view", "/plugin/studio-dashboards/api/embedview", "/plugin/studio-dashboardsx/api/embed/session",
    "/plugin/other/api/embed/session", "/api/embed/session", "/plugin/reporting/api/embed/view", "/api/repos/x/content",
    "/plugin/studio-pipelines/api/v1/runs" };

  private GenericApplicationContext context;
  private AuthorizationFilter interceptor;

  @Before
  public void setUp() {
    context = new GenericApplicationContext();
    new XmlBeanDefinitionReader( context ).loadBeanDefinitions(
      new FileSystemResource( new File( SYSTEM, "applicationContext-spring-security.xml" ) ) );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    RequestMatcher none = r -> false;
    context.registerBean( "roleVoter", RoleCheck.class, () -> new RoleCheck( "" ) );
    context.registerBean( "authorizationPolicyVoter", PermissionCheck.class, () -> new PermissionCheck( policy, "VOTE_AUTHZ_POLICY_" ) );
    context.registerBean( "requireJsConfigRequestMatcher", RequestMatcher.class, () -> none );
    AuthenticationManager signedIn = a -> a;
    context.registerBean( "authenticationManager", AuthenticationManager.class, () -> signedIn );
    interceptor = (AuthorizationFilter) context.getBeanFactory().getBean( "filterInvocationInterceptorForWS" );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletRequest request( String method, String path ) {
    String query = null;
    int q = path.indexOf( '?' );
    if ( q >= 0 ) {
      query = path.substring( q + 1 );
      path = path.substring( 0, q );
    }
    MockHttpServletRequest r = new MockHttpServletRequest( method, "/pentaho" + path );
    r.setContextPath( "/pentaho" );
    int slash = path.indexOf( '/', 1 );
    r.setServletPath( slash < 0 ? path : path.substring( 0, slash ) );
    r.setPathInfo( slash < 0 ? null : path.substring( slash ) );
    r.setQueryString( query );
    return r;
  }

  private static List<String> embedAddresses( String method ) {
    List<String> list = new ArrayList<>();
    for ( String a : "GET".equals( method ) ? GETS : POSTS ) {
      list.add( BASE + a );
    }
    return list;
  }

  /** Runs one request through the embed chain as the server would, as nobody, and answers the response. */
  private MockHttpServletResponse throughTheChain( MockHttpServletRequest request, boolean[] reached ) throws Exception {
    CsrfProtectionFilter csrf = new CsrfProtectionFilter();
    csrf.setPluginRegistered( "studio-dashboards"::equals );
    csrf.setExemptPaths( shipped().getProperty( "csrf-exempt-paths" ) );
    List<Filter> filters = List.of(
      new WebSecurityExtensionFilter( List::of, () -> false ),
      csrf,
      (Filter) context.getBeanFactory().getBean( "anonymousProcessingFilter" ),
      (Filter) context.getBeanFactory().getBean( "statelessExceptionTranslationFilter" ),
      interceptor );
    MockHttpServletResponse response = new MockHttpServletResponse();
    FilterChain end = ( req, res ) -> reached[ 0 ] = true;
    new Object() {
      void run( int i, ServletRequest req, ServletResponse res ) throws Exception {
        if ( i == filters.size() ) {
          end.doFilter( req, res );
        } else {
          filters.get( i ).doFilter( req, res, ( rq, rs ) -> {
            try {
              run( i + 1, rq, rs );
            } catch ( RuntimeException | java.io.IOException | jakarta.servlet.ServletException e ) {
              throw e;
            } catch ( Exception e ) {
              throw new IllegalStateException( e );
            }
          } );
        }
      }
    }.run( 0, request, response );
    SecurityContextHolder.clearContext();
    return response;
  }

  private static Properties shipped() throws Exception {
    Properties props = new Properties();
    try ( InputStream in = new FileInputStream( new File( SYSTEM, "system.properties" ) ) ) {
      props.load( in );
    }
    return props;
  }

  private static Document securityXml() throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware( true );
    return f.newDocumentBuilder().parse( new File( SYSTEM, "applicationContext-spring-security.xml" ) );
  }

  // ---- which chain answers

  @Test
  public void theEmbedChainTakesExactlyTheSixAddresses() {
    RequestMatcher matcher = (RequestMatcher) context.getBeanFactory().getBean( "studioDashboardsEmbedRequestMatcher" );
    for ( String method : new String[] { "GET", "POST" } ) {
      for ( String a : embedAddresses( method ) ) {
        assertTrue( a, matcher.matches( request( method, a ) ) );
      }
    }
    for ( String n : NEIGHBOURS ) {
      assertFalse( n, matcher.matches( request( "POST", n ) ) );
      assertFalse( n, matcher.matches( request( "GET", n ) ) );
    }
    // with a query, the address is not the embed address: it goes to the ordinary plugin chain
    assertFalse( matcher.matches( request( "GET", BASE + "view?x=1" ) ) );
    assertFalse( matcher.matches( request( "POST", BASE + "session?path=/public/x" ) ) );
  }

  @Test
  public void theEmbedChainHasNoSessionFiltersAndComesBeforeThePluginChain() throws Exception {
    NodeList chains = securityXml().getElementsByTagNameNS( "http://www.springframework.org/schema/security", "filter-chain" );
    int embed = -1;
    int firstOtherMatch = -1;
    AntPathMatcher ant = new AntPathMatcher();
    for ( int i = 0; i < chains.getLength(); i++ ) {
      Element chain = (Element) chains.item( i );
      if ( "studioDashboardsEmbedRequestMatcher".equals( chain.getAttribute( "request-matcher-ref" ) ) ) {
        assertEquals( "one embed chain", -1, embed );
        embed = i;
        assertEquals( STATELESS_FILTERS, chain.getAttribute( "filters" ).replaceAll( "\\s+", "" ) );
      } else if ( firstOtherMatch < 0 && ant.match( chain.getAttribute( "pattern" ), BASE + "session" ) ) {
        firstOtherMatch = i;
      }
    }
    assertTrue( "the embed chain exists", embed >= 0 );
    assertTrue( "no earlier chain takes the embed addresses", firstOtherMatch > embed );
    for ( String f : STATELESS_FILTERS.split( "," ) ) {
      assertFalse( f, f.toLowerCase().contains( "session" ) );
    }
  }

  // ---- who may pass

  @Test
  public void nobodyMayUseTheEmbedAddressesWithTheirOwnMethodOnly() throws Exception {
    for ( String a : embedAddresses( "GET" ) ) {
      boolean[] reached = { false };
      assertEquals( a, 200, throughTheChain( request( "GET", a ), reached ).getStatus() );
      assertTrue( a, reached[ 0 ] );
      for ( String other : new String[] { "POST", "PUT", "DELETE", "PATCH" } ) {
        boolean[] r = { false };
        assertEquals( other + " " + a, 401, throughTheChain( request( other, a ), r ).getStatus() );
        assertFalse( r[ 0 ] );
      }
    }
    for ( String a : embedAddresses( "POST" ) ) {
      boolean[] reached = { false };
      assertEquals( a, 200, throughTheChain( request( "POST", a ), reached ).getStatus() );
      assertTrue( a, reached[ 0 ] );
      for ( String other : new String[] { "GET", "PUT", "DELETE", "PATCH" } ) {
        boolean[] r = { false };
        assertEquals( other + " " + a, 401, throughTheChain( request( other, a ), r ).getStatus() );
        assertFalse( r[ 0 ] );
      }
    }
  }

  @Test
  public void noOtherAddressBecameAnonymous() throws Exception {
    for ( String n : NEIGHBOURS ) {
      for ( String method : new String[] { "GET", "POST", "PUT", "DELETE" } ) {
        boolean[] reached = { false };
        MockHttpServletResponse res = throughTheChain( request( method, n ), reached );
        assertFalse( method + " " + n, reached[ 0 ] );
        assertEquals( method + " " + n, 401, res.getStatus() );
      }
    }
    for ( String q : new String[] { BASE + "view?x=1", BASE + "app.js?v=2", BASE + "session?path=/public/x" } ) {
      boolean[] reached = { false };
      throughTheChain( request( q.contains( "session" ) ? "POST" : "GET", q ), reached );
      assertFalse( q, reached[ 0 ] );
    }
  }

  @Test
  public void onlyTheTwoEmbedRulesMentionStudioDashboards() throws Exception {
    NodeList beans = securityXml().getElementsByTagName( "bean" );
    List<String> found = new ArrayList<>();
    for ( int i = 0; i < beans.getLength(); i++ ) {
      Element b = (Element) beans.item( i );
      if ( "accessRule".equals( b.getAttribute( "parent" ) ) && b.getAttribute( "p:pattern" ).contains( "studio-dashboards" ) ) {
        Element owner = (Element) b.getParentNode();
        while ( owner != null && !( "bean".equals( owner.getTagName() ) && owner.hasAttribute( "id" ) ) ) {
          owner = owner.getParentNode() instanceof Element ? (Element) owner.getParentNode() : null;
        }
        found.add( ( owner == null ? "?" : owner.getAttribute( "id" ) ) + " " + b.getAttribute( "p:method" ) + " "
          + b.getAttribute( "p:pattern" ) + " => " + b.getAttribute( "p:access" ) );
      }
    }
    assertEquals( List.of(
      "filterInvocationInterceptorForWS GET (?-i)\\A/plugin/studio-dashboards/api/embed/(view|app\\.js|app\\.css)\\Z => Anonymous,Authenticated",
      "filterInvocationInterceptorForWS POST (?-i)\\A/plugin/studio-dashboards/api/embed/(session|refresh|dashboard|issue)\\Z => Anonymous,Authenticated" ),
      found );
  }

  // ---- no session is made

  @Test
  public void noSessionIsMadeAllowedOrRefused() throws Exception {
    List<MockHttpServletRequest> requests = new ArrayList<>();
    for ( String a : embedAddresses( "GET" ) ) {
      requests.add( request( "GET", a ) );
      requests.add( request( "POST", a ) );
    }
    for ( String a : embedAddresses( "POST" ) ) {
      requests.add( request( "POST", a ) );
      MockHttpServletRequest html = request( "GET", a );
      html.addHeader( "Accept", "text/html" );
      requests.add( html );
    }
    for ( MockHttpServletRequest r : requests ) {
      throughTheChain( r, new boolean[1] );
      assertNull( r.getMethod() + " " + r.getRequestURI(), r.getSession( false ) );
    }
  }

  // ---- a session cookie sent along changes nothing

  @Test
  public void theEmbedPostsNeedNoCsrfTokenButTheirNeighboursDo() throws Exception {
    CsrfProtectionFilter csrf = new CsrfProtectionFilter();
    csrf.setPluginRegistered( Set.of( "studio-dashboards" )::contains );
    csrf.setExemptPaths( shipped().getProperty( "csrf-exempt-paths" ) );
    for ( String a : embedAddresses( "POST" ) ) {
      assertFalse( a, csrf.requiresToken( withCookie( request( "POST", a ) ) ) );
    }
    for ( String n : NEIGHBOURS ) {
      if ( n.startsWith( BASE ) ) {
        assertTrue( n, csrf.requiresToken( withCookie( request( "POST", n ) ) ) );
      }
    }
    // the consent form (authorize) keeps its token check
    assertTrue( csrf.requiresToken( withCookie( request( "POST", BASE + "authorize" ) ) ) );
    // and the exemption goes away with the plugin
    csrf.setPluginRegistered( id -> false );
    assertTrue( csrf.requiresToken( withCookie( request( "POST", BASE + "session" ) ) ) );
  }

  private static MockHttpServletRequest withCookie( MockHttpServletRequest r ) {
    MockHttpSession session = new MockHttpSession();
    r.setSession( session );
    r.setRequestedSessionId( session.getId() );
    r.setRequestedSessionIdFromCookie( true );
    return r;
  }

  @Test
  public void theXmlDefaultExemptsTheSameAsSystemProperties() throws Exception {
    String xml = new String( java.nio.file.Files.readAllBytes(
      new File( SYSTEM, "applicationContext-spring-security.xml" ).toPath() ), java.nio.charset.StandardCharsets.UTF_8 );
    String entry = "studio-dashboards:^/plugin/studio-dashboards/api/embed/(session|refresh|dashboard|issue)$";
    assertTrue( xml.contains( entry ) );
    assertTrue( shipped().getProperty( "csrf-exempt-paths" ).contains( entry ) );
  }

  // ---- framing

  @Test
  public void theEmbedViewKeepsItsOwnFramePolicyAndOtherPagesGetTheDefault() throws Exception {
    // The view names the one site it was issued for; the server-wide filter keeps that and adds no X-Frame-Options.
    FrameAncestorsFilter frames = new FrameAncestorsFilter();
    frames.init( null );
    MockHttpServletResponse view = new MockHttpServletResponse();
    frames.doFilter( request( "GET", BASE + "view" ), view, ( req, res ) -> {
      ( (jakarta.servlet.http.HttpServletResponse) res ).setHeader( FrameAncestorsFilter.CSP, "frame-ancestors https://host.example" );
      res.getWriter().write( "<!doctype html>" );
    } );
    assertEquals( List.of( "frame-ancestors https://host.example" ), view.getHeaders( FrameAncestorsFilter.CSP ) );
    assertNull( view.getHeader( FrameAncestorsFilter.XFO ) );
    // An embed address that forgets its policy is not left open: it gets the default like every other page.
    MockHttpServletResponse forgot = new MockHttpServletResponse();
    frames.doFilter( request( "GET", BASE + "view" ), forgot, ( req, res ) -> res.getWriter().write( "x" ) );
    assertEquals( "frame-ancestors 'self'", forgot.getHeader( FrameAncestorsFilter.CSP ) );
    assertEquals( "SAMEORIGIN", forgot.getHeader( FrameAncestorsFilter.XFO ) );
    assertNotNull( forgot.getHeader( FrameAncestorsFilter.CSP ) );
  }
}
