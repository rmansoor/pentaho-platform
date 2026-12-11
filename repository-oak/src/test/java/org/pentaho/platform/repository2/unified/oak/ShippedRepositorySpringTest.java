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

import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.RepositoryBackendSpringLoader;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.TypedStringValue;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.beans.factory.xml.DefaultNamespaceHandlerResolver;
import org.springframework.beans.factory.xml.NamespaceHandler;
import org.springframework.beans.factory.xml.NamespaceHandlerResolver;
import org.springframework.beans.factory.xml.ParserContext;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.io.FileSystemResource;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.File;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * CWBA-182: the repository.spring.xml the server ships (assemblies/pentaho-solutions) runs Oak only. Reads the bean
 * definitions and runs the backend loader as the server does; creates no repository.
 */
public class ShippedRepositorySpringTest {

  private static final File SHIPPED = new File(
    "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/repository.spring.xml" );

  /** The shipped bean definitions. Pentaho's own tags (pen:publish) need the platform's classes: skipped here. */
  private static DefaultListableBeanFactory definitions() {
    assertTrue( "shipped file at " + SHIPPED.getAbsolutePath(), SHIPPED.isFile() );
    DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    XmlBeanDefinitionReader reader = new XmlBeanDefinitionReader( beans );
    NamespaceHandlerResolver spring = new DefaultNamespaceHandlerResolver( beans.getBeanClassLoader() );
    NamespaceHandler skip = new NamespaceHandler() {
      @Override public void init() {
      }

      @Override public BeanDefinition parse( Element element, ParserContext parserContext ) {
        // a stand-in, for tags nested in a property (pen:list); a top-level one is not registered
        return new RootBeanDefinition( Object.class );
      }

      @Override public BeanDefinitionHolder decorate( Node source, BeanDefinitionHolder definition,
                                                      ParserContext parserContext ) {
        return definition;
      }
    };
    reader.setNamespaceHandlerResolver( uri -> uri.contains( "pentaho" ) ? skip : spring.resolve( uri ) );
    reader.loadBeanDefinitions( new FileSystemResource( SHIPPED ) );
    return beans;
  }

  /** The shipped definitions with "backend" set as given (null: no line), after the server's loader has run. */
  private static DefaultListableBeanFactory start( String backend ) {
    DefaultListableBeanFactory beans = definitions();
    Properties settings = new Properties();
    if ( backend != null ) {
      settings.setProperty( "repository.backend", backend );
    }
    PropertySourcesPlaceholderConfigurer placeholders = new PropertySourcesPlaceholderConfigurer();
    placeholders.setProperties( settings );
    placeholders.setIgnoreUnresolvablePlaceholders( true );
    placeholders.postProcessBeanFactory( beans );
    // by name: looking up by type would load every bean's class, and most are not on this module's classpath
    String loader = java.util.Arrays.stream( beans.getBeanDefinitionNames() )
      .filter( name -> RepositoryBackendSpringLoader.class.getName().equals( type( beans, name ) ) )
      .findFirst().orElseThrow( () -> new AssertionError( "no RepositoryBackendSpringLoader in the shipped file" ) );
    ( (RepositoryBackendSpringLoader) beans.getBean( loader ) ).postProcessBeanFactory( beans );
    return beans;
  }

  private static String type( DefaultListableBeanFactory beans, String name ) {
    return beans.getBeanDefinition( name ).getBeanClassName();
  }

  private static void assertOak( DefaultListableBeanFactory beans ) {
    assertEquals( "oak", ( (TypedStringValue) beans.getBeanDefinition( "jcrRepository" ).getPropertyValues()
      .get( "backend" ) ).getValue() );
    assertEquals( "org.pentaho.platform.repository2.unified.jcr.backend.oak.transaction.OakTransactionManager",
      type( beans, "jcrTransactionManager" ) );
  }

  @Test
  public void oakStartsOak() {
    assertOak( start( "oak" ) );
  }

  /** A repository.spring.properties from before Oak has no backend line: that now means Oak. */
  @Test
  public void noBackendLineMeansOak() {
    assertOak( start( null ) );
  }

  @Test
  public void jackrabbit2IsRefusedWithTheWayToMoveItsContent() {
    try {
      start( "jackrabbit2" );
      fail( "the shipped server must not start on Jackrabbit 2" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "./migrate-repository.sh" ) );
      assertTrue( expected.getMessage(), expected.getMessage().contains( "available: oak." ) );
    }
  }

  /** Inner beans (the old backend list) are not bean definitions of their own: read the file. */
  @Test
  public void noJackrabbit2BackendIsDefined() throws Exception {
    String xml = new String( java.nio.file.Files.readAllBytes( SHIPPED.toPath() ),
      java.nio.charset.StandardCharsets.UTF_8 );
    assertTrue( "the shipped file still defines a Jackrabbit 2 backend",
      !xml.contains( "Jackrabbit2RepositoryBackend" ) );
  }
}
