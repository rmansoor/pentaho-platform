/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.gwt.rpc;

import com.google.gwt.user.client.rpc.RemoteService;
import com.google.gwt.user.client.rpc.SerializationException;
import com.google.gwt.user.server.rpc.SerializationPolicy;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs a real GWT-RPC request payload through the gwt-servlet-jakarta classes (decode, invoke, encode),
 * with only the target resolution and the serialization policy supplied by the test.
 */
public class GwtRpcEndToEndTest {

  public interface EchoService extends RemoteService {
    String echo( String value );
  }

  public static class EchoTarget {
    public String echo( String value ) {
      return "echo:" + value;
    }
  }

  private static class PermissiveSerializationPolicy extends SerializationPolicy {
    @Override public boolean shouldDeserializeFields( Class<?> clazz ) {
      return true;
    }

    @Override public boolean shouldSerializeFields( Class<?> clazz ) {
      return true;
    }

    @Override public void validateDeserialize( Class<?> clazz ) throws SerializationException {
    }

    @Override public void validateSerialize( Class<?> clazz ) throws SerializationException {
    }
  }

  private static class TestGwtRpc extends AbstractGwtRpc {
    private final EchoTarget echoTarget = new EchoTarget();

    TestGwtRpc( HttpServletRequest request ) {
      super( request );
    }

    @Override protected Object resolveTarget() {
      return echoTarget;
    }

    @Override protected SerializationPolicy loadSerializationPolicy( String moduleContextPath, String strongName ) {
      return new PermissiveSerializationPolicy();
    }
  }

  private static HttpServletRequest rpcRequest( String payload ) throws Exception {
    byte[] body = payload.getBytes( StandardCharsets.UTF_8 );
    ByteArrayInputStream in = new ByteArrayInputStream( body );
    ServletInputStream sis = new ServletInputStream() {
      @Override public int read() {
        return in.read();
      }

      @Override public boolean isFinished() {
        return in.available() == 0;
      }

      @Override public boolean isReady() {
        return true;
      }

      @Override public void setReadListener( ReadListener readListener ) {
        throw new UnsupportedOperationException();
      }
    };
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( "POST" );
    when( request.getContextPath() ).thenReturn( "/pentaho" );
    when( request.getContentType() ).thenReturn( "text/x-gwt-rpc; charset=utf-8" );
    when( request.getCharacterEncoding() ).thenReturn( "UTF-8" );
    when( request.getContentLength() ).thenReturn( body.length );
    when( request.getInputStream() ).thenReturn( sis );
    return request;
  }

  @Test
  public void testRequestReachesTargetAndResponseIsEncoded() throws Exception {
    // GWT-RPC v7: version, flags, string table size, strings..., then module base, strong name, service,
    // method, parameter count, parameter type, parameter value (all string-table indexes).
    String payload = "7|0|6|http://localhost:8080/pentaho/mantle/|0123456789ABCDEF|"
      + EchoService.class.getName() + "|echo|java.lang.String|hello|1|2|3|4|1|5|6|";

    TestGwtRpc rpc = new TestGwtRpc( rpcRequest( payload ) );

    assertNotNull( rpc.getRequest() );
    assertEquals( "echo", rpc.getRequest().getMethod().getName() );

    String response = rpc.invoke();

    assertTrue( response, response.startsWith( "//OK[" ) );
    assertTrue( response, response.contains( "echo:hello" ) );
  }
}
