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

/**
 * A storage engine for the Pentaho repository: it starts and stops the JCR {@link Repository} the rest of the platform
 * works against. {@link RepositoryBackendFactoryBean} picks one by {@link #getName() name}, so the engine can change
 * (Jackrabbit 2 today, Oak next) without changing the beans that use the repository.
 * <p>
 * Implementations are configured as Spring beans and must not start anything until {@link #start()}.
 */
public interface RepositoryBackend {

  /** Jackrabbit 2's name; its backend lives in pentaho-platform-repository-jackrabbit2 since CWBA-182. */
  String JACKRABBIT2 = "jackrabbit2";

  /**
   * @return the name this backend is selected by, such as {@code jackrabbit2}; compared ignoring case
   */
  String getName();

  /**
   * Starts the repository. Called once.
   *
   * @return the running repository
   * @throws Exception if it cannot start
   */
  Repository start() throws Exception;

  /**
   * Stops the repository started by {@link #start()}. Called once, when the application context closes; does nothing
   * if the repository was never started.
   *
   * @throws Exception if it cannot stop cleanly
   */
  void stop() throws Exception;
}
