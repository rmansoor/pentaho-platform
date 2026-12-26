/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.servlet.ServletContainer;
import org.glassfish.jersey.test.DeploymentContext;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.ServletDeploymentContext;
import org.glassfish.jersey.test.TestProperties;
import org.glassfish.jersey.test.grizzly.GrizzlyWebTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenantManager;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.pentaho.platform.web.http.api.resources.services.UserRoleDaoService;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * An unknown tenant answers 404 with the plain-text body "Tenant not found.", as on 10.1.
 */
public class UserRoleDaoResourceNotFoundTest extends JerseyTest {

  /** Created per request, as the platform declares the resource (Spring request scope). */
  @Path( "/userroledao/" )
  public static class PerRequestResource extends UserRoleDaoResource {
    public PerRequestResource() {
      super( mock( IRoleAuthorizationPolicyRoleBindingDao.class ), mock( ITenantManager.class ),
        new ArrayList<String>(), "Administrator", mock( UserRoleDaoService.class ) );
    }
  }

  private static org.springframework.context.ApplicationContext emptySpringContext() {
    org.springframework.context.support.GenericApplicationContext context =
      new org.springframework.context.support.GenericApplicationContext();
    context.refresh();
    return context;
  }

  @Override
  protected TestContainerFactory getTestContainerFactory() {
    // the resource takes the servlet request and response by @Context
    return new GrizzlyWebTestContainerFactory();
  }

  @Override
  protected DeploymentContext configureDeployment() {
    forceSet( TestProperties.CONTAINER_PORT, "0" );
    return ServletDeploymentContext.forServlet( new ServletContainer( (ResourceConfig) configure() ) ).build();
  }

  @Override
  protected Application configure() {
    return new ResourceConfig( PerRequestResource.class )
      // no Spring context file in this test; give Jersey's Spring bridge an empty one
      .property( "contextConfig", emptySpringContext() );
  }

  @Test
  public void unknownTenantIsNotFound() {
    Response response = target( "userroledao/assignAllRolesToUser" ).queryParam( "tenant", "nowhere" )
      .queryParam( "userName", "joe" ).request().put( Entity.text( "" ) );
    String body = response.readEntity( String.class );
    assertEquals( body, 404, response.getStatus() );
    assertEquals( body, MediaType.TEXT_PLAIN_TYPE, response.getMediaType() );
    assertEquals( "Tenant not found.", body );
  }
}
