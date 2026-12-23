/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.function.Supplier;

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.plugin.services.pipelines.SpoonRuns;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

public class KettleRunHandOverFilterTest {

  /** CWDI-327: while runs stay in the server, Carte runs them, and each start is still recorded. */
  @Test
  @SuppressWarnings( "unchecked" )
  public void whileRunsStayInTheServerCarteAnswersAndTheStartIsRecorded() throws Exception {
    SpoonRuns runs = mock( SpoonRuns.class );
    when( runs.handsOver() ).thenReturn( false );
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/kettle/startExec/" );
    req.setPathInfo( "/startExec/" );
    req.addParameter( "name", "Rows" );
    req.addParameter( "id", "1" );
    MockFilterChain chain = new MockFilterChain();

    new KettleRunHandOverFilter( runs ).doFilter( req, new MockHttpServletResponse(), chain );

    assertNotNull( "Carte answers the call", chain.getRequest() );
    ArgumentCaptor<Supplier<Map<String, String>>> query = ArgumentCaptor.forClass( Supplier.class );
    verify( runs ).recordServerRun( eq( "/startExec/" ), query.capture() );
    assertEquals( "Rows", query.getValue().get().get( "name" ) );
    verify( runs, never() ).answer( anyString(), any(), any() );
  }
}
