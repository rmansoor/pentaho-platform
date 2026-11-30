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

import java.util.Collections;

import org.junit.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.support.GenericXmlApplicationContext;

public class RepositoryBackendSpringLoaderTest {

  private static DefaultListableBeanFactory jackrabbit2Beans() {
    DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    RootBeanDefinition storage = new RootBeanDefinition( String.class );
    storage.getConstructorArgumentValues().addGenericArgumentValue( "jackrabbit2" );
    beans.registerBeanDefinition( "storage", storage );
    return beans;
  }

  private static RepositoryBackendSpringLoader loader( String backend ) {
    RepositoryBackendSpringLoader loader = new RepositoryBackendSpringLoader();
    loader.setBackend( backend );
    loader.setConfigurations( Collections.singletonMap( "other", "classpath:backend-loader/other-backend.spring.xml" ) );
    return loader;
  }

  @Test
  public void theSelectedBackendsBeansReplaceJackrabbit2s() {
    DefaultListableBeanFactory beans = jackrabbit2Beans();
    loader( "other" ).postProcessBeanFactory( beans );
    assertEquals( "other", beans.getBean( "storage" ) );
  }

  @Test
  public void jackrabbit2LoadsNothing() {
    DefaultListableBeanFactory beans = jackrabbit2Beans();
    loader( "jackrabbit2" ).postProcessBeanFactory( beans );
    assertEquals( "jackrabbit2", beans.getBean( "storage" ) );
  }

  @Test
  public void blankMeansJackrabbit2() {
    RepositoryBackendSpringLoader loader = loader( " " );
    assertEquals( Jackrabbit2RepositoryBackend.NAME, loader.getBackend() );
  }

  /** The setting comes through a placeholder, resolved before the loader runs. */
  @Test
  public void selectedThroughAPlaceholderInAContext() {
    GenericXmlApplicationContext context = new GenericXmlApplicationContext( "classpath:backend-loader/context.spring.xml" );
    try {
      assertEquals( "other", context.getBean( "storage" ) );
    } finally {
      context.close();
    }
  }
}
