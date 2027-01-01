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



package org.pentaho.platform.engine.services.connection.datasource.dbcp;

import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.data.DBDatasourceServiceException;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISystemSessions;
import org.pentaho.platform.engine.services.messages.Messages;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.naming.InitialContext;
import javax.naming.NamingException;
import javax.sql.DataSource;
import java.util.List;
import java.util.Locale;

public abstract class BaseDatasourceService implements IDBDatasourceService {
  private static final Log log = LogFactory.getLog( BaseDatasourceService.class );
  ICacheManager cacheManager;

  public BaseDatasourceService() {
    cacheManager = getCacheManager();
    // if no cache manager implementation is available we'll use the simple one
  }

  /**
   * This method clears the JNDI DS cache. The need exists because after a JNDI connection edit the old DS must be
   * removed from the cache.
   * 
   */
  public void clearCache() {
    cacheManager.removeRegionCache( IDBDatasourceService.JDBC_DATASOURCE );
  }

  /**
   * This method clears the JNDI DS cache. The need exists because after a JNDI connection edit the old DS must be
   * removed from the cache.
   * 
   */
  public void clearDataSource( String dsName ) {
    cacheManager.removeFromRegionCache( IDBDatasourceService.JDBC_DATASOURCE, dsName );
  }

  public DataSource getDataSource( String dsName ) throws DBDatasourceServiceException {
    if ( isServerDatabase( dsName, serverDatabaseNames() ) && !callerMayUseServerDatabases() ) {
      throw new DBDatasourceServiceException( Messages.getInstance().getErrorString(
        "DatasourceService.ERROR_0004_SERVER_DATABASE", dsName ) ); //$NON-NLS-1$
    }
    DataSource dataSource = null;
    if ( cacheManager != null ) {
      if ( !cacheManager.cacheEnabled( IDBDatasourceService.JDBC_DATASOURCE ) ) {
        cacheManager.addCacheRegion( IDBDatasourceService.JDBC_DATASOURCE );
      }
      Object foundDs = cacheManager.getFromRegionCache( IDBDatasourceService.JDBC_DATASOURCE, dsName );
      if ( foundDs != null ) {
        // The cache is shared by every caller and keyed by name only: it keeps pools, not permissions. A cached data
        // source is returned only to a caller who can still read the connection; anyone else gets what the name
        // means without the repository: a container (JNDI) data source of that name, or an error.
        if ( callerMayUse( dsName ) ) {
          dataSource = (DataSource) foundDs;
        } else {
          dataSource = getJndiDataSource( dsName );
        }
      } else {
        dataSource = retrieve( dsName );
      }
    }
    return dataSource;
  }

  /**
   * Whether the current caller may use the connection called {@code dsName}: true when the repository's data source
   * service returns it for the caller (its read permission applies there). A name the caller can't read, and any
   * failure, is false. Without a data source service there are no repository connections, so nothing to check.
   */
  protected boolean callerMayUse( String dsName ) {
    IDatasourceMgmtService mgmt;
    try {
      mgmt = getDatasourceMgmtService();
    } catch ( RuntimeException e ) {
      log.debug( "No data source service; a cached data source is not returned", e );
      return false;
    }
    if ( mgmt == null ) {
      return true;
    }
    try {
      return mgmt.getDatasourceByName( dsName ) != null;
    } catch ( Exception e ) {
      log.debug( "The caller's connection could not be read; a cached data source is not returned", e );
      return false;
    }
  }

  /**
   * The server's own databases (the {@code system-datasources} setting in pentaho.xml), which content can't resolve
   * by name. The built-in list when the setting isn't read yet.
   */
  static List<String> serverDatabaseNames() {
    List<String> names = PentahoSystem.getSystemDatasourcesList();
    return names == null || names.isEmpty() ? PentahoSystem.DEFAULT_SYSTEM_DATASOURCES : names;
  }

  /** Whether {@code dsName} names one of {@code serverDatabases}, in any case and with or without a JNDI prefix. */
  static boolean isServerDatabase( String dsName, List<String> serverDatabases ) {
    if ( dsName == null ) {
      return false;
    }
    String name = plainName( dsName );
    for ( String s : serverDatabases ) {
      if ( s != null && !s.isBlank() && name.equals( plainName( s ) ) ) {
        return true;
      }
    }
    return false;
  }

  /** "java:comp/env/jdbc/Hibernate", "jdbc/HIBERNATE " and "hibernate" alike. */
  private static String plainName( String name ) {
    String n = name.trim().toLowerCase( Locale.ROOT );
    String before;
    do {
      before = n;
      for ( String prefix : SERVER_DATABASE_PREFIXES ) {
        if ( n.startsWith( prefix ) ) {
          n = n.substring( prefix.length() );
        }
      }
      n = n.replaceAll( "^/+", "" ).replaceAll( "/+$", "" ).trim();
    } while ( !n.equals( before ) );
    return n;
  }

  private static final List<String> SERVER_DATABASE_PREFIXES = List.of( "java:comp/env/", "java:/comp/env/",
    "java:global/", "java:app/", "java:module/", "java:", "comp/env/", "jdbc/" );

