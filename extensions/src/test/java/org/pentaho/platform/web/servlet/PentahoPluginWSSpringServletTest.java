/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.jws.WebMethod;
import jakarta.jws.WebService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.IPlatformPlugin;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.mock.web.MockServletContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PentahoPluginWSSpringServletTest {

  /** Records the thread context class loader in force when Spring creates the bean. */
  public static final List<ClassLoader> CREATED_WITH = new ArrayList<>();

  @WebService( serviceName = "PluginService", portName = "PluginPort",
      targetNamespace = "http://test.pentaho.org/plugin" )
  public static class PluginService {
    public PluginService() {
      CREATED_WITH.add( Thread.currentThread().getContextClassLoader() );
    }

    @WebMethod
    public String ping() {
      return "pong";
    }
  }

  @TempDir
  Path pluginDir;

  private MockedStatic<PentahoSystem> pentahoSystem;
  private MockServletContext servletContext;
  private ClassLoader pluginClassLoader;
  private AtomicInteger contextLoads;
  private ClassLoader loaderSeenByContext;
  private PentahoPluginWSSpringServlet servlet;

  @BeforeEach
  public void setUp() throws Exception {
    CREATED_WITH.clear();
    pluginClassLoader = new ClassLoader( getClass().getClassLoader() ) { };
    Files.write( pluginDir.resolve( "plugin.ws.spring.xml" ), ( "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        + "<beans xmlns=\"http://www.springframework.org/schema/beans\"\n"
        + "       xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n"
        + "       xsi:schemaLocation=\"http://www.springframework.org/schema/beans "
        + "http://www.springframework.org/schema/beans/spring-beans.xsd\">\n"
        + "  <bean class=\"org.pentaho.platform.web.servlet.PentahoWebServiceBinding\">\n"
        + "    <property name=\"url\" value=\"/webservices/plugins/myplugin/ping\"/>\n"
        + "    <property name=\"service\"><bean class=\"" + PluginService.class.getName() + "\"/></property>\n"
        + "  </bean>\n</beans>\n" ).getBytes( StandardCharsets.UTF_8 ) );

    IPlatformPlugin plugin = mock( IPlatformPlugin.class );
    when( plugin.getId() ).thenReturn( "myplugin" );
    when( plugin.getSourceDescription() ).thenReturn( "myplugin" );
    GenericApplicationContext pluginContext = mock( GenericApplicationContext.class );
    when( pluginContext.getClassLoader() ).thenReturn( pluginClassLoader );
    IApplicationContext applicationContext = mock( IApplicationContext.class );
    when( applicationContext.getSolutionPath( "system/myplugin" ) ).thenReturn( pluginDir.toString() );

    pentahoSystem = org.mockito.Mockito.mockStatic( PentahoSystem.class );
    pentahoSystem.when( () -> PentahoSystem.getApplicationContext() ).thenReturn( applicationContext );
    pentahoSystem.when( () -> PentahoSystem.get( eq( IPlatformPlugin.class ), any(), any( Map.class ) ) )
        .thenReturn( plugin );
    pentahoSystem.when( () -> PentahoSystem.get( eq( GenericApplicationContext.class ), any(), any( Map.class ) ) )
        .thenReturn( pluginContext );

    servletContext = new MockServletContext();
    contextLoads = new AtomicInteger();
    servlet = new PentahoPluginWSSpringServlet() {
      @Override
      protected org.springframework.context.ApplicationContext getAppContext( String pluginPath,
                                                                             ClassLoader classLoader ) {
        contextLoads.incrementAndGet();
        loaderSeenByContext = Thread.currentThread().getContextClassLoader();
        return super.getAppContext( pluginPath, classLoader );
      }

      @Override
      public jakarta.servlet.ServletContext getServletContext() {
        return servletContext;
      }
    };
    servlet.init( new MockServletConfig( servletContext, "jaxwsPluginEndpoint-spring" ) );
  }

  @AfterEach
  public void tearDown() {
    pentahoSystem.close();
  }

  private MockHttpServletResponse getWsdl() throws Exception {
    String path = "/pentaho/webservices/plugins/myplugin/ping";
    MockHttpServletRequest request = new MockHttpServletRequest( servletContext, "GET", path );
    request.setContextPath( "/pentaho" );
    request.setServerName( "localhost" );
    request.setServerPort( 8080 );
    request.setServletPath( "/webservices/plugins/myplugin/ping" );
    request.setQueryString( "wsdl" );
    request.addParameter( "wsdl", "" );
    MockHttpServletResponse response = new MockHttpServletResponse();
    servlet.service( request, response );
    return response;
  }

  @Test
  public void pluginContextIsLoadedWithThePluginClassLoaderAndServesWsdl() throws Exception {
    MockHttpServletResponse response = getWsdl();
    assertEquals( 200, response.getStatus(), response.getContentAsString() );
    String wsdl = response.getContentAsString();
    assertTrue( wsdl.contains( "service name=\"PluginService\"" ), wsdl );
    assertTrue( wsdl.contains( "operation name=\"ping\"" ), wsdl );

    assertSame( pluginClassLoader, loaderSeenByContext );
    assertEquals( 1, CREATED_WITH.size() );
    assertSame( pluginClassLoader, CREATED_WITH.get( 0 ) );
    assertNotNull( servlet.getAdapters() );
    assertEquals( 1, servlet.getAdapters().size() );
  }

  @Test
  public void threadContextClassLoaderIsRestoredAfterLoading() throws Exception {
    ClassLoader before = Thread.currentThread().getContextClassLoader();
    getWsdl();
    assertSame( before, Thread.currentThread().getContextClassLoader() );
  }

  @Test
  public void delegateIsCachedPerRequestUri() throws Exception {
    getWsdl();
    getWsdl();
    getWsdl();
    assertEquals( 1, contextLoads.get() );
    assertEquals( 1, CREATED_WITH.size() );
  }
}
