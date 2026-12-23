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

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/** CWBA-826: the repository refusing the caller is a 403 with a plain sentence that names nothing. */
public class RepositoryAccessDeniedMapperTest {

  @Test
  public void aRefusalIsAPlain403() {
    Response r = new RepositoryAccessDeniedMapper().toResponse(
      new UnifiedRepositoryAccessDeniedException( "This user is not allowed to access the ETC folder in JCR: /etc/pdi/databases" ) );
    assertEquals( 403, r.getStatus() );
    assertEquals( RepositoryAccessDeniedMapper.MESSAGE, r.getEntity() );
    assertEquals( "text/plain", String.valueOf( r.getMediaType() ) );
    assertFalse( String.valueOf( r.getEntity() ).contains( "/etc" ) );
  }

  @Test
  public void itIsFoundByThePlatformsPackageScan() {
    // JAXRSApplication scans org.pentaho for @Provider classes
    assertNotNull( RepositoryAccessDeniedMapper.class.getAnnotation( Provider.class ) );
  }
}
