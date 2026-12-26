/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.gwt.rpc.matcher;

import org.junit.Test;
import org.pentaho.platform.web.http.security.csrf.AggregatedCsrfConfiguration;
import org.pentaho.platform.web.http.security.csrf.CsrfGateFilter;
import org.pentaho.platform.web.http.security.csrf.CsrfRequestSetConfigurationBean;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/**
 * The gate of our CSRF layer with a GWT-RPC request set: only the listed service methods need a token. The method
 * name of a test request is read from its {@code X-Test-Rpc-Method} header, in place of a real GWT-RPC body.
 */
public class CsrfGwtRpcGateTest {

  private static int post( CsrfGateFilter gate, String method, MockHttpSession session ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/ws/gwt/unifiedRepository" );
    request.addHeader( "X-Test-Rpc-Method", method );
    request.setSession( session );
    MockHttpServletResponse response = new MockHttpServletResponse();
    gate.doFilter( request, response, new MockFilterChain() );
    return response.getStatus();
  }

  @Test
  public void testOnlyListedRpcMethodsNeedAToken() throws Exception {
    SystemGwtRpcRequestMatcher matcher = spy( new SystemGwtRpcRequestMatcher( "^/ws/gwt/unifiedRepository\\b.*",
      Arrays.asList( "deleteFile", "copyFile" ), null ) );
    doAnswer( invocation -> ( (MockHttpServletRequest) invocation.getArgument( 0 ) ).getHeader( "X-Test-Rpc-Method" ) )
      .when( matcher ).getRpcMethodName( any() );

    AggregatedCsrfConfiguration configuration = new AggregatedCsrfConfiguration();
    configuration.setEnabled( true );
    configuration.setRequestSetConfigurations( Collections.singletonList(
      new CsrfRequestSetConfigurationBean( matcher ) ) );
    CsrfGateFilter gate = new CsrfGateFilter( configuration );

    MockHttpSession session = new MockHttpSession();
    assertEquals( 403, post( gate, "deleteFile", session ) );
    assertEquals( 403, post( gate, "copyFile", session ) );
    assertEquals( 200, post( gate, "getFile", session ) );
  }
}