  /**
   * Whether the caller may resolve the server's own databases: the platform itself (no user on the thread, or one
   * of its system sessions), or a user with a role in the {@code system-datasources-roles} setting.
   */
  protected boolean callerMayUseServerDatabases() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    if ( session == null ) {
      return true;
    }
    try {
      ISystemSessions systemSessions = PentahoSystem.get( ISystemSessions.class, (String) null, null );
      if ( systemSessions != null && systemSessions.isSystem( session ) ) {
        return true;
      }
    } catch ( RuntimeException e ) {
      log.debug( "System sessions can't be told apart here", e );
    }
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if ( auth == null || auth.getAuthorities() == null ) {
      return false;
    }
    List<String> roles = PentahoSystem.getSystemDatasourcesRolesList();
    if ( roles == null || roles.isEmpty() ) {
      roles = PentahoSystem.DEFAULT_SYSTEM_DATASOURCES_ROLES;
    }
    for ( GrantedAuthority a : auth.getAuthorities() ) {
      if ( a != null && roles.contains( a.getAuthority() ) ) {
        return true;
      }
    }
    return false;
  }

  /**
   * This should have been abstract, but changes to this API at a point release is not advised.
   * @param name name of JNDI reference
   * @return DataSource
   * @throws DBDatasourceServiceException
   */
  protected DataSource retrieve( String name ) throws DBDatasourceServiceException {
    return null;
  }

  /**
   * This should have been abstract, but changes to this API at a point release is not advised.
   *
   * @param databaseConnection
   * @return
   * @throws DBDatasourceServiceException
   */
  public DataSource resolveDatabaseConnection( IDatabaseConnection databaseConnection )
      throws DBDatasourceServiceException {
    return null;
  }


  protected DataSource getJndiDataSource( final String dsName ) throws DBDatasourceServiceException {
    return PooledDatasourceHelper.getJndiDataSource( dsName );
  }

  /**
   * Since JNDI is supported different ways in different app servers, it's nearly impossible to have a ubiquitous
   * way to look up a datasource. This method is intended to hide all the lookups that may be required to find a
   * jndi name, and return the actual bound name.
   * 
   * @param dsName
   *          The Datasource name (like SampleData)
   * @return The bound DS name if it is bound in JNDI (like "jdbc/SampleData")
   * @throws DBDatasourceServiceException
   */
  public String getDSBoundName( final String dsName ) throws DBDatasourceServiceException {
    try {
      InitialContext ctx = new InitialContext();
      Object lkup = null;
      NamingException firstNe = null;
      String rtn = dsName;
      // First, try what they ask for...
      try {
        lkup = ctx.lookup( rtn );
        if ( lkup != null ) {
          return rtn;
        }
      } catch ( NamingException ignored ) {
        firstNe = ignored;
      }
      try {
        // Needed this for Jboss
        rtn = "java:" + dsName; //$NON-NLS-1$
        lkup = ctx.lookup( rtn );
        if ( lkup != null ) {
          return rtn;
        }
      } catch ( NamingException ignored ) {
        //ignored
      }
      try {
        // Tomcat
        rtn = "java:comp/env/jdbc/" + dsName; //$NON-NLS-1$
        lkup = ctx.lookup( rtn );
        if ( lkup != null ) {
          return rtn;
        }
      } catch ( NamingException ignored ) {
        //ignored
      }
      try {
        // Others?
        rtn = "jdbc/" + dsName; //$NON-NLS-1$
        lkup = ctx.lookup( rtn );
        if ( lkup != null ) {
          return rtn;
        }
      } catch ( NamingException ignored ) {
        //ignored
      }
      if ( firstNe != null ) {
        throw new DBDatasourceServiceException( firstNe );
      }
      throw new DBDatasourceServiceException( dsName );
    } catch ( NamingException ne ) {
      throw new DBDatasourceServiceException( ne );
    }
  }

  /**
   * Since JNDI is supported different ways in different app servers, it's nearly impossible to have a ubiquitous
   * way to look up a datasource. This method is intended to extract just the regular name of a specified JNDI
   * source.
   * 
   * @param dsName
   *          The Datasource name (like "jdbc/SampleData")
   * @return The unbound DS name (like "SampleData")
   */
  public String getDSUnboundName( final String dsName ) {
    if ( null == dsName ) {
      return null;
    }
    final String PREFIX_TOMCAT = "java:comp/env/jdbc/"; //$NON-NLS-1$
    final String PREFIX_JBOSS = "java:"; //$NON-NLS-1$
    final String PREFIX_OTHER = "jdbc/"; //$NON-NLS-1$

    // order is important here since jboss is a substring of tomcat
    if ( dsName.startsWith( PREFIX_TOMCAT ) ) {
      return dsName.substring( PREFIX_TOMCAT.length() );
    } else if ( dsName.startsWith( PREFIX_JBOSS ) ) {
      return dsName.substring( PREFIX_JBOSS.length() );
    } else if ( dsName.startsWith( PREFIX_OTHER ) ) {
      return dsName.substring( PREFIX_OTHER.length() );
    } else {
      // select that last token from the string
      int last = dsName.lastIndexOf( "/" ); //$NON-NLS-1$
      if ( last < dsName.lastIndexOf( ":" ) ) { //$NON-NLS-1$
        last = dsName.lastIndexOf( ":" ); //$NON-NLS-1$
      }
      if ( last != -1 ) {
        return dsName.substring( last + 1 );
      } else {
        return dsName;
      }
    }
  }

  public ICacheManager getCacheManager( ) {
    return PentahoSystem.getCacheManager( null );
  }


  public IDatasourceMgmtService getDatasourceMgmtService( ) {
    return (IDatasourceMgmtService) PentahoSystem.get( IDatasourceMgmtService.class, PentahoSessionHolder.getSession() );
  }

}
