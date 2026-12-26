/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.security.userrole.ws.DefaultUserRoleListWebService;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.mock.web.MockServletContext;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * Checks that a real platform endpoint keeps the wire contract of the previous release: target namespace, service
 * name, port name and operations. The expected values are the ones the endpoint's annotations have always declared.
 */
public class PentahoWSSpringServletContractTest {

  private static final String WSDL_NS = "http://schemas.xmlsoap.org/wsdl/";

  @Test
  public void userRoleListServiceWsdlKeepsItsContract() throws Exception {
    MockServletContext servletContext = new MockServletContext();
    PentahoWSSpringServlet servlet = new PentahoWSSpringServlet() {
      @Override
      protected ApplicationContext getAppContext() {
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBean( "binding", PentahoWebServiceBinding.class, () -> new PentahoWebServiceBinding(
            "/webservices/userRoleListService", new DefaultUserRoleListWebService( mock( IUserRoleListService.class ) ) ) );
        context.refresh();
        return context;
      }

      @Override
      public jakarta.servlet.ServletContext getServletContext() {
        return servletContext;
      }
    };
    servlet.init( new MockServletConfig( servletContext, "jaxwsEndpoint-spring" ) );

    MockHttpServletRequest request =
        new MockHttpServletRequest( servletContext, "GET", "/webservices/userRoleListService" );
    request.setServerName( "localhost" );
    request.setServerPort( 8080 );
    request.setServletPath( "/webservices/userRoleListService" );
    request.setQueryString( "wsdl" );
    request.addParameter( "wsdl", "" );
    MockHttpServletResponse response = new MockHttpServletResponse();
    servlet.service( request, response );
    assertEquals( 200, response.getStatus() );

    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware( true );
    Document wsdl = factory.newDocumentBuilder()
        .parse( new ByteArrayInputStream( response.getContentAsString().getBytes( StandardCharsets.UTF_8 ) ) );
    Element definitions = wsdl.getDocumentElement();

    assertEquals( "http://www.pentaho.org/ws/1.0", definitions.getAttribute( "targetNamespace" ) );
    Element service = (Element) wsdl.getElementsByTagNameNS( WSDL_NS, "service" ).item( 0 );
    assertEquals( "userRoleListService", service.getAttribute( "name" ) );
    Element port = (Element) service.getElementsByTagNameNS( WSDL_NS, "port" ).item( 0 );
    assertEquals( "userRoleListServicePort", port.getAttribute( "name" ) );

    Set<String> operations = new TreeSet<>();
    // Metro may place the portType in an imported document, so read the operations from the binding
    NodeList bindings = wsdl.getElementsByTagNameNS( WSDL_NS, "binding" );
    NodeList ops = ( (Element) bindings.item( 0 ) ).getElementsByTagNameNS( WSDL_NS, "operation" );
    for ( int i = 0; i < ops.getLength(); i++ ) {
      operations.add( ( (Element) ops.item( i ) ).getAttribute( "name" ) );
    }
    assertEquals( new TreeSet<>( Set.of( "getAllRoles", "getAllUsers", "getUserRoleInfo", "getAllRolesForTenant",
        "getAllUsersForTenant" ) ), operations );
  }
}
