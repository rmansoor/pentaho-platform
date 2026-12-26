/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.request;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A request wrapper whose body can be read any number of times.
 * <p>
 * The body is buffered on the first read of {@link #getInputStream()} or {@link #getReader()}; each following call
 * replays it from the start. For url-encoded form posts, the parameters of the query string and of the body stay
 * available, whether they are asked for before or after the body is read.
 * <p>
 * When the request has no character encoding, UTF-8 is used to decode the body and the query string.
 */
public class MultiReadHttpServletRequestWrapper extends HttpServletRequestWrapper {

  private static final String FORM_CONTENT_TYPE = "application/x-www-form-urlencoded";

  private byte[] body;
  private Map<String, String[]> parameters;

  public MultiReadHttpServletRequestWrapper( HttpServletRequest request ) {
    super( request );
  }

  /**
   * Wraps the given request, unless it is already re-readable.
   */
  public static MultiReadHttpServletRequestWrapper wrap( HttpServletRequest request ) {
    if ( request instanceof MultiReadHttpServletRequestWrapper ) {
      return (MultiReadHttpServletRequestWrapper) request;
    }
    return new MultiReadHttpServletRequestWrapper( request );
  }

  // region Body
  private synchronized byte[] getBody() throws IOException {
    if ( body == null ) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      InputStream in = super.getInputStream();
      byte[] buffer = new byte[ 4096 ];
      int read;
      while ( ( read = in.read( buffer ) ) != -1 ) {
        out.write( buffer, 0, read );
      }
      body = out.toByteArray();
    }
    return body;
  }

  @Override
  public ServletInputStream getInputStream() throws IOException {
    return new CachedServletInputStream( getBody() );
  }

  @Override
  public BufferedReader getReader() throws IOException {
    return new BufferedReader( new InputStreamReader( getInputStream(), getCharset() ) );
  }

  private Charset getCharset() {
    String encoding = getCharacterEncoding();
    if ( encoding != null ) {
      try {
        return Charset.forName( encoding );
      } catch ( IllegalArgumentException e ) {
        // Fall through to the default.
      }
    }
    return StandardCharsets.UTF_8;
  }
  // endregion

  // region Parameters
  private boolean isFormPost() {
    String contentType = getContentType();
    return "POST".equalsIgnoreCase( getMethod() )
      && contentType != null
      && contentType.toLowerCase( Locale.ROOT ).startsWith( FORM_CONTENT_TYPE );
  }

  private synchronized Map<String, String[]> getParameters() {
    if ( parameters == null ) {
      if ( !isFormPost() ) {
        parameters = super.getParameterMap();
      } else {
        try {
          byte[] bytes = getBody();
          if ( bytes.length == 0 ) {
            // The container may have consumed the body to read the parameters already.
            parameters = super.getParameterMap();
          } else {
            Map<String, List<String>> map = new LinkedHashMap<>();
            Charset charset = getCharset();
            parse( getQueryString(), charset, map );
            parse( new String( bytes, StandardCharsets.ISO_8859_1 ), charset, map );

            Map<String, String[]> result = new LinkedHashMap<>();
            map.forEach( ( name, values ) -> result.put( name, values.toArray( new String[ 0 ] ) ) );
            parameters = Collections.unmodifiableMap( result );
          }
        } catch ( IOException e ) {
          throw new UncheckedIOException( e );
        }
      }
    }
    return parameters;
  }

  private static void parse( String encoded, Charset charset, Map<String, List<String>> into ) {
    if ( encoded == null || encoded.isEmpty() ) {
      return;
    }
    for ( String pair : encoded.split( "&" ) ) {
      if ( pair.isEmpty() ) {
        continue;
      }
      int index = pair.indexOf( '=' );
      String name = decode( index < 0 ? pair : pair.substring( 0, index ), charset );
      String value = index < 0 ? "" : decode( pair.substring( index + 1 ), charset );
      into.computeIfAbsent( name, k -> new ArrayList<>() ).add( value );
    }
  }

  private static String decode( String value, Charset charset ) {
    // Body text is held as ISO-8859-1 so that each char is one byte; re-decode to the real charset after unescaping.
    byte[] raw = URLDecoder.decode( value.replace( "+", "%20" ), StandardCharsets.ISO_8859_1 )
      .getBytes( StandardCharsets.ISO_8859_1 );
    return new String( raw, charset );
  }

  @Override
  public String getParameter( String name ) {
    String[] values = getParameters().get( name );
    return values == null || values.length == 0 ? null : values[ 0 ];
  }

  @Override
  public String[] getParameterValues( String name ) {
    String[] values = getParameters().get( name );
    return values == null ? null : values.clone();
  }

  @Override
  public Map<String, String[]> getParameterMap() {
    return getParameters();
  }

  @Override
  public Enumeration<String> getParameterNames() {
    return Collections.enumeration( getParameters().keySet() );
  }
  // endregion

  private static class CachedServletInputStream extends ServletInputStream {
    private final ByteArrayInputStream input;
    private ReadListener readListener;
    private boolean finished;

    CachedServletInputStream( byte[] bytes ) {
      this.input = new ByteArrayInputStream( bytes );
    }

    @Override
    public boolean isFinished() {
      return finished;
    }

    @Override
    public boolean isReady() {
      return true;
    }

    @Override
    public void setReadListener( ReadListener readListener ) {
      if ( readListener == null ) {
        throw new NullPointerException( "readListener" );
      }
      this.readListener = readListener;
      try {
        if ( input.available() > 0 ) {
          readListener.onDataAvailable();
        } else {
          finished = true;
          readListener.onAllDataRead();
        }
      } catch ( IOException e ) {
        readListener.onError( e );
      }
    }

    @Override
    public int read() throws IOException {
      int value = input.read();
      if ( value == -1 && !finished ) {
        finished = true;
        if ( readListener != null ) {
          readListener.onAllDataRead();
        }
      }
      return value;
    }

    @Override
    public int read( byte[] b, int off, int len ) throws IOException {
      int count = input.read( b, off, len );
      if ( count == -1 && !finished ) {
        finished = true;
        if ( readListener != null ) {
          readListener.onAllDataRead();
        }
      }
      return count;
    }
  }
}
