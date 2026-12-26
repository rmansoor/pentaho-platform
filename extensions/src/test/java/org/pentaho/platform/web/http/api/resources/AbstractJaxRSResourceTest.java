/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Which media type a platform resource answers with, and the accepted types it hands to content generators. The
 * expected values are what the 10.1 class did on Jersey 1.19.1 for the same Accept headers.
 */
public class AbstractJaxRSResourceTest extends JerseyTest {

  @Path( "/r" )
  public static class TestResource extends AbstractJaxRSResource {
    @GET
    @Path( "/xj" )
    @Produces( { MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON } )
    public String xmlOrJson() {
      return "x";
    }

    @GET
    @Path( "/jx" )
    @Produces( { MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML } )
    public String jsonOrXml() {
      return "x";
    }
  }

  private static class Plain extends AbstractJaxRSResource {
    List<MediaType> accepted() {
      return acceptableMediaTypes;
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
    return new ResourceConfig( TestResource.class )
      // no Spring context file in this test; give Jersey's Spring bridge an empty one
      .property( "contextConfig", emptySpringContext() );
  }

  private String typeFor( String path, String accept ) {
    Response response = target( path ).request().header( "Accept", accept ).get();
    assertEquals( 200, response.getStatus() );
    return response.getMediaType().toString();
  }

  @Test
  public void picksTheSameTypeAsBefore() {
    assertEquals( "application/json", typeFor( "r/xj", "application/json, application/xml" ) );
    assertEquals( "application/json", typeFor( "r/jx", "application/json, application/xml" ) );
    assertEquals( "application/xml", typeFor( "r/xj", "application/xml, application/json" ) );
    assertEquals( "application/xml", typeFor( "r/jx", "application/xml, application/json" ) );
    assertEquals( "application/xml", typeFor( "r/xj", "*/*" ) );
    assertEquals( "application/json", typeFor( "r/jx", "*/*" ) );
    assertEquals( "application/xml",
      typeFor( "r/jx", "application/xml,application/xhtml+xml,text/html;q=0.9,*/*;q=0.8" ) );
  }

  private static List<MediaType> accepted( MediaType... types ) {
    HttpHeaders headers = mock( HttpHeaders.class );
    when( headers.getAcceptableMediaTypes() ).thenReturn( new ArrayList<MediaType>( Arrays.asList( types ) ) );
    Plain resource = new Plain();
    resource.setHttpHeaders( headers );
    return resource.accepted();
  }

  private static void assertType( String type, String subtype, String q, MediaType actual ) {
    assertEquals( type, actual.getType() );
    assertEquals( subtype, actual.getSubtype() );
    assertEquals( q, actual.getParameters().get( "q" ) );
  }

  @Test
  public void browserAcceptPutsHtmlAheadOfXml() {
    // what Webkit sends; 10.1 gave [text/html; q=2.0, application/xml, application/xhtml+xml, */*; q=0.8]
    List<MediaType> types = accepted( MediaType.APPLICATION_XML_TYPE, MediaType.APPLICATION_XHTML_XML_TYPE,
      new MediaType( "text", "html", java.util.Collections.singletonMap( "q", "0.9" ) ),
      new MediaType( "*", "*", java.util.Collections.singletonMap( "q", "0.8" ) ) );
    assertEquals( 4, types.size() );
    assertType( "text", "html", "2.0", types.get( 0 ) );
    assertEquals( 1, types.get( 0 ).getParameters().size() );
    assertType( "application", "xml", null, types.get( 1 ) );
    assertType( "application", "xhtml+xml", null, types.get( 2 ) );
    assertType( "*", "*", "0.8", types.get( 3 ) );
  }

  @Test
  public void otherHeadersAreLeftAlone() {
    List<MediaType> types = accepted( MediaType.TEXT_HTML_TYPE, MediaType.APPLICATION_XML_TYPE );
    assertEquals( Arrays.asList( MediaType.TEXT_HTML_TYPE, MediaType.APPLICATION_XML_TYPE ), types );
    types = accepted( MediaType.APPLICATION_JSON_TYPE, MediaType.APPLICATION_XML_TYPE );
    assertEquals( Arrays.asList( MediaType.APPLICATION_JSON_TYPE, MediaType.APPLICATION_XML_TYPE ), types );
    // the parameters of the html type are kept, and q is set to 2.0
    types = accepted( MediaType.APPLICATION_XML_TYPE,
      new MediaType( "text", "html", java.util.Collections.singletonMap( "level", "1" ) ) );
    assertType( "text", "html", "2.0", types.get( 0 ) );
    assertEquals( "1", types.get( 0 ).getParameters().get( "level" ) );
    assertType( "application", "xml", null, types.get( 1 ) );
  }
}
