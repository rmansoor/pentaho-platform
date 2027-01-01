/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import jakarta.servlet.Filter;

import org.aopalliance.intercept.MethodInterceptor;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mt.ITenantManager;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.springframework.aop.framework.ProxyFactory;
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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Records every access decision the shipped security files make: each address rule and each protected method, for
 * each kind of user. The record is kept in {@code access-decisions.txt}; a change to how the rules are wired must
 * leave it the same, line for line (CWBA-719). Run with {@code -Daccess.record.write=true} to write the record anew.
 *
 * <p>A cell reads {@code A} allowed, {@code D} refused, {@code N} not signed in (no authentication at all), or
 * {@code E:<exception>}; the permissions that were looked up follow in brackets, in the order they were asked.</p>
 */
public class AccessDecisionRecordTest {

  private static final File SYSTEM = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );
  private static final File RECORD = new File( "src/test/resources/org/pentaho/platform/web/http/security/access-decisions.txt" );
  private static final File[] REPOSITORY_FILES = {
    new File( SYSTEM, "repository.spring.xml" ),
    new File( "../repository/src/main/resources/repository.spring.xml" ),
    new File( "src/it/resources/repository.spring.xml" ) };
  private static final String CHROME = "Mozilla/5.0 (Macintosh) AppleWebKit/537.36 Chrome/143.0 Safari/537.36";
  private static final String[] METHODS = { "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS" };
  private static final String[] INTERCEPTORS = { "filterInvocationInterceptor", "filterInvocationInterceptorForWS" };
  private static final String RUN = "/0e9f0c4c-1b2a-4c3d-8e9f-0a1b2c3d4e5f";

  /** servlet path, path info, query. Every address rule of both interceptors is hit by at least one. */
  private static final String[][] ADDRESSES = {
    { "/kettle", null, null }, { "/kettle", "/", null }, { "/kettle", "/status", null }, { "/kettle", "/status/", null },
    { "/kettle", "/status", "name=x" }, { "/kettle", "/transImage", null }, { "/kettle", "/addTrans", null },
    { "/kettle", "/startJob", null }, { "/kettle", "/addTrans;x", null }, { "/KETTLE", "/addTrans", null },
    { "/kettle", "/addTrans\n", null }, { "/kettlex", null, null },
    { "/plugin/studio-pipelines/api/v1/worker/runs" + RUN + "/claim", null, null },
    { "/plugin/studio-pipelines/api/v1/worker/runs" + RUN + "/renew", null, null },
    { "/plugin/studio-pipelines/api/v1/worker/runs" + RUN + "/claim", null, "x=1" },
    { "/plugin/studio-pipelines/api/v1/worker/runs" + RUN + "/cancel", null, null },
    { "/plugin/studio-pipelines/api/v1/worker/runs/0E9F0C4C-1B2A-4C3D-8E9F-0A1B2C3D4E5F/claim", null, null },
    // CWBA-715: Studio Dashboards in another site, without a session; exact and case-sensitive
    { "/plugin/studio-dashboards/api/embed/view", null, null }, { "/plugin/studio-dashboards/api/embed/session", null, null },
    { "/plugin/studio-dashboards/api/embed/view", null, "x=1" }, { "/plugin/studio-dashboards/api/embed/VIEW", null, null },
    { "/plugin/studio-dashboards/api/embed/authorize", null, null },
    // CWBA-624d: workers' run grant calls, without a session
    { "/api/grants/v1/bind", null, null }, { "/api/grants/v1/renew", null, null },
    { "/api/grants/v1/connections/resolve", null, null }, { "/api/grants/v1/bind", null, "x=1" },
    { "/api/grants/v1/revoke", null, null }, { "/api/grants/v1/connections/resolvex", null, null },
    { "/api/grants/v1/vfs/stat", null, null }, { "/api/grants/v1/vfs/stat", null, "x=1" },
    { "/api/grants/v1/vfs/read", null, "connection=Sales&path=in.csv" }, { "/api/grants/v1/vfs/read", null, null },
    { "/api/grants/v1/vfs/write", null, "connection=Sales&path=out.csv" }, { "/api/grants/v1/vfs/rename", null, null },
    { "/api/grants/v1/connections/native", null, null }, { "/api/grants/v1/drivers", null, null },
    { "/api/grants/v1/drivers/content", null, "connector=mysql&name=Shop&file=mysql-connector-j-9.5.0.jar" },
    { "/api/grants/v1/drivers/content", null, null },
    // CWBA-802: a worker fetches a connector the server has installed
    { "/api/grants/v1/connectors", null, null }, { "/api/grants/v1/connectors", null, "x=1" },
    { "/api/grants/v1/connectors/content", null, "type=postgresql&file=lib/postgresql-42.7.4.jar" },
    { "/api/grants/v1/connectors/content", null, null }, { "/api/grants/v1/connectorsx", null, null },
    { "/content/common-ui/resources/web/a/b.js", null, null }, { "/content/common-ui/resources/web/b.js", null, "v=1" },
    { "/content/common-ui/resources/web/b.css", null, null },
    { "/js/require-js-cfg.js", null, null }, { "/js/require-js-cfg.js", null, "x=1" }, { "/js/require-js-cfg.jsx", null, null },
    { "/content/x/requirejs-stub", null, null }, { "/api/repos/requirejs-stub", null, null },
    { "/content/data-access/resources/gwt/a.css", null, null }, { "/webcontext.js", null, "context=x" },
    { "/content/common-ui/resources/web/cache/cache-service.js", null, null }, { "/cacheexpirationservice", null, null },
    { "/js/theme.js", null, null }, { "/content/common-ui/resources/themes/crystal/a.css", null, null },
    // CWBA-1062: the console's built files open without a session; its pages and anything near them don't
    { "/console", "/assets/index-BLodA58S.js", null }, { "/console", "/assets/index-CmT6m-Mg.css", null },
    { "/console", "/assets/inter-latin-400-normal-Dx4kXJAl.woff2", null },
    { "/console", "/assets/index-BLodA58S.js", "v=1" }, { "/console", "/assets/index-BLodA58S.js.map", null },
    { "/console", "/assets/a/b.js", null }, { "/console", "/assets/../index.html", null }, { "/console", "/assets/.js", null },
    { "/console", "/assets/index.JS", null }, { "/console", "/assets/x.jsx", null }, { "/console", "/assets/x.js;a=b", null },
    { "/console", "/assets/x%2Fy.js", null }, { "/console", "/assets/", null }, { "/console", "/index.html", null },
    { "/console", "/", null }, { "/console", "/files", null }, { "/console", "/favicon.svg", null },
    { "/consolex", "/assets/a.js", null }, { "/x/console", "/assets/a.js", null },
    { "/content/common-ui/resources/web/dojo/djconfig.js", null, null }, { "/content/pentaho-mobile/resources/a", null, null },
    { "/docs/a.html", null, null }, { "/docs/a.html\n", null, null }, { "/mantlelogin/a", null, null },
    { "/mantle/mantleloginservice/", null, null }, { "/mantle/a", null, null }, { "/welcome/index.html", null, null },
    { "/public/a", null, null }, { "/login", null, null }, { "/Login", null, null }, { "/login/oauth2/code/k", null, null },
    { "/oauth2/authorization/k", null, null }, { "/ping/alive.gif", null, null }, { "/j_spring_security_check", null, null },
    { "/getimage", null, "image=a.png" }, { "/getresource", null, null },
    { "/admin", null, null }, { "/Admin/a", null, null }, { "/admin\n", null, null }, { "/versioncontrol", null, null },
    { "/propertieseditor", null, null }, { "/propertiespanel", null, null }, { "/subscriptionadmin", null, null },
    { "/resetrepository", null, null }, { "/viewaction", null, "solution=admin" }, { "/viewaction", null, "solution=x" },
    { "/scheduleradmin", null, null }, { "/publish", null, null }, { "/logout", null, null },
    { "/solutionrepositoryservice", null, "component=delete&solution=system" },
    { "/solutionrepositoryservice", null, "solution=system&component=delete" },
    { "/content/system/pentaho.xml", null, null }, { "/a/system/applicationContext-a.xml", null, null },
    { "/a/system/pentahoObjects.spring.xml", null, null }, { "/a/system/pentahosystemconfig.xml", null, null },
    { "/a/system/adminplugins.xml", null, null }, { "/a/system/plugin.properties", null, null },
    { "/a/system/sessionstartupactions.xml", null, null }, { "/a/system/systemlisteners.xml", null, null },
    { "/a/system/hibernate/a", null, null }, { "/a/system/birt/a", null, null }, { "/a/system/dialects/a", null, null },
    { "/a/system/google/a", null, null }, { "/a/system/jasperreports/a", null, null }, { "/a/system/kettle/a", null, null },
    { "/a/system/logs/a", null, null }, { "/a/system/mondrian/a", null, null }, { "/a/system/quartz/a", null, null },
    { "/a/system/simple-jndi/a", null, null }, { "/a/system/smtp-email/a", null, null }, { "/a/system/ui/a", null, null },
    { "/api/repos/system/../a", null, null },
    { "/plugin/reporting/api/jobs/1", null, null }, { "/api/repos/a/content", null, null }, { "/api/repos", null, null },
    { "/webservices/unifiedrepository", null, "wsdl" }, { "/webservices/unifiedrepository", null, "WSDL" },
    { "/webservices/unifiedrepository", null, null }, { "/webservices/userrolelistservice", null, "wsdl" },
    { "/webservices/userroleservice", null, "wsdl" }, { "/webservices/authorizationpolicy", null, "wsdl" },
    { "/webservices/rolebindingdao", null, "wsdl" }, { "/webservices/plugins/scheduler-plugin/scheduler", null, "wsdl" },
    { "/webservices/repositorysync", null, "wsdl" }, { "/webservices/datasourcemgmtservice", null, "wsdl" },
    { "/api/auth/methods", null, null }, { "/api/auth/methods", null, "x=1" }, { "/api/auth/methodsx", null, null },
    // CWBA-1483: the public brand, its style sheet and files; the rest of /api/helix/brand needs a sign-in
    { "/api/helix/brand", null, null }, { "/api/helix/brand.css", null, "v=a1b2c3d4e5f60718" },
    { "/api/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.png", null, null },
    { "/api/helix/brand/draft", null, null }, { "/api/helix/brand/assets/x.png", null, null },
    { "/api/session/userName", null, null }, { "/plugin/a/api/b", null, null }, { "/plugin", null, null },
    { "/home", null, null }, { "/", null, null }, { "/index.jsp", null, null }, { "", null, null } };

  /** The kinds of user, as the server's sign-in leaves them. */
  private static final Map<String, Authentication> PEOPLE = new LinkedHashMap<>();
  /** The stock role bindings (defaultUser.spring.xml); the administrator may do everything. */
  private static final Map<String, Set<String>> BINDINGS = Map.of(
    "Authenticated", Set.of( "org.pentaho.repository.read", "org.pentaho.repository.execute" ),
    "Power User", Set.of( "org.pentaho.scheduler.manage", "org.pentaho.repository.read", "org.pentaho.repository.create",
      "org.pentaho.security.publish" ),
    "Report Author", Set.of( "org.pentaho.security.publish", "org.pentaho.scheduler.manage" ),
    "Business Analyst", Set.of( "org.pentaho.security.publish" ) );

  static {
    PEOPLE.put( "admin", user( "Authenticated", "Administrator" ) );
    PEOPLE.put( "power", user( "Authenticated", "Power User" ) );
    PEOPLE.put( "analyst", user( "Authenticated", "Business Analyst" ) );
    PEOPLE.put( "author", user( "Authenticated", "Report Author" ) );
    PEOPLE.put( "norole", user( "Authenticated" ) );
    PEOPLE.put( "bare", user() );
    PEOPLE.put( "anon", new AnonymousAuthenticationToken( "key", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    PEOPLE.put( "none", null );
  }

  private final List<String> asked = new ArrayList<>();

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  public void everyDecisionIsAsRecorded() throws Exception {
    List<String> lines = new ArrayList<>();
    lines.add( "# access decisions of the shipped security files; columns: " + String.join( " ", PEOPLE.keySet() ) );
    lines.add( "# A allowed, D refused, N not signed in, E:<exception>; [permissions looked up, in order]" );
    recordAddresses( lines );
    for ( File file : REPOSITORY_FILES ) {
      recordMethods( file, lines );
    }

    if ( Boolean.getBoolean( "access.record.write" ) ) {
      RECORD.getParentFile().mkdirs();
      Files.write( RECORD.toPath(), lines, StandardCharsets.UTF_8 );
      return;
    }
    List<String> recorded = Files.readAllLines( RECORD.toPath(), StandardCharsets.UTF_8 );
    StringBuilder differences = new StringBuilder();
    int count = 0;
    for ( int i = 0; i < Math.max( recorded.size(), lines.size() ); i++ ) {
      String was = i < recorded.size() ? recorded.get( i ) : "<none>";
      String now = i < lines.size() ? lines.get( i ) : "<none>";
      if ( !was.equals( now ) && count++ < 40 ) {
        differences.append( "\nline " ).append( i + 1 ).append( "\n  was: " ).append( was ).append( "\n  now: " ).append( now );
      }
    }
    if ( count > 0 ) {
      fail( count + " decision line(s) changed:" + differences );
    }
    assertEquals( recorded.size(), lines.size() );
  }

  private void recordAddresses( List<String> lines ) throws Exception {
    GenericApplicationContext context = context( new File( SYSTEM, "applicationContext-spring-security.xml" ),
      new File( SYSTEM, "applicationContext-common-authorization.xml" ), new File( SYSTEM, "repository.spring.xml" ) );
    for ( String name : INTERCEPTORS ) {
      Filter filter = (Filter) context.getBeanFactory().getBean( name );
      for ( String[] address : ADDRESSES ) {
        boolean kettle = address[ 0 ].toLowerCase().startsWith( "/kettle" );
        for ( String method : METHODS ) {
          for ( String browser : kettle ? new String[] { "-", "ua", "fetch" } : new String[] { "-" } ) {
            StringBuilder line = new StringBuilder( name ).append( ' ' ).append( method ).append( ' ' )
              .append( show( address ) ).append( ' ' ).append( browser ).append( " |" );
            for ( Authentication who : PEOPLE.values() ) {
              line.append( ' ' ).append( decide( who, () -> {
                MockHttpServletRequest request = request( method, address, browser );
                MockFilterChain chain = new MockFilterChain();
                filter.doFilter( request, new MockHttpServletResponse(), chain );
                return chain.getRequest() != null;
              } ) );
            }
            lines.add( line.toString() );
          }
        }
      }
    }
    context.close();
  }

  private void recordMethods( File file, List<String> lines ) throws Exception {
    GenericApplicationContext context = context( file );
    Map<String, Class<?>> interceptors = new LinkedHashMap<>();
    interceptors.put( "unifiedRepositoryMethodInterceptor", IUnifiedRepository.class );
    interceptors.put( "tenantManagerMethodInterceptor", ITenantManager.class );
    interceptors.put( "userRoleDaoMethodInterceptor", IUserRoleDao.class );
    interceptors.put( "roleAuthorizationPolicyRoleBindingDaoMethodInterceptor", IRoleAuthorizationPolicyRoleBindingDao.class );
    String where = file.getPath().replace( "..", "" ).replaceFirst( "^/", "" );
    for ( Map.Entry<String, Class<?>> entry : interceptors.entrySet() ) {
      MethodInterceptor interceptor = (MethodInterceptor) context.getBeanFactory().getBean( entry.getKey() );
      Class<?> type = entry.getValue();
      ProxyFactory factory = new ProxyFactory( mock( type ) );
      factory.addInterface( type );
      factory.addAdvice( interceptor );
      Object proxy = factory.getProxy();
      List<Method> methods = new ArrayList<>( Arrays.asList( type.getMethods() ) );
      methods.sort( Comparator.comparing( Method::toGenericString ) );
      for ( Method method : methods ) {
        StringBuilder line = new StringBuilder( where ).append( ' ' ).append( entry.getKey() ).append( ' ' )
          .append( method.getName() ).append( '(' );
        line.append( String.join( ",", Arrays.stream( method.getParameterTypes() ).map( Class::getSimpleName ).toList() ) ).append( ") |" );
        for ( Authentication who : PEOPLE.values() ) {
          line.append( ' ' ).append( decide( who, () -> {
            try {
              method.invoke( proxy, arguments( method ) );
            } catch ( InvocationTargetException e ) {
              throw e.getCause();
            }
            return true;
          } ) );
        }
        lines.add( line.toString() );
      }
    }
    context.close();
  }

  private interface Call {
    boolean run() throws Throwable;
  }

  private String decide( Authentication who, Call call ) {
    SecurityContextHolder.clearContext();
    if ( who != null ) {
      SecurityContextHolder.getContext().setAuthentication( who );
    }
    asked.clear();
    String outcome;
    try {
      outcome = call.run() ? "A" : "D";
    } catch ( AccessDeniedException e ) {
      outcome = "D";
    } catch ( AuthenticationException e ) {
      outcome = "N";
    } catch ( Throwable e ) {
      outcome = "E:" + e.getClass().getSimpleName();
    } finally {
      SecurityContextHolder.clearContext();
    }
    return asked.isEmpty() ? outcome : outcome + asked.toString().replace( " ", "" ).replace( "org.pentaho.", "" );
  }

  /**
   * CWBA-1062: anyone may GET the console's built files (one level under /console/assets/, a plain name ending .js, .css
   * or .woff2, no query); everything else under /console, and every other method, still needs a sign-in.
   */
  @Test
  public void theConsolesBuiltFilesAndNothingElseOpenWithoutASession() throws Exception {
    GenericApplicationContext context = context( new File( SYSTEM, "applicationContext-spring-security.xml" ),
      new File( SYSTEM, "applicationContext-common-authorization.xml" ), new File( SYSTEM, "repository.spring.xml" ) );
    Filter filter = (Filter) context.getBeanFactory().getBean( "filterInvocationInterceptor" );
    Authentication anon = PEOPLE.get( "anon" );
    java.util.function.BiFunction<String, String[], String> asAnon = ( method, address ) -> decide( anon, () -> {
      MockFilterChain chain = new MockFilterChain();
      filter.doFilter( request( method, address, "-" ), new MockHttpServletResponse(), chain );
      return chain.getRequest() != null;
    } );
    try {
      for ( String file : List.of( "index-BLodA58S.js", "index-CmT6m-Mg.css", "inter-latin-400-normal-Dx4kXJAl.woff2",
        "SessionExpiredDialog-a1_b2.js" ) ) {
        assertEquals( file, "A", asAnon.apply( "GET", new String[] { "/console", "/assets/" + file, null } ) );
        for ( String method : List.of( "POST", "PUT", "DELETE", "PATCH" ) ) {
          assertNotEquals( method + " " + file, "A", asAnon.apply( method, new String[] { "/console", "/assets/" + file, null } ) );
        }
      }
      for ( String[] near : List.of( new String[] { "/console", "/assets/index-BLodA58S.js", "v=1" },
        new String[] { "/console", "/assets/index-BLodA58S.js.map", null }, new String[] { "/console", "/assets/a/b.js", null },
        new String[] { "/console", "/assets/../index.html", null }, new String[] { "/console", "/assets/.js", null },
        new String[] { "/console", "/assets/index.JS", null }, new String[] { "/console", "/assets/x.jsx", null },
        new String[] { "/console", "/assets/x.js;a=b", null }, new String[] { "/console", "/assets/x%2Fy.js", null },
        new String[] { "/console", "/assets/", null }, new String[] { "/console", "/index.html", null },
        new String[] { "/console", "/", null }, new String[] { "/console", "/files", null },
        new String[] { "/consolex", "/assets/a.js", null }, new String[] { "/x/console", "/assets/a.js", null } ) ) {
        assertNotEquals( String.join( " ", near[ 0 ], near[ 1 ], String.valueOf( near[ 2 ] ) ), "A", asAnon.apply( "GET", near ) );
      }
    } finally {
      context.close();
    }
  }

  private GenericApplicationContext context( File... files ) {
    GenericApplicationContext context = new GenericApplicationContext();
    XmlBeanDefinitionReader reader = new XmlBeanDefinitionReader( context );
    for ( File file : files ) {
      reader.loadBeanDefinitions( new FileSystemResource( file ) );
    }
    // What the files take from elsewhere on the server. Everything in them is created only when it's asked for.
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenAnswer( call -> allowed( call.getArgument( 0 ) ) );
    context.registerBean( "authorizationPolicy", IAuthorizationPolicy.class, () -> policy );
    AuthenticationManager signedIn = a -> a;
    context.registerBean( "authenticationManager", AuthenticationManager.class, () -> signedIn );
    RequestMatcher stub = r -> r.getServletPath().contains( "requirejs-stub" );
    context.registerBean( "requireJsConfigRequestMatcher", RequestMatcher.class, () -> stub );
    return context;
  }

  /** As on the server: a permission can't be looked up for someone who isn't signed in. */
  private boolean allowed( String action ) {
    asked.add( action );
    Authentication who = SecurityContextHolder.getContext().getAuthentication();
    if ( who == null || who instanceof AnonymousAuthenticationToken ) {
      throw new IllegalStateException( "unknown user" );
    }
    Set<String> roles = new TreeSet<>();
    for ( GrantedAuthority authority : who.getAuthorities() ) {
      roles.add( authority.getAuthority() );
    }
    return roles.contains( "Administrator" )
      || roles.stream().anyMatch( role -> BINDINGS.getOrDefault( role, Set.of() ).contains( action ) );
  }

  private static Authentication user( String... roles ) {
    return new UsernamePasswordAuthenticationToken( "somebody", "", AuthorityUtils.createAuthorityList( roles ) );
  }

  private static MockHttpServletRequest request( String method, String[] address, String browser ) {
    MockHttpServletRequest request = new MockHttpServletRequest( method, "/pentaho" + address[ 0 ] + ( address[ 1 ] == null ? "" : address[ 1 ] ) );
    request.setContextPath( "/pentaho" );
    request.setServletPath( address[ 0 ] );
    request.setPathInfo( address[ 1 ] );
    request.setQueryString( address[ 2 ] );
    if ( browser.equals( "ua" ) ) {
      request.addHeader( "User-Agent", CHROME );
    } else if ( browser.equals( "fetch" ) ) {
      request.addHeader( "Sec-Fetch-Dest", "document" );
      request.addHeader( "Sec-Fetch-Mode", "navigate" );
    }
    return request;
  }

  private static String show( String[] address ) {
    String shown = address[ 0 ] + ( address[ 1 ] == null ? "" : "{" + address[ 1 ] + "}" ) + ( address[ 2 ] == null ? "" : "?" + address[ 2 ] );
    return shown.isEmpty() ? "<empty>" : shown.replace( "\n", "\\n" );
  }

  private static Object[] arguments( Method method ) {
    Class<?>[] types = method.getParameterTypes();
    Object[] values = new Object[ types.length ];
    for ( int i = 0; i < types.length; i++ ) {
      Class<?> t = types[ i ];
      values[ i ] = !t.isPrimitive() ? null : t == boolean.class ? false : t == char.class ? 'x' : t == long.class ? 0L
        : t == double.class ? 0d : t == float.class ? 0f : t == short.class ? (short) 0 : t == byte.class ? (byte) 0 : 0;
    }
    return values;
  }

  /** The address list reaches every rule: guards the record against rules nobody looks at. */
  @Test
  public void everyAddressRuleIsReached() {
    GenericApplicationContext context = context( new File( SYSTEM, "applicationContext-spring-security.xml" ),
      new File( SYSTEM, "applicationContext-common-authorization.xml" ), new File( SYSTEM, "repository.spring.xml" ) );
    List<String> unreached = new ArrayList<>();
    for ( String name : INTERCEPTORS ) {
      List<RequestMatcher> rules = rules( context.getBeanFactory().getBean( name ) );
      assertTrue( name, rules.size() > 5 );
      for ( RequestMatcher rule : rules ) {
        boolean reached = false;
        for ( String[] address : ADDRESSES ) {
          for ( String method : METHODS ) {
            for ( String browser : new String[] { "-", "ua", "fetch" } ) {
              for ( Authentication who : PEOPLE.values() ) {
                SecurityContextHolder.getContext().setAuthentication( who );
                reached |= rule.matches( request( method, address, browser ) );
              }
            }
          }
        }
        if ( !reached ) {
          unreached.add( name + ": " + rule );
        }
      }
    }
    context.close();
    assertEquals( "rules no address reaches", List.of(), unreached );
  }

  /** The rules of an interceptor, in order. */
  private static List<RequestMatcher> rules( Object filter ) {
    RequestAccessManager manager = (RequestAccessManager)
      ( (org.springframework.security.web.access.intercept.AuthorizationFilter) filter ).getAuthorizationManager();
    return manager.getRules().stream().map( RequestAccessRule::matcher ).toList();
  }
}
