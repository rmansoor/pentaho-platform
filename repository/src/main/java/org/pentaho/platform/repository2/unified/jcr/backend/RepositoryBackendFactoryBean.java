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

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import javax.jcr.Repository;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.InitializingBean;

/**
 * Provides the platform's JCR {@link Repository} (the {@code jcrRepository} bean) from the {@link RepositoryBackend}
 * named by {@link #setBackend(String) backend}, which defaults to {@value Jackrabbit2RepositoryBackend#NAME}. Only the
 * selected backend is started; an unknown name stops the context from starting rather than falling back.
 * <p>
 * The repository is stopped when the application context closes.
 */
public class RepositoryBackendFactoryBean implements FactoryBean<Repository>, InitializingBean, DisposableBean {

  private static final Log logger = LogFactory.getLog( RepositoryBackendFactoryBean.class );

  private String backend = Jackrabbit2RepositoryBackend.NAME;

  private List<RepositoryBackend> backends = new ArrayList<>();

  private RepositoryBackend selected;

  private Repository repository;

  /**
   * @param backend the name of the backend to start; blank means the default
   */
  public void setBackend( String backend ) {
    this.backend = backend == null || backend.trim().isEmpty() ? Jackrabbit2RepositoryBackend.NAME : backend.trim();
  }

  public String getBackend() {
    return backend;
  }

  /**
   * @param backends the backends that can be selected; none is started unless selected
   */
  public void setBackends( List<RepositoryBackend> backends ) {
    this.backends = backends == null ? new ArrayList<>() : new ArrayList<>( backends );
  }

  @Override
  public void afterPropertiesSet() throws Exception {
    selected = select();
    logger.info( "Starting the repository with the \"" + selected.getName() + "\" backend" );
    repository = selected.start();
    if ( repository == null ) {
      throw new IllegalStateException( "Repository backend \"" + selected.getName() + "\" started no repository" );
    }
  }

  RepositoryBackend select() {
    List<RepositoryBackend> matches =
      backends.stream().filter( b -> b.getName() != null && b.getName().equalsIgnoreCase( backend ) )
        .collect( Collectors.toList() );
    if ( matches.size() == 1 ) {
      return matches.get( 0 );
    }
    String available = backends.stream().map( RepositoryBackend::getName ).collect( Collectors.joining( ", " ) );
    throw new IllegalStateException( matches.isEmpty()
      ? "No repository backend named \"" + backend + "\"; available: " + available
      : "More than one repository backend named \"" + backend + "\"" );
  }

  @Override
  public Repository getObject() {
    return repository;
  }

  @Override
  public Class<?> getObjectType() {
    return Repository.class;
  }

  @Override
  public boolean isSingleton() {
    return true;
  }

  @Override
  public void destroy() throws Exception {
    if ( selected != null ) {
      try {
        selected.stop();
      } finally {
        selected = null;
        repository = null;
      }
    }
  }
}
