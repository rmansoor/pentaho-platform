/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pentaho.pdi.ws.IRepositorySyncWebService;
import com.pentaho.pdi.ws.RepositorySyncException;
import com.pentaho.pdi.ws.RepositorySyncStatus;
import org.junit.Test;

/** CWBA-885: /webservices/repositorySync is core's endpoint; the work is the Pipelines runtime plugin's. */
public class PipelinesRepositorySyncTest {

  @Test
  public void withoutThePluginASyncIsRefusedAndALogoutIsHarmless() {
    PipelinesRepositorySync endpoint = new PipelinesRepositorySync( () -> null );
    try {
      endpoint.sync( "repo", "http://localhost:8080/pentaho" );
      fail( "no plugin, no sync" );
    } catch ( RepositorySyncException e ) {
      assertEquals( PipelinesRepositorySync.NOT_INSTALLED, e.getMessage() );
    }
    endpoint.logout();
  }

  @Test
  public void withThePluginCallsArePassedOn() throws Exception {
    IRepositorySyncWebService service = mock( IRepositorySyncWebService.class );
    RepositorySyncStatus status = mock( RepositorySyncStatus.class );
    when( service.sync( "repo", "url" ) ).thenReturn( status );
    PipelinesRepositorySync endpoint = new PipelinesRepositorySync( () -> service );
    assertSame( status, endpoint.sync( "repo", "url" ) );
    endpoint.logout();
    verify( service ).logout();
  }
}
