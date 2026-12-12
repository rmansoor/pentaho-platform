/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend;

import org.junit.Test;
import org.springframework.core.io.Resource;
import org.springframework.extensions.jcr.jackrabbit.RepositoryFactoryBean;

import javax.jcr.Repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Moved from RepositoryBackendFactoryBeanTest with the backend (CWBA-182). */
public class Jackrabbit2RepositoryBackendTest {

  @Test
  public void jackrabbit2BackendHandsItsSettingsToTheSpringFactory() throws Exception {
    Resource configuration = mock( Resource.class );
    Resource homeDir = mock( Resource.class );
    Repository repository = mock( Repository.class );
    RepositoryFactoryBean springFactory = mock( RepositoryFactoryBean.class );
    when( springFactory.getObject() ).thenReturn( repository );
    Jackrabbit2RepositoryBackend backend = new Jackrabbit2RepositoryBackend() {
      @Override protected RepositoryFactoryBean createFactory() {
        return springFactory;
      }
    };
    backend.setConfiguration( configuration );
    backend.setHomeDir( homeDir );

    assertSame( repository, backend.start() );
    verify( springFactory ).setConfiguration( configuration );
    verify( springFactory ).setHomeDir( homeDir );
    verify( springFactory ).afterPropertiesSet();

    try {
      backend.start();
      fail( "expected a second start to fail" );
    } catch ( IllegalStateException expected ) {
      // started once only
    }

    backend.stop();
    backend.stop();
    verify( springFactory ).destroy();
    assertEquals( "jackrabbit2", backend.getName() );
  }
}
