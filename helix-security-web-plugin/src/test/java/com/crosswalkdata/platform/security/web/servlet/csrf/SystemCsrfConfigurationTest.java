/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.servlet.csrf;

import org.junit.Before;
import org.junit.Test;
import com.crosswalkdata.platform.security.web.model.csrf.AggregatedRequestSetCsrfConfiguration;
import com.crosswalkdata.platform.security.web.model.csrf.CsrfRequestSetConfiguration;
import com.crosswalkdata.platform.security.web.model.csrf.CsrfRequestSetConfigurationPojo;
import com.crosswalkdata.platform.security.web.model.matcher.RegexRequestMatcher;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The CSRF-protected endpoints the server actually ships, as {@code system/applicationContext-spring-security-csrf.xml}
 * lists them, run through the real {@link CsrfGateFilter}.
 */
public class SystemCsrfConfigurationTest {

  private static final File SYSTEM_FILE = new File(
    "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/applicationContext-spring-security-csrf.xml" );

  private HttpSessionCsrfTokenRepository repo;
  private CsrfGateFilter filter;

  /** Every {@code hsw:regex-request-matcher} in the system file. */
  static List<CsrfRequestSetConfiguration> shippedMatchers() throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware( true );
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    NodeList nodes = factory.newDocumentBuilder().parse( SYSTEM_FILE )
      .getElementsByTagNameNS( "http://www.pentaho.com/schema/security-web", "regex-request-matcher" );
    List<CsrfRequestSetConfiguration> out = new ArrayList<>();
    for ( int i = 0; i < nodes.getLength(); i++ ) {
      Element e = (Element) nodes.item( i );
      String methods = e.getAttribute( "methods" ).trim();
      out.add( new CsrfRequestSetConfigurationPojo( new RegexRequestMatcher( e.getAttribute( "pattern" ),
        methods.isEmpty() ? List.of() : Arrays.asList( methods.split( "\\s+" ) ) ) ) );
    }
    return out;
  }

  @Before
  public void setUp() throws Exception {
    assertTrue( "run from the module directory: " + SYSTEM_FILE.getAbsolutePath(), SYSTEM_FILE.isFile() );
    AggregatedRequestSetCsrfConfiguration config = new AggregatedRequestSetCsrfConfiguration();
    config.setEnabled( true );
    config.setRequestSetConfigurations( shippedMatchers() );
    repo = new HttpSessionCsrfTokenRepository();
    filter = new CsrfGateFilter( config, repo );
    filter.getInnerFilter().setRequestHandler( new CsrfTokenRequestAttributeHandler() );
  }

  /** As Tomcat splits a plugin address: servlet path /plugin, the rest as path info. */
  private static MockHttpServletRequest pluginRequest( String method, String pathInfo ) {
    MockHttpServletRequest req = new MockHttpServletRequest( method, "/pentaho/plugin" + pathInfo );
    req.setContextPath( "/pentaho" );
    req.setServletPath( "/plugin" );
    req.setPathInfo( pathInfo );
    return req;
  }

  /** As Tomcat splits an API address: servlet path /api, the rest as path info. */
  private static MockHttpServletRequest apiRequest( String method, String pathInfo ) {
    MockHttpServletRequest req = new MockHttpServletRequest( method, "/pentaho/api" + pathInfo );
    req.setContextPath( "/pentaho" );
    req.setServletPath( "/api" );
    req.setPathInfo( pathInfo );
    return req;
  }

  private int status( MockHttpServletRequest req ) throws Exception {
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter( req, res, new MockFilterChain() );
    return res.getStatus();
  }

  @Test
  public void ssoSettingsChangesWithoutATokenAreRefused() throws Exception {
    assertEquals( 403, status( pluginRequest( "PUT", "/helix-sso/api/settings" ) ) );
    assertEquals( 403, status( pluginRequest( "POST", "/helix-sso/api/settings/test" ) ) );
  }

  @Test
  public void ssoSettingsCanBeReadWithoutAToken() throws Exception {
    assertEquals( 200, status( pluginRequest( "GET", "/helix-sso/api/settings" ) ) );
  }

  @Test
  public void ssoSettingsChangesWithTheTokenPass() throws Exception {
    MockHttpServletRequest tokenReq = pluginRequest( "GET", "/helix-sso/api/settings" );
    CsrfToken token = repo.generateToken( tokenReq );
    repo.saveToken( token, tokenReq, new MockHttpServletResponse() );
    MockHttpServletRequest req = pluginRequest( "PUT", "/helix-sso/api/settings" );
    req.setSession( tokenReq.getSession() );
    req.addHeader( token.getHeaderName(), token.getToken() );
    assertEquals( 200, status( req ) );
  }

  @Test
  public void pluginManagerChangesWithoutATokenAreRefused() throws Exception {
    assertEquals( 403, status( apiRequest( "POST", "/plugin-manager/v1/install" ) ) );
    assertEquals( 403, status( apiRequest( "POST", "/plugin-manager/v1/upgrade" ) ) );
    assertEquals( 403, status( apiRequest( "DELETE", "/plugin-manager/v1/plugins/sales" ) ) );
  }

  /** CWBA-575: installing and renewing the license, and forgetting a request, need the token. */
  @Test
  public void licenseChangesWithoutATokenAreRefused() throws Exception {
    assertEquals( 403, status( apiRequest( "POST", "/license/request" ) ) );
    assertEquals( 403, status( apiRequest( "POST", "/license/activation" ) ) );
    assertEquals( 403, status( apiRequest( "DELETE", "/license/pending" ) ) );
  }

  @Test
  public void theLicenseCanBeReadWithoutAToken() throws Exception {
    assertEquals( 200, status( apiRequest( "GET", "/license" ) ) );
    assertEquals( 200, status( apiRequest( "GET", "/license/pending" ) ) );
  }

  @Test
  public void licenseChangesWithTheTokenPass() throws Exception {
    MockHttpServletRequest tokenReq = apiRequest( "GET", "/license/pending" );
    CsrfToken token = repo.generateToken( tokenReq );
    repo.saveToken( token, tokenReq, new MockHttpServletResponse() );
    MockHttpServletRequest req = apiRequest( "POST", "/license/activation" );
    req.setSession( tokenReq.getSession() );
    req.addHeader( token.getHeaderName(), token.getToken() );
    assertEquals( 200, status( req ) );
  }

  @Test
  public void pluginManagerListAndOlderPathsNeedNoToken() throws Exception {
    assertEquals( 200, status( apiRequest( "GET", "/plugin-manager/v1/installed" ) ) );
    assertEquals( 200, status( apiRequest( "GET", "/plugin-manager/ids" ) ) );
  }

  @Test
  public void pluginManagerChangesWithTheTokenPass() throws Exception {
    MockHttpServletRequest tokenReq = apiRequest( "GET", "/plugin-manager/v1/installed" );
    CsrfToken token = repo.generateToken( tokenReq );
    repo.saveToken( token, tokenReq, new MockHttpServletResponse() );
    MockHttpServletRequest req = apiRequest( "POST", "/plugin-manager/v1/install" );
    req.setSession( tokenReq.getSession() );
    req.addHeader( token.getHeaderName(), token.getToken() );
    assertEquals( 200, status( req ) );
  }

  /** CWBA-1483: every change to the brand needs the token; reading it doesn't. */
  @Test
  public void brandChangesWithoutATokenAreRefused() throws Exception {
    assertEquals( 403, status( apiRequest( "PUT", "/helix/brand/draft" ) ) );
    assertEquals( 403, status( apiRequest( "DELETE", "/helix/brand/draft" ) ) );
    assertEquals( 403, status( apiRequest( "PUT", "/helix/brand/draft/files/logos/mark.png" ) ) );
    assertEquals( 403, status( apiRequest( "DELETE", "/helix/brand/draft/files/logos/mark.png" ) ) );
    assertEquals( 403, status( apiRequest( "POST", "/helix/brand/publish" ) ) );
    assertEquals( 403, status( apiRequest( "POST", "/helix/brand/revert" ) ) );
    assertEquals( 403, status( apiRequest( "POST", "/helix/brand/reset" ) ) );
    assertEquals( 403, status( apiRequest( "POST", "/helix/brand/import" ) ) );
  }

  @Test
  public void theBrandCanBeReadWithoutAToken() throws Exception {
    assertEquals( 200, status( apiRequest( "GET", "/helix/brand" ) ) );
    assertEquals( 200, status( apiRequest( "GET", "/helix/brand/draft" ) ) );
    assertEquals( 200, status( apiRequest( "GET", "/helix/brand/export" ) ) );
  }

  @Test
  public void brandChangesWithTheTokenPass() throws Exception {
    MockHttpServletRequest tokenReq = apiRequest( "GET", "/helix/brand/status" );
    CsrfToken token = repo.generateToken( tokenReq );
    repo.saveToken( token, tokenReq, new MockHttpServletResponse() );
    MockHttpServletRequest req = apiRequest( "POST", "/helix/brand/publish" );
    req.setSession( tokenReq.getSession() );
    req.addHeader( token.getHeaderName(), token.getToken() );
    assertEquals( 200, status( req ) );
  }
}
