/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.cors;

import org.junit.Test;
import org.springframework.beans.FatalBeanException;
import org.springframework.beans.factory.xml.BeanDefinitionParser;
import org.springframework.beans.factory.xml.NamespaceHandler;
import org.springframework.beans.factory.xml.NamespaceHandlerResolver;
import org.springframework.beans.factory.xml.NamespaceHandlerSupport;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.File;
import java.util.Collection;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class CorsXmlContextTest {

  private static final String SYSTEM_DIR =
    "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/";

  private static GenericApplicationContext load( Properties properties, String... files ) {
    GenericApplicationContext context = new GenericApplicationContext();

    PropertySourcesPlaceholderConfigurer placeholders = new PropertySourcesPlaceholderConfigurer();
    placeholders.setProperties( properties );
    context.addBeanFactoryPostProcessor( placeholders );

    XmlBeanDefinitionReader reader = new XmlBeanDefinitionReader( context );
    reader.setNamespaceHandlerResolver( new TolerantNamespaceHandlerResolver( reader.getNamespaceHandlerResolver() ) );
    for ( String file : files ) {
      reader.loadBeanDefinitions( new FileSystemResource( new File( SYSTEM_DIR + file ) ) );
    }
    context.refresh();
    return context;
  }

  /**
   * The CSRF file also declares GWT-RPC request matchers, which belong to another part of the system and may not be
   * on the class path of every build. This resolver gives those elements a no-op handler when the real one is missing,
   * so that these tests only depend on the CORS beans.
   */
  private static class TolerantNamespaceHandlerResolver implements NamespaceHandlerResolver {
    private static final String GWT_RPC_NAMESPACE = "http://www.pentaho.com/schema/pentaho-gwt-rpc-spring";

    private final NamespaceHandlerResolver delegate;

    TolerantNamespaceHandlerResolver( NamespaceHandlerResolver delegate ) {
      this.delegate = delegate;
    }

    @Override
    public NamespaceHandler resolve( String namespaceUri ) {
      try {
        return delegate.resolve( namespaceUri );
      } catch ( FatalBeanException e ) {
        if ( !GWT_RPC_NAMESPACE.equals( namespaceUri ) ) {
          throw e;
        }
        NamespaceHandler handler = new NamespaceHandlerSupport() {
          @Override
          public void init() {
            BeanDefinitionParser parser = ( element, parserContext ) -> null;
            registerBeanDefinitionParser( "system-gwt-rpc-request-matcher", parser );
            registerBeanDefinitionParser( "plugin-gwt-rpc-request-matcher", parser );
          }
        };
        handler.init();
        return handler;
      }
    }
  }

  @Test
  public void testCorsContextLoadsWithDefaults() {
    try ( GenericApplicationContext context = load( new Properties(), "applicationContext-spring-security-cors.xml" ) ) {
      assertTrue( context.getBean( "corsFilter" ) instanceof CorsRequestSetFilter );

      AggregatedCorsConfiguration aggregate = context.getBean( "aggregatedCorsConfiguration",
        AggregatedCorsConfiguration.class );
      assertFalse( aggregate.isEnabled() );

      Collection<CorsRequestSetConfiguration> sets =
        context.getBeansOfType( CorsRequestSetConfiguration.class ).values();
      assertEquals( 1, sets.size() );

      CorsRequestSetConfiguration root = sets.iterator().next();
      assertEquals( "root", root.getName() );
      assertTrue( root.isAbstract() );
      assertEquals( java.util.Arrays.asList( "GET", "HEAD", "POST" ), root.getAllowedMethods() );
      assertEquals( Boolean.TRUE, root.getAllowCredentials() );
      assertTrue( root.getAllowedOrigins().isEmpty() );
    }
  }

  @Test
  public void testCorsContextHonorsProperties() {
    Properties properties = new Properties();
    properties.setProperty( "system.cors-requests-allowed", "true" );
    properties.setProperty( "system.cors-requests-allowed-domains", "http://a.example.com, http://b.example.com" );
    properties.setProperty( "system.cors-root-config-is-abstract", "false" );

    try ( GenericApplicationContext context = load( properties, "applicationContext-spring-security-cors.xml" ) ) {
      // The list of request sets is filled by the Pentaho system's published beans, which this context lacks.
      AggregatedCorsConfiguration aggregate = new AggregatedCorsConfiguration();
      aggregate.setRequestSetConfigurations(
        new java.util.ArrayList<>( context.getBeansOfType( CorsRequestSetConfiguration.class ).values() ) );
      assertTrue( aggregate.isEnabled() );

      MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/x" );
      assertEquals( java.util.Arrays.asList( "http://a.example.com", "http://b.example.com" ),
        aggregate.getCorsConfiguration( request ).getAllowedOrigins() );
    }
  }

  @Test
  public void testCsrfTokenEndpointSetExposesTokenHeaders() {
    try ( GenericApplicationContext context = load( new Properties(),
      "applicationContext-spring-security-cors.xml", "applicationContext-spring-security-csrf.xml" ) ) {

      CorsRequestSetConfiguration tokenSet = null;
      for ( CorsRequestSetConfiguration set : context.getBeansOfType( CorsRequestSetConfiguration.class ).values() ) {
        if ( !"root".equals( set.getName() ) ) {
          tokenSet = set;
        }
      }
      assertNotNull( tokenSet );

      assertEquals( java.util.Arrays.asList( "X-CSRF-HEADER", "X-CSRF-PARAM", "X-CSRF-TOKEN" ),
        tokenSet.getExposedHeaders() );
      assertEquals( java.util.Arrays.asList( "GET" ), tokenSet.getAllowedMethods() );
      assertEquals( Boolean.TRUE, tokenSet.getAllowCredentials() );

      assertTrue( tokenSet.getRequestMatcher().test( new MockHttpServletRequest( "GET", "/api/csrf/token" ) ) );
      assertFalse( tokenSet.getRequestMatcher().test( new MockHttpServletRequest( "GET", "/api/other" ) ) );
    }
  }
}
