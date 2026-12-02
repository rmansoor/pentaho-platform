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

  private String backend = Jackrabbit2RepositoryBackend.NAME;

  private Map<String, String> configurations = Collections.emptyMap();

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

  public String getBackend() {
    return backend;
  }

  @Override
  public void postProcessBeanFactory( ConfigurableListableBeanFactory beanFactory ) throws BeansException {
    String location = configurations.get( backend );
    if ( location == null ) {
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

  @Override
  public int getOrder() {
    // after the placeholder configurers (PriorityOrdered), which resolve "backend"
    return Ordered.LOWEST_PRECEDENCE;
  }
}
