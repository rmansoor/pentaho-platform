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

import javax.jcr.Repository;

import org.springframework.core.io.Resource;
import org.springframework.extensions.jcr.jackrabbit.RepositoryFactoryBean;

/**
 * The Jackrabbit 2 backend. It hands the work to the same Spring Extensions {@link RepositoryFactoryBean} the platform
 * used before backends existed, so the repository it starts (a Jackrabbit {@code RepositoryImpl}) and its life cycle
 * are unchanged.
 */
public class Jackrabbit2RepositoryBackend implements RepositoryBackend {

  public static final String NAME = RepositoryBackend.JACKRABBIT2;

  private Resource configuration;

  private Resource homeDir;

  private RepositoryFactoryBean factory;

  @Override
  public String getName() {
    return NAME;
  }

  /**
   * @param configuration the Jackrabbit {@code repository.xml}
   */
  public void setConfiguration( Resource configuration ) {
    this.configuration = configuration;
  }

  public Resource getConfiguration() {
    return configuration;
  }

  /**
   * @param homeDir the Jackrabbit repository home directory
   */
  public void setHomeDir( Resource homeDir ) {
    this.homeDir = homeDir;
  }

  public Resource getHomeDir() {
    return homeDir;
  }

  @Override
  public synchronized Repository start() throws Exception {
    if ( factory != null ) {
      throw new IllegalStateException( "The Jackrabbit 2 repository is already started" );
    }
    RepositoryFactoryBean newFactory = createFactory();
    newFactory.setConfiguration( configuration );
    newFactory.setHomeDir( homeDir );
    newFactory.afterPropertiesSet();
    factory = newFactory;
    return (Repository) newFactory.getObject();
  }

  @Override
  public synchronized void stop() throws Exception {
    if ( factory != null ) {
      try {
        factory.destroy();
      } finally {
        factory = null;
      }
    }
  }

  /** Overridable for tests. */
  protected RepositoryFactoryBean createFactory() {
    return new RepositoryFactoryBean();
  }
}
