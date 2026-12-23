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

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.core.Ordered;

/**
 * Selects the repository backend's Spring beans by the {@code backend} setting of repository.spring.properties
 * (CWBA-124). repository.spring.xml defines the Jackrabbit 2 beans; a backend that needs others (Oak: its repository,
 * transaction managers, session holders, user role DAO setup) ships them in its own jar, and this loads that file
 * so its beans replace the Jackrabbit 2 ones of the same name.
 * <p>
 * Spring cannot choose an imported file by a Pentaho setting, so this does it as a bean factory post-processor: it
 * runs after Pentaho's placeholder configurer has resolved {@code backend}, and before any bean is created.
 */
public class RepositoryBackendSpringLoader implements BeanFactoryPostProcessor, Ordered {

  private static final Log logger = LogFactory.getLog( RepositoryBackendSpringLoader.class );

  private String backend = RepositoryBackend.JACKRABBIT2;

  private Map<String, String> configurations = Collections.emptyMap();

  private boolean required;

  /** @param backend the selected backend's name ({@code jackrabbit2} by default) */
  public void setBackend( String backend ) {
    if ( backend != null && !backend.trim().isEmpty() ) {
      this.backend = backend.trim();
    }
  }

  /** @param configurations backend name to the Spring file with its beans (backends with none are left out) */
  public void setConfigurations( Map<String, String> configurations ) {
    this.configurations = configurations == null ? Collections.emptyMap() : new HashMap<>( configurations );
  }

  /**
   * @param required true when every backend must have a Spring file here: a backend without one is refused at start
   *                 instead of keeping this file's own beans (CWBA-182: the server ships Oak only)
   */
  public void setRequired( boolean required ) {
    this.required = required;
  }

  public String getBackend() {
    return backend;
  }

  @Override
  public void postProcessBeanFactory( ConfigurableListableBeanFactory beanFactory ) throws BeansException {
    String location = configurations.get( backend );
    if ( location == null ) {
      if ( required ) {
        throw new IllegalStateException( unavailable( backend, configurations.keySet() ) );
      }
      return;
    }
    if ( !( beanFactory instanceof BeanDefinitionRegistry ) ) {
      throw new IllegalStateException( "Cannot load the beans of repository backend " + backend );
    }
    logger.info( "Repository backend " + backend + ": loading " + location );
    XmlBeanDefinitionReader reader = new XmlBeanDefinitionReader( (BeanDefinitionRegistry) beanFactory );
    reader.setBeanClassLoader( beanFactory.getBeanClassLoader() );
    reader.loadBeanDefinitions( location );
    // the placeholder configurers have run already: resolve the new definitions' placeholders too (re-resolving the
    // others changes nothing)
    for ( org.springframework.beans.factory.config.PlaceholderConfigurerSupport placeholders : beanFactory
      .getBeansOfType( org.springframework.beans.factory.config.PlaceholderConfigurerSupport.class, true, false )
      .values() ) {
      placeholders.postProcessBeanFactory( beanFactory );
    }
  }

  /** Why {@code backend} cannot start, and what to do instead. */
  static String unavailable( String backend, java.util.Set<String> available ) {
    String message = "Repository backend \"" + backend + "\" (backend in pentaho-solutions/system/"
      + "repository.spring.properties) is not available in this release; available: "
      + String.join( ", ", new java.util.TreeSet<>( available ) ) + ".";
    if ( RepositoryBackend.JACKRABBIT2.equalsIgnoreCase( backend ) ) {
      message += " Jackrabbit 2 was retired (CWBA-182). Move its content to Oak: stop the server, back up "
        + "pentaho-solutions/system/jackrabbit and the Jackrabbit 2 database, unzip the migration tool "
        + "(helix-repository-migration-<version>.zip, a separate download) into the server folder and run "
        + "./migrate-repository.sh (migrate-repository.bat on Windows) there, then set backend=oak. To stay on "
        + "Jackrabbit 2, keep running the previous release.";
    }
    return message;
  }

  @Override
  public int getOrder() {
    // after the placeholder configurers (PriorityOrdered), which resolve "backend"
    return Ordered.LOWEST_PRECEDENCE;
  }
}
