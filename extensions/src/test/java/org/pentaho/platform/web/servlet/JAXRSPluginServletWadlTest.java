/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.server.ServerProperties;
import org.glassfish.jersey.test.DeploymentContext;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.ServletDeploymentContext;
import org.glassfish.jersey.test.TestProperties;
import org.glassfish.jersey.test.grizzly.GrizzlyWebTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerException;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.Test;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.support.GenericApplicationContext;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Runs the plugin servlet at /plugin/reporting/api and requests its WADL.
 */
public class JAXRSPluginServletWadlTest extends JerseyTest {

  static final AtomicReference<String> PLUGIN_SEEN = new AtomicReference<>();

  /** Records which plugin the WADL config was asked for. */
  public static class RecordingWadlConfig extends PentahoWadlGeneratorConfig {
    @Override protected JAXRSPluginServlet getJAXRSPluginServlet() {
      return new JAXRSPluginServlet();
    }

    @Override protected WadlGeneratorConfigDescriptionBuilder getBuilder( String plugin ) {
      PLUGIN_SEEN.set( plugin );
      return null;
    }
  }

  @Path( "ping" )
  public static class PingResource {
    @GET @Produces( MediaType.TEXT_PLAIN )
    public String ping() {
      return "pong";
    }
  }

  @Override
  protected TestContainerFactory getTestContainerFactory() throws TestContainerException {
    return new GrizzlyWebTestContainerFactory();
  }

  @Override
  protected DeploymentContext configureDeployment() {
    forceSet( TestProperties.CONTAINER_PORT, "0" );
    GenericApplicationContext context = new GenericApplicationContext();
    context.registerBeanDefinition( "ping", new RootBeanDefinition( PingResource.class ) );
    context.refresh();
    JAXRSPluginServlet servlet = new JAXRSPluginServlet() {
      @Override protected void configure( org.glassfish.jersey.server.ResourceConfig config ) {
        super.configure( config );
        config.property( ServerProperties.WADL_GENERATOR_CONFIG, RecordingWadlConfig.class.getName() );
      }
    };
    servlet.setApplicationContext( context );
    return ServletDeploymentContext.forServlet( servlet ).servletPath( "/plugin/reporting/api" ).build();
  }

  @Override
  protected Application configure() {
    return new Application();
  }

  @Test
  public void pluginResourceIsServed() {
    assertEquals( "pong", target( "ping" ).request().get( String.class ) );
  }

  @Test
  public void wadlRequestReachesTheWadlConfigWithThePluginId() {
    Response response = target( "application.wadl" ).request().get();
    assertEquals( 200, response.getStatus() );
    assertTrue( response.readEntity( String.class ).contains( "<application" ) );
    assertEquals( "reporting", PLUGIN_SEEN.get() );
  }
}
