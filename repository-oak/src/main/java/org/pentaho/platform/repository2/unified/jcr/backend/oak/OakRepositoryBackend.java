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

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import javax.jcr.Repository;
import javax.sql.DataSource;

import org.apache.jackrabbit.api.JackrabbitRepository;
import org.apache.jackrabbit.oak.Oak;
import org.apache.jackrabbit.oak.jcr.Jcr;
import org.apache.jackrabbit.oak.plugins.document.DocumentNodeStore;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBDocumentNodeStoreBuilder;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBOptions;
import org.apache.jackrabbit.oak.security.internal.SecurityProviderBuilder;
import org.apache.jackrabbit.oak.spi.security.ConfigurationParameters;
import org.apache.jackrabbit.oak.spi.security.SecurityProvider;
import org.apache.jackrabbit.oak.spi.security.user.UserConfiguration;
import org.apache.jackrabbit.oak.spi.security.user.UserConstants;
import org.pentaho.platform.repository2.unified.jcr.backend.RepositoryBackend;

/**
 * The Jackrabbit Oak backend (CWBA-119): a {@link DocumentNodeStore} on a relational database, with documents and
 * binaries both stored through the given {@link DataSource} (PostgreSQL, Oracle, SQL Server, MySQL, DB2; H2 and Derby
 * for tests).
 * <p>
 * Not wired into Pentaho's security yet. The repository runs Oak's default security, so Pentaho ACLs, magic ACEs and
 * the Spring Security login bridge do not apply (CWBA-120, CWBA-121). Do not select it on a server with real data.
 */
public class OakRepositoryBackend implements RepositoryBackend {

  public static final String NAME = "oak";

  /**
   * Where Jackrabbit 2 keeps users and groups, so where Pentaho's are after a migration. Oak's own defaults
   * (/home/users, /home/groups) would make Oak reject every migrated user (OakConstraint0029).
   */
  public static final String JACKRABBIT2_USERS_PATH = "/rep:security/rep:authorizables/rep:users";

  public static final String JACKRABBIT2_GROUPS_PATH = "/rep:security/rep:authorizables/rep:groups";

  private String usersPath = JACKRABBIT2_USERS_PATH;

  private String groupsPath = JACKRABBIT2_GROUPS_PATH;

  private DataSource dataSource;

  private String tablePrefix = "";

  private int clusterId;

  private DocumentNodeStore nodeStore;

  private Repository repository;

  @Override
  public String getName() {
    return NAME;
  }

  /**
   * @param dataSource the database holding the repository's tables (created on first start)
   */
  public void setDataSource( DataSource dataSource ) {
    this.dataSource = dataSource;
  }

  /**
   * @param tablePrefix prepended to Oak's table names, so the repository can share a schema; empty by default
   */
  public void setTablePrefix( String tablePrefix ) {
    this.tablePrefix = tablePrefix == null ? "" : tablePrefix.trim();
  }

  /**
   * @param clusterId this server's cluster node id; 0 (the default) lets Oak pick a free one
   */
  public void setClusterId( int clusterId ) {
    if ( clusterId < 0 ) {
      throw new IllegalArgumentException( "clusterId must be 0 (automatic) or positive" );
    }
    this.clusterId = clusterId;
  }

  /**
   * @param usersPath the folder Oak keeps users under; defaults to Jackrabbit 2's
   */
  public void setUsersPath( String usersPath ) {
    this.usersPath = requirePath( usersPath, "usersPath" );
  }

  /**
   * @param groupsPath the folder Oak keeps groups under; defaults to Jackrabbit 2's
   */
  public void setGroupsPath( String groupsPath ) {
    this.groupsPath = requirePath( groupsPath, "groupsPath" );
  }

  private static String requirePath( String path, String name ) {
    if ( path == null || !path.trim().startsWith( "/" ) ) {
      throw new IllegalArgumentException( name + " must be an absolute path" );
    }
    return path.trim();
  }

  /** Oak's default security, with users and groups where Pentaho keeps them. */
  SecurityProvider securityProvider() {
    return SecurityProviderBuilder.newBuilder().with( ConfigurationParameters.of( UserConfiguration.NAME,
      ConfigurationParameters.of( UserConstants.PARAM_USER_PATH, usersPath, UserConstants.PARAM_GROUP_PATH,
        groupsPath ) ) ).build();
  }

  @Override
  public synchronized Repository start() throws Exception {
    if ( nodeStore != null ) {
      throw new IllegalStateException( "The Oak repository is already started" );
    }
    if ( dataSource == null ) {
      throw new IllegalStateException( "The Oak backend needs a dataSource" );
    }
    RDBOptions options = new RDBOptions().tablePrefix( tablePrefix );
    RDBDocumentNodeStoreBuilder builder =
      RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder().setRDBConnection( dataSource, options );
    if ( clusterId > 0 ) {
      builder.setClusterId( clusterId );
    }
    DocumentNodeStore store = builder.build();
    try {
      repository = new Jcr( new Oak( store ) ).with( securityProvider() ).createRepository();
    } catch ( RuntimeException | Error e ) {
      store.dispose();
      throw e;
    }
    nodeStore = store;
    return repository;
  }

  @Override
  public synchronized void stop() {
    try {
      if ( repository instanceof JackrabbitRepository ) {
        ( (JackrabbitRepository) repository ).shutdown();
      }
    } finally {
      repository = null;
      if ( nodeStore != null ) {
        try {
          nodeStore.dispose();
        } finally {
          nodeStore = null;
        }
      }
    }
  }
}
