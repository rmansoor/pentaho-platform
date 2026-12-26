/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.glassfish.jersey.test.DeploymentContext;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.ServletDeploymentContext;
import org.glassfish.jersey.test.TestProperties;
import org.glassfish.jersey.test.grizzly.GrizzlyWebTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerException;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Runs the JAX-RS servlet on Jersey's test container with a Spring context that defines the resources.
 */
public class JAXRSServletSpringTest extends JerseyTest {

  @Path( "hello" )
  public static class HelloResource {
    private String greeting;
    @Context private SecurityContext securityContext;

    public void setGreeting( String greeting ) {
      this.greeting = greeting;
    }

    @GET @Produces( MediaType.TEXT_PLAIN )
    public String hello() {
      return greeting;
    }

    @GET @Path( "security" ) @Produces( MediaType.TEXT_PLAIN )
    public String security() {
      return securityContext.getUserPrincipal() + "/" + securityContext.isSecure() + "/"
        + securityContext.getAuthenticationScheme();
    }

    @GET @Path( "denied" )
    public String denied() {
      throw new AccessDeniedException( "no" );
    }

    @GET @Path( "conflict" )
    public String conflict() {
      throw new WebApplicationException( Response.status( 409 ).entity( "conflict-message" ).build() );
    }

    @GET @Path( "boom" )
    public String boom() {
      throw new IllegalStateException( "boom" );
    }

    @GET @Path( "mime" ) @Produces( { MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON } )
    public String mime() {
      return "{}";
    }
  }

  @Path( "counter" )
  public static class CounterResource {
    private int calls;

    @GET @Produces( MediaType.TEXT_PLAIN )
    public String count() {
      return String.valueOf( ++calls );
    }
  }

  private static ApplicationContext createContext() {
    GenericApplicationContext context = new GenericApplicationContext();
    RootBeanDefinition hello = new RootBeanDefinition( HelloResource.class );
    hello.getPropertyValues().add( "greeting", "hello from spring" );
    context.registerBeanDefinition( "hello", hello );
    RootBeanDefinition counter = new RootBeanDefinition( CounterResource.class );
    counter.setScope( BeanDefinition.SCOPE_PROTOTYPE );
    context.registerBeanDefinition( "counter", counter );
    context.refresh();
    return context;
  }

  @Override
  protected TestContainerFactory getTestContainerFactory() throws TestContainerException {
    return new GrizzlyWebTestContainerFactory();
  }

  @Override
  protected DeploymentContext configureDeployment() {
    forceSet( TestProperties.CONTAINER_PORT, "0" );
    JAXRSServlet servlet = new JAXRSServlet() {
      @Override protected ApplicationContext getAppContext() {
        return createContext();
      }
    };
    return ServletDeploymentContext.forServlet( servlet ).build();
  }

  @Override
  protected Application configure() {
    return new Application();
  }

  @Test
  public void springBeanIsServedWithItsSpringInjectedProperty() {
    Response response = target( "hello" ).request().get();
    assertEquals( 200, response.getStatus() );
    assertEquals( "hello from spring", response.readEntity( String.class ) );
  }

  @Test
  public void springScopeIsHonoured() {
    assertEquals( "1", target( "counter" ).request().get( String.class ) );
    assertEquals( "1", target( "counter" ).request().get( String.class ) );
  }

  // isUserInRole is not exercised: the Grizzly test container does not implement it
  @Test
  public void securityContextReflectsTheServletRequest() {
    assertEquals( "null/false/null", target( "hello/security" ).request().get( String.class ) );
  }

  @Test
  public void accessDeniedBecomesForbidden() {
    assertEquals( 403, target( "hello/denied" ).request().get().getStatus() );
  }

  @Test
  public void webApplicationExceptionKeepsItsStatus() {
    Response response = target( "hello/conflict" ).request().get();
    assertEquals( 409, response.getStatus() );
    assertTrue( response.readEntity( String.class ).contains( "conflict-message" ) );
  }

  @Test
  public void otherExceptionsAreNotMappedToAClientStatus() {
    assertEquals( 500, target( "hello/boom" ).request().get().getStatus() );
  }

  @Test
  public void mimeTypeParameterSelectsTheMediaType() {
    Response response = target( "hello/mime" ).queryParam( "mime-type", "application/json" ).request().get();
    assertEquals( 200, response.getStatus() );
    assertEquals( MediaType.APPLICATION_JSON, response.getMediaType().toString() );
  }

  @Test
  public void wadlIsAvailable() {
    Response response = target( "application.wadl" ).request().get();
    assertEquals( 200, response.getStatus() );
    assertTrue( response.readEntity( String.class ).contains( "<application" ) );
  }
}
