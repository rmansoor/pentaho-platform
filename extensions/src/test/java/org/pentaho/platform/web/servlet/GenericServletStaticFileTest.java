/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.servlet;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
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

    java.io.ByteArrayOutputStream file = new java.io.ByteArrayOutputStream();
    file.write( js.getBytes( java.nio.charset.StandardCharsets.UTF_8 ) );
    new GenericServlet().writeStaticFile( req, res, "/my-plugin/app.js", file, false );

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

  /**
   * A 304 for a 1 MB file the server has cached: the tag is hashed once, then each revalidation only compares it.
   * Prints the timings for the test plan; the bound is loose so a slow build machine doesn't fail it.
   */
  @Test
  public void aOneMegabyteCachedFileIsRevalidatedWithoutHashingItAgain() throws Exception {
    byte[] mb = new byte[ 1 << 20 ];
    new java.util.Random( 1230 ).nextBytes( mb );
    java.io.ByteArrayOutputStream cached = new java.io.ByteArrayOutputStream();
    cached.write( mb );
    GenericServlet servlet = new GenericServlet();
    HttpServletRequest first = mock( HttpServletRequest.class );
    jakarta.servlet.http.HttpServletResponse res = mock( jakarta.servlet.http.HttpServletResponse.class );
    when( res.getOutputStream() ).thenReturn( into( new java.io.ByteArrayOutputStream() ) );
    java.util.Map<String, String> headers = new java.util.HashMap<>();
    org.mockito.Mockito.doAnswer( a -> headers.put( a.getArgument( 0 ), a.getArgument( 1 ) ) ).when( res )
      .setHeader( org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString() );

    long t0 = System.nanoTime();
    servlet.writeStaticFile( first, res, "/my-plugin/big.js", cached, true );
    long firstNanos = System.nanoTime() - t0;
    String tag = headers.get( "ETag" );

    HttpServletRequest again = mock( HttpServletRequest.class );
    when( again.getHeader( "If-None-Match" ) ).thenReturn( tag );
    jakarta.servlet.http.HttpServletResponse notModified = mock( jakarta.servlet.http.HttpServletResponse.class );
    int rounds = 1000;
    for ( int i = 0; i < 200; i++ ) { // warm up
      servlet.writeStaticFile( again, notModified, "/my-plugin/big.js", cached, true );
    }
    long t1 = System.nanoTime();
    for ( int i = 0; i < rounds; i++ ) {
      servlet.writeStaticFile( again, notModified, "/my-plugin/big.js", cached, true );
    }
    double perRevalidation = ( System.nanoTime() - t1 ) / 1e3 / rounds;
    org.mockito.Mockito.verify( notModified, org.mockito.Mockito.atLeastOnce() )
      .setStatus( jakarta.servlet.http.HttpServletResponse.SC_NOT_MODIFIED );
    org.mockito.Mockito.verify( notModified, org.mockito.Mockito.never() ).getOutputStream();

    long t2 = System.nanoTime();
    for ( int i = 0; i < 50; i++ ) {
      servlet.writeStaticFile( again, notModified, "/my-plugin/big.js", cached, false );
    }
    double uncached = ( System.nanoTime() - t2 ) / 1e3 / 50;
    System.out.printf( "CWBA-1230 timing, 1 MB: first request (hash) %.2f ms; 304 for a cached copy %.1f us;"
      + " 304 for a file that isn't cached (hash each time) %.2f ms%n", firstNanos / 1e6, perRevalidation, uncached / 1e3 );
    assertTrue( "a 304 for a cached copy took " + perRevalidation + " us", perRevalidation < 2_000 );
  }
}
