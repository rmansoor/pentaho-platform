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

package org.pentaho.platform.repository2.unified.oak;

import static org.junit.Assert.assertEquals;

import java.util.Collections;

import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.RepositoryBackendSpringLoader;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;

/**
 * CWBA-124: backend=oak loads repository-oak.spring.xml over Pentaho's repository.spring.xml, and its beans replace
 * the Jackrabbit 2 ones by name. Bean definitions only; nothing is started.
 */
public class OakBackendSelectionTest {

  private static DefaultListableBeanFactory select( String backend ) {
    DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    new XmlBeanDefinitionReader( beans ).loadBeanDefinitions( "classpath:repository.spring.xml" );
    RepositoryBackendSpringLoader loader = new RepositoryBackendSpringLoader();
    loader.setBackend( backend );
    loader.setConfigurations( Collections.singletonMap( "oak", "classpath:repository-oak.spring.xml" ) );
    loader.postProcessBeanFactory( beans );
    return beans;
  }

  private static String type( DefaultListableBeanFactory beans, String name ) {
    return beans.getBeanDefinition( name ).getBeanClassName();
  }

  @Test
  public void oakReplacesTheJackrabbit2Beans() {
    DefaultListableBeanFactory beans = select( "oak" );
    assertEquals( "org.pentaho.platform.repository2.unified.jcr.backend.oak.transaction.OakTransactionManager",
      type( beans, "jcrTransactionManager" ) );
    assertEquals( "org.pentaho.platform.repository2.unified.jcr.backend.oak.transaction.OakTransactionManager",
      type( beans, "jcrAdminTransactionManager" ) );
    assertEquals( "org.springframework.extensions.jcr.support.GenericSessionHolderProvider",
      type( beans, "jcrAdminSessionHolderProvider" ) );
    assertEquals( "oak", ( (org.springframework.beans.factory.config.TypedStringValue) beans.getBeanDefinition(
      "jcrRepository" ).getPropertyValues().get( "backend" ) ).getValue() );
  }

  @Test
  public void jackrabbit2KeepsItsBeans() {
    DefaultListableBeanFactory beans = select( "jackrabbit2" );
    assertEquals( false, type( beans, "jcrTransactionManager" ).contains( ".oak." ) );
  }
}
