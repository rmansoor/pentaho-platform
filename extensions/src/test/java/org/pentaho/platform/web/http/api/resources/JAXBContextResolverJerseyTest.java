/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.jettison.JettisonFeature;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The resolver behind Jersey 3's JSON and XML providers, as the platform REST API runs it: the bodies on the wire are
 * the ones 10.1 sent.
 */
public class JAXBContextResolverJerseyTest extends JerseyTest {

  @Path( "/test" )
  public static class TestResource {
    @GET
    @Path( "/settings" )
    @Produces( { MediaType.APPLICATION_JSON } )
    public Response settings() {
      ArrayList<Setting> settings = new ArrayList<Setting>( Arrays.asList( new Setting( "a", "b" ) ) );
      return Response.ok( new JaxbList<Setting>( settings ), MediaType.APPLICATION_JSON ).build();
    }

    @GET
    @Path( "/none" )
    @Produces( { MediaType.APPLICATION_JSON } )
    public JaxbList<Setting> none() {
      return new JaxbList<Setting>( new ArrayList<Setting>() );
    }

    @GET
    @Path( "/setting" )
    @Produces( { MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON } )
    public Setting setting() {
      return new Setting( "a", "b" );
    }

    @GET
    @Path( "/bean" )
    @Produces( { MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON } )
    public JAXBContextResolverTest.Bean bean() {
      JAXBContextResolverTest.Bean b = new JAXBContextResolverTest.Bean();
      b.name = "n";
      b.count = 5;
      b.flag = true;
      b.items = Arrays.asList( new Setting( "a", "b" ) );
      return b;
    }

    @POST
    @Path( "/echo" )
    @Consumes( { MediaType.APPLICATION_JSON } )
    @Produces( { MediaType.APPLICATION_JSON } )
    public JAXBContextResolverTest.Bean echo( JAXBContextResolverTest.Bean bean ) {
      return bean;
    }
  }

  private static org.springframework.context.ApplicationContext emptySpringContext() {
    org.springframework.context.support.GenericApplicationContext context =
      new org.springframework.context.support.GenericApplicationContext();
    context.refresh();
    return context;
  }

  @Override
  protected Application configure() {
    forceSet( TestProperties.CONTAINER_PORT, "0" );
    return new ResourceConfig( TestResource.class, JAXBContextResolver.class, JettisonFeature.class )
      // no Spring context file in this test; give Jersey's Spring bridge an empty one
      .property( "contextConfig", emptySpringContext() );
  }

  private String get( String path, String accept ) {
    Response response = target( path ).request().header( "Accept", accept ).get();
    assertEquals( 200, response.getStatus() );
    return response.readEntity( String.class );
  }

  @Test
  public void jaxbListOfSettings() {
    assertEquals( "{\"Item\":{\"@type\":\"setting\",\"name\":\"a\",\"value\":\"b\"}}",
      get( "test/settings", MediaType.APPLICATION_JSON ) );
    assertEquals( "{}", get( "test/none", MediaType.APPLICATION_JSON ) );
  }

  @Test
  public void settingAsJsonAndXml() {
    assertEquals( "{\"name\":\"a\",\"value\":\"b\"}", get( "test/setting", MediaType.APPLICATION_JSON ) );
    String xml = get( "test/setting", MediaType.APPLICATION_XML );
    assertTrue( xml, xml.endsWith( "<setting><name>a</name><value>b</value></setting>" ) );
  }

  @Test
  public void beanServedOnDemand() {
    assertEquals( "{\"name\":\"n\",\"count\":\"5\",\"flag\":\"true\",\"ratio\":\"0.0\","
      + "\"items\":[{\"name\":\"a\",\"value\":\"b\"}]}", get( "test/bean", MediaType.APPLICATION_JSON ) );
    String xml = get( "test/bean", MediaType.APPLICATION_XML );
    assertTrue( xml, xml.endsWith( "<bean><name>n</name><count>5</count><flag>true</flag><ratio>0.0</ratio>"
      + "<items><name>a</name><value>b</value></items></bean>" ) );
  }

  @Test
  public void readsJsonRequests() {
    String body = "{\"name\":\"n\",\"count\":5,\"flag\":\"true\",\"tags\":[\"x\"],\"items\":{\"name\":\"a\"}}";
    Response response = target( "test/echo" ).request( MediaType.APPLICATION_JSON )
      .post( Entity.entity( body, MediaType.APPLICATION_JSON ) );
    assertEquals( 200, response.getStatus() );
    assertEquals( "{\"name\":\"n\",\"count\":\"5\",\"flag\":\"true\",\"ratio\":\"0.0\",\"tags\":[\"x\"],"
      + "\"items\":[{\"name\":\"a\"}]}", response.readEntity( String.class ) );
  }
}
