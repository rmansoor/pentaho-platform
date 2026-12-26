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



package org.pentaho.platform.engine.core.system.objfac.spring;

import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.objfac.StandaloneSpringPentahoObjectFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.support.AbstractApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;

/**
 * When added as a bean to a Spring context this class will register the ApplicationContext as a
 * StandaloneSpringPentahoObjectFactory with the PentahoSystem.
 * <p/>
 * User: nbaker Date: 3/31/13
 */
public class ApplicationContextPentahoSystemRegisterer implements ApplicationContextAware, BeanFactoryPostProcessor,
  PriorityOrdered {

  @Override
  public void setApplicationContext( ApplicationContext applicationContext ) throws BeansException {
    safeAddBeanScopePostProcessors( applicationContext );
    StandaloneSpringPentahoObjectFactory objFact = StandaloneSpringPentahoObjectFactory.getInstance(
      applicationContext );

    PentahoSystem.registerObjectFactory( objFact );
    PublishedBeanRegistry.registerFactory( applicationContext );
  }

  @Override
  public void postProcessBeanFactory( ConfigurableListableBeanFactory configurableListableBeanFactory )
    throws BeansException {
    // Nothing to do: the OSGi service barriers that used to be set up here are gone (no OSGi in Helix).
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  protected void safeAddBeanScopePostProcessors( ApplicationContext appCtx ) {

    if( appCtx != null && appCtx instanceof AbstractApplicationContext ) {

      boolean beanScopePostProcessorExists = false;

      for( BeanFactoryPostProcessor bfpp : ( ( AbstractApplicationContext ) appCtx ).getBeanFactoryPostProcessors() ) {
        beanScopePostProcessorExists |= ( bfpp != null && bfpp instanceof PentahoBeanScopeValidatorPostProcessor );
      }

      if( !beanScopePostProcessorExists ){

        ( ( AbstractApplicationContext ) appCtx ).addBeanFactoryPostProcessor(
            new PentahoBeanScopeValidatorPostProcessor() );
      }
    }
  }
}
