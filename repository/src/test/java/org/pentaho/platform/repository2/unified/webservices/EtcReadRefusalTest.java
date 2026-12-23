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

package org.pentaho.platform.repository2.unified.webservices;

import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-826: a user who isn't an administrator reading under /etc is refused with the repository's access-denied
 * exception, which the REST API answers with a 403, not with a plain RuntimeException that became a 500 page.
 */
public class EtcReadRefusalTest {

  @After
  public void tearDown() {
    PentahoSystem.clearObjectFactory();
  }

  @Test
  public void aNonAdministratorReadingUnderEtcIsRefusedAsAccessDenied() {
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( false );
    PentahoSystem.registerObject( policy );
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    DefaultUnifiedRepositoryWebService service = new DefaultUnifiedRepositoryWebService( repo );

    assertThrows( UnifiedRepositoryAccessDeniedException.class, () -> service.getFile( "/etc/pdi/databases" ) );
    assertThrows( UnifiedRepositoryAccessDeniedException.class, () -> service.getFile( "/etc/pdi/databases/Warehouse.kdb" ) );
    verify( repo, never() ).getFile( anyString() );
  }
}
