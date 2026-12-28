/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-1230: a plugin's static files are revalidated by ETag, so an upgrade's new JS is served. */
public class GenericServletStaticFileTest {

  private static jakarta.servlet.ServletOutputStream into( java.io.ByteArrayOutputStream body ) {
    return new jakarta.servlet.ServletOutputStream() {
      @Override
      public boolean isReady() {
        return true;
      }

      @Override
      public void setWriteListener( jakarta.servlet.WriteListener listener ) {
      }

      @Override
      public void write( int b ) {
        body.write( b );
      }
    };
  }

  /** One request for /my-plugin/app.js with the given If-None-Match; answers status, ETag and body. */
  private String[] get( String ifNoneMatch, String js ) throws Exception {
    HttpServletRequest req = mock( HttpServletRequest.class );
    when( req.getHeader( "If-None-Match" ) ).thenReturn( ifNoneMatch );
    jakarta.servlet.http.HttpServletResponse res = mock( jakarta.servlet.http.HttpServletResponse.class );
    java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
    org.mockito.Mockito.lenient().when( res.getOutputStream() ).thenReturn( into( body ) );
    java.util.Map<String, String> headers = new java.util.HashMap<>();
    org.mockito.Mockito.doAnswer( a -> headers.put( a.getArgument( 0 ), a.getArgument( 1 ) ) ).when( res )
      .setHeader( org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString() );
    int[] status = { 200 };
    org.mockito.Mockito.lenient().doAnswer( a -> status[ 0 ] = a.getArgument( 0 ) ).when( res )
      .setStatus( org.mockito.ArgumentMatchers.anyInt() );

    new GenericServlet().writeStaticFile( req, res, "/my-plugin/app.js",
      js.getBytes( java.nio.charset.StandardCharsets.UTF_8 ) );

    assertEquals( "no-cache", headers.get( "Cache-Control" ) );
    return new String[] { String.valueOf( status[ 0 ] ), headers.get( "ETag" ),
      body.toString( java.nio.charset.StandardCharsets.UTF_8 ) };
  }

  @Test
  public void anUpgradedPluginsNewJsIsServedToABrowserThatHadTheOld() throws Exception {
    String[] first = get( null, "console.log('1.0.0')" );
    assertEquals( "200", first[ 0 ] );
    assertEquals( "console.log('1.0.0')", first[ 2 ] );

    // the browser asks again with what it has: nothing changed, so no body
    String[] again = get( first[ 1 ], "console.log('1.0.0')" );
    assertEquals( "304", again[ 0 ] );
    assertEquals( first[ 1 ], again[ 1 ] );
    assertEquals( "", again[ 2 ] );

    // after the upgrade, the same address has new bytes: the browser's tag no longer matches
    String[] upgraded = get( first[ 1 ], "console.log('1.1.0')" );
    assertEquals( "200", upgraded[ 0 ] );
    assertEquals( "console.log('1.1.0')", upgraded[ 2 ] );
    assertFalse( first[ 1 ].equals( upgraded[ 1 ] ) );
  }
}
