/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import org.junit.Test;
import org.pentaho.platform.web.gwt.rpc.matcher.SystemGwtRpcRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.OrRequestMatcher;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CsrfXmlContextTest {

  private static final String SYSTEM_DIR =
    "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/";

  private static GenericApplicationContext load( Properties properties ) {
    GenericApplicationContext context = new GenericApplicationContext();

    PropertySourcesPlaceholderConfigurer placeholders = new PropertySourcesPlaceholderConfigurer();
    placeholders.setProperties( properties );
    context.addBeanFactoryPostProcessor( placeholders );

    new XmlBeanDefinitionReader( context ).loadBeanDefinitions(
      new FileSystemResource( new File( SYSTEM_DIR + "applicationContext-spring-security-csrf.xml" ) ) );
    context.refresh();
    return context;
  }

  private static void collect( HttpRequestMatcher matcher, List<HttpRequestMatcher> leaves ) {
    if ( matcher instanceof OrRequestMatcher ) {
      for ( HttpRequestMatcher child : ( (OrRequestMatcher) matcher ).getMatchers() ) {
        collect( child, leaves );
      }
    } else {
      leaves.add( matcher );
    }
  }

  @Test
  public void testContextLoadsWithOurClasses() {
    try ( GenericApplicationContext context = load( new Properties() ) ) {
      assertTrue( context.getBean( "csrfGateFilter" ) instanceof CsrfGateFilter );

      AggregatedCsrfConfiguration aggregate =
        context.getBean( "aggregatedCsrfConfiguration", AggregatedCsrfConfiguration.class );
      assertFalse( aggregate.isEnabled() );

      Collection<CsrfRequestSetConfiguration> sets =
        context.getBeansOfType( CsrfRequestSetConfiguration.class ).values();
      assertEquals( 1, sets.size() );
      assertTrue( sets.iterator().next().isEnabled() );
    }
  }

  @Test
  public void testSwitchComesFromSystemProperty() {
    Properties properties = new Properties();
    properties.setProperty( "system.csrf-protection-enabled", "true" );
    try ( GenericApplicationContext context = load( properties ) ) {
      assertTrue( context.getBean( "aggregatedCsrfConfiguration", AggregatedCsrfConfiguration.class ).isEnabled() );
    }
  }

  @Test
  public void testRequestSetListIsTheShippedOne() {
    try ( GenericApplicationContext context = load( new Properties() ) ) {
      CsrfRequestSetConfiguration set =
        context.getBeansOfType( CsrfRequestSetConfiguration.class ).values().iterator().next();

      List<HttpRequestMatcher> leaves = new ArrayList<>();
      collect( set.getRequestMatcher(), leaves );
      assertEquals( 10, leaves.size() ); // + the brand (CWBA-1483)

      long gwt = leaves.stream().filter( m -> m instanceof SystemGwtRpcRequestMatcher ).count();
      assertEquals( 1, gwt );

      AggregatedCsrfConfiguration aggregate = new AggregatedCsrfConfiguration();
      aggregate.setEnabled( true );
      aggregate.setRequestSetConfigurations( List.of( set ) );

      String[][] protectedRequests = {
        { "POST", "/api/user-settings/recent" },
        { "POST", "/api/mantle/session-variable" },
        { "POST", "/api/repo/files/import" },
        { "POST", "/api/theme/set" },
        { "GET", "/api/system/refresh/metadata" },
        { "GET", "/api/system/refresh/mondrianSchemaCache" },
        { "POST", "/api/licenseManager/addLicense" },
        { "POST", "/UploadService" },
        { "POST", "/upload/some-bean" },
        // CWBA-1483: every change to the brand needs the token; reading it doesn't
        { "PUT", "/api/helix/brand/draft" },
        { "DELETE", "/api/helix/brand/draft" },
        { "PUT", "/api/helix/brand/draft/files/logos/mark.png" },
        { "DELETE", "/api/helix/brand/draft/files/logos/mark.png" },
        { "POST", "/api/helix/brand/publish" },
        { "POST", "/api/helix/brand/revert" },
        { "POST", "/api/helix/brand/reset" },
        { "POST", "/api/helix/brand/import" } };
      for ( String[] r : protectedRequests ) {
        assertTrue( r[ 1 ], aggregate.isProtected( new MockHttpServletRequest( r[ 0 ], r[ 1 ] ) ) );
      }

      assertFalse( aggregate.isProtected( new MockHttpServletRequest( "GET", "/api/user-settings/recent" ) ) );
      assertFalse( aggregate.isProtected( new MockHttpServletRequest( "POST", "/api/system/refresh/metadata" ) ) );
      assertFalse( aggregate.isProtected( new MockHttpServletRequest( "POST", "/api/repo/files/tree" ) ) );
      assertFalse( aggregate.isProtected( new MockHttpServletRequest( "GET", "/api/helix/brand" ) ) );
      assertFalse( aggregate.isProtected( new MockHttpServletRequest( "GET", "/api/helix/brand/draft" ) ) );
      assertFalse( aggregate.isProtected( new MockHttpServletRequest( "GET", "/api/helix/brand/export" ) ) );

      // the GWT-RPC set has to be found by its path alone, for the token endpoint
      assertTrue( aggregate.isProtectedPath( new MockHttpServletRequest(), "/ws/gwt/unifiedRepository" ) );
      assertFalse( aggregate.isProtectedPath( new MockHttpServletRequest(), "/ws/gwt/other" ) );
    }
  }

  @Test
  public void testServicesFileDeclaresOurTokenResource() throws Exception {
    String xml = new String( Files.readAllBytes( new File( SYSTEM_DIR + "pentahoServices.spring.xml" ).toPath() ),
      java.nio.charset.StandardCharsets.UTF_8 );
    assertTrue( xml.contains( CsrfTokenResource.class.getName() ) );
    assertTrue( xml.contains( AggregatedCsrfConfiguration.class.getName() ) );
  }
}
