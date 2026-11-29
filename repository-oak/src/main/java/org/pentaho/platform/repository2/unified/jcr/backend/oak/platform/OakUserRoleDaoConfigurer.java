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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import org.pentaho.platform.security.userroledao.jackrabbit.AbstractJcrBackedUserRoleDao;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Puts Pentaho's user and role DAOs on Oak (CWBA-121): every JCR-backed user role DAO in the context gets the
 * {@link OakUserManagerProvider}, without redefining the DAO beans.
 */
public class OakUserRoleDaoConfigurer implements BeanPostProcessor {

  private final OakUserManagerProvider provider = new OakUserManagerProvider();

  @Override
  public Object postProcessBeforeInitialization( Object bean, String beanName ) {
    if ( bean instanceof AbstractJcrBackedUserRoleDao ) {
      ( (AbstractJcrBackedUserRoleDao) bean ).setUserManagerProvider( provider );
    }
    return bean;
  }

  @Override
  public Object postProcessAfterInitialization( Object bean, String beanName ) {
    return bean;
  }
}
