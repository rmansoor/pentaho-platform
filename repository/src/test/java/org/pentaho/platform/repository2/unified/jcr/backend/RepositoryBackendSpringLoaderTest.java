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
    assertEquals( RepositoryBackend.JACKRABBIT2, loader.getBackend() );
  }

  /** CWBA-182: the shipped server requires a Spring file; a retired backend stops the start and says what to do. */
  @Test
  public void requiredRefusesJackrabbit2WithTheWayToMoveItsContent() {
    RepositoryBackendSpringLoader loader = loader( "jackrabbit2" );
    loader.setRequired( true );
    DefaultListableBeanFactory beans = jackrabbit2Beans();
    try {
      loader.postProcessBeanFactory( beans );
      org.junit.Assert.fail( "a retired backend must stop the start" );
    } catch ( IllegalStateException expected ) {
      String message = expected.getMessage();
      org.junit.Assert.assertTrue( message, message.contains( "\"jackrabbit2\"" ) );
      org.junit.Assert.assertTrue( message, message.contains( "available: other." ) );
      org.junit.Assert.assertTrue( message, message.contains( "./migrate-repository.sh" ) );
      // CWBA-661: the tool is a separate download
      org.junit.Assert.assertTrue( message, message.contains( "helix-repository-migration-" ) );
      org.junit.Assert.assertTrue( message, message.contains( "set backend=oak" ) );
    }
  }

  @Test
  public void requiredRefusesAnUnknownBackendWithoutTheJackrabbit2Advice() {
    RepositoryBackendSpringLoader loader = loader( "nosuch" );
    loader.setRequired( true );
    try {
      loader.postProcessBeanFactory( jackrabbit2Beans() );
      org.junit.Assert.fail( "an unknown backend must stop the start" );
    } catch ( IllegalStateException expected ) {
      org.junit.Assert.assertTrue( expected.getMessage(), expected.getMessage().contains( "\"nosuch\"" ) );
      org.junit.Assert.assertFalse( expected.getMessage(), expected.getMessage().contains( "migrate-repository" ) );
    }
  }

  @Test
  public void requiredStillLoadsAnAvailableBackend() {
    RepositoryBackendSpringLoader loader = loader( "other" );
    loader.setRequired( true );
    DefaultListableBeanFactory beans = jackrabbit2Beans();
    loader.postProcessBeanFactory( beans );
    assertEquals( "other", beans.getBean( "storage" ) );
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
