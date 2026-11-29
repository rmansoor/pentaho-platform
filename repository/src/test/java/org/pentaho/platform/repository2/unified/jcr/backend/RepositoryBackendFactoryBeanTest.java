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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;

import javax.jcr.Repository;

import org.junit.Test;
import org.springframework.core.io.Resource;
import org.springframework.extensions.jcr.jackrabbit.RepositoryFactoryBean;

public class RepositoryBackendFactoryBeanTest {

  private static RepositoryBackend backend( String name, Repository repository ) throws Exception {
    RepositoryBackend b = mock( RepositoryBackend.class );
    when( b.getName() ).thenReturn( name );
    when( b.start() ).thenReturn( repository );
    return b;
  }

  @Test
  public void startsOnlyTheSelectedBackend() throws Exception {
    Repository repository = mock( Repository.class );
    RepositoryBackend jr2 = backend( "jackrabbit2", repository );
    RepositoryBackend oak = backend( "oak", mock( Repository.class ) );
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( jr2, oak ) );
    factory.setBackend( "OAK " );

    factory.afterPropertiesSet();

    verify( oak ).start();
    verify( jr2, never() ).start();
    assertSame( oak.start(), factory.getObject() );
  }

  @Test
  public void defaultsToJackrabbit2() throws Exception {
    Repository repository = mock( Repository.class );
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( backend( "jackrabbit2", repository ) ) );
    factory.setBackend( "  " );

    factory.afterPropertiesSet();

    assertEquals( "jackrabbit2", factory.getBackend() );
    assertSame( repository, factory.getObject() );
    assertEquals( Repository.class, factory.getObjectType() );
    assertTrue( factory.isSingleton() );
  }

  @Test
  public void unknownBackendFailsInsteadOfFallingBack() throws Exception {
    RepositoryBackend jr2 = backend( "jackrabbit2", mock( Repository.class ) );
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( jr2 ) );
    factory.setBackend( "oak" );
    try {
      factory.afterPropertiesSet();
      fail( "expected an unknown backend to fail" );
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "\"oak\"" ) && e.getMessage().contains( "jackrabbit2" ) );
    }
    verify( jr2, never() ).start();
  }

  @Test( expected = IllegalStateException.class )
  public void duplicateNamesFail() throws Exception {
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( backend( "jackrabbit2", mock( Repository.class ) ),
      backend( "JACKRABBIT2", mock( Repository.class ) ) ) );
    factory.afterPropertiesSet();
  }

  @Test( expected = IllegalStateException.class )
  public void backendThatStartsNothingFails() throws Exception {
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( backend( "jackrabbit2", null ) ) );
    factory.afterPropertiesSet();
  }

  @Test
  public void destroyStopsTheSelectedBackendOnce() throws Exception {
    RepositoryBackend jr2 = backend( "jackrabbit2", mock( Repository.class ) );
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( jr2 ) );
    factory.afterPropertiesSet();

    factory.destroy();
    factory.destroy();

    verify( jr2 ).stop();
    assertNull( factory.getObject() );
  }

  @Test
  public void destroyBeforeStartDoesNothing() throws Exception {
    new RepositoryBackendFactoryBean().destroy();
  }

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
