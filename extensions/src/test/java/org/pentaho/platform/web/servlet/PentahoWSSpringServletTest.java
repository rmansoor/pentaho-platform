/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.jws.WebMethod;
import jakarta.jws.WebService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.mock.web.MockServletContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PentahoWSSpringServletTest {

  @WebService( serviceName = "AlphaService", portName = "AlphaPort", targetNamespace = "http://test.pentaho.org/alpha" )
  public static class AlphaService {
    private String greeting;

    public void setGreeting( String greeting ) {
      this.greeting = greeting;
    }

    @WebMethod
    public String sayHello( String name ) {
      return greeting + " " + name;
    }
  }

  @WebService( serviceName = "BetaService", portName = "BetaPort", targetNamespace = "http://test.pentaho.org/beta" )
  public static class BetaService {
    @WebMethod
    public int add( int a, int b ) {
      return a + b;
    }
  }

  private MockServletContext servletContext;
  private PentahoWSSpringServlet servlet;

  @BeforeEach
  public void setUp() throws Exception {
    servletContext = new MockServletContext();
    servlet = new PentahoWSSpringServlet() {
      @Override
      protected ApplicationContext getAppContext() {
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBeanDefinition( "alphaBinding", BeanDefinitionBuilder
            .rootBeanDefinition( PentahoWebServiceBinding.class )
            .addPropertyValue( "url", "/webservices/alpha" )
            .addPropertyValue( "service", BeanDefinitionBuilder.rootBeanDefinition( AlphaService.class )
                .addPropertyValue( "greeting", "Hello" ).getBeanDefinition() )
            .getBeanDefinition() );
        context.registerBeanDefinition( "betaBinding", BeanDefinitionBuilder
            .rootBeanDefinition( PentahoWebServiceBinding.class )
            .addPropertyValue( "url", "/webservices/beta" )
            .addPropertyValue( "service", BeanDefinitionBuilder.rootBeanDefinition( BetaService.class )
                .getBeanDefinition() )
            .getBeanDefinition() );
        context.refresh();
        return context;
      }

      @Override
      public jakarta.servlet.ServletContext getServletContext() {
        return servletContext;
      }
    };
    servlet.init( new MockServletConfig( servletContext, "jaxwsEndpoint-spring" ) );
  }

  private MockHttpServletResponse get( String path, String query ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( servletContext, "GET", path );
    request.setServerName( "localhost" );
    request.setServerPort( 8080 );
    request.setServletPath( path );
    request.setQueryString( query );
    request.addParameter( query, "" );
    MockHttpServletResponse response = new MockHttpServletResponse();
    servlet.service( request, response );
    return response;
  }

  @Test
  public void bothBindingsAnswerWsdl() throws Exception {
    MockHttpServletResponse alpha = get( "/webservices/alpha", "wsdl" );
    assertEquals( 200, alpha.getStatus() );
    String alphaWsdl = alpha.getContentAsString();
    assertTrue( alphaWsdl.contains( "targetNamespace=\"http://test.pentaho.org/alpha\"" ), alphaWsdl );
    assertTrue( alphaWsdl.contains( "service name=\"AlphaService\"" ), alphaWsdl );
    assertTrue( alphaWsdl.contains( "operation name=\"sayHello\"" ), alphaWsdl );
    assertTrue( alphaWsdl.contains( "http://localhost:8080/webservices/alpha" ), alphaWsdl );

    MockHttpServletResponse beta = get( "/webservices/beta", "wsdl" );
    assertEquals( 200, beta.getStatus() );
    String betaWsdl = beta.getContentAsString();
    assertTrue( betaWsdl.contains( "service name=\"BetaService\"" ), betaWsdl );
    assertTrue( betaWsdl.contains( "port name=\"BetaPort\"" ), betaWsdl );
    assertTrue( betaWsdl.contains( "operation name=\"add\"" ), betaWsdl );
  }

  @Test
  public void serviceBeanPropertiesAreInjectedAndInvoked() throws Exception {
    String body = "<?xml version=\"1.0\"?><S:Envelope xmlns:S=\"http://schemas.xmlsoap.org/soap/envelope/\"><S:Body>"
        + "<ns:sayHello xmlns:ns=\"http://test.pentaho.org/alpha\"><arg0>Ada</arg0></ns:sayHello>"
        + "</S:Body></S:Envelope>";
    MockHttpServletRequest request = new MockHttpServletRequest( servletContext, "POST", "/webservices/alpha" );
    request.setServerName( "localhost" );
    request.setServerPort( 8080 );
    request.setServletPath( "/webservices/alpha" );
    request.setContentType( "text/xml;charset=utf-8" );
    request.addHeader( "SOAPAction", "\"\"" );
    request.setContent( body.getBytes( "UTF-8" ) );
    MockHttpServletResponse response = new MockHttpServletResponse();
    servlet.service( request, response );
    assertEquals( 200, response.getStatus(), response.getContentAsString() );
    assertTrue( response.getContentAsString().contains( "Hello Ada" ), response.getContentAsString() );
  }
}
