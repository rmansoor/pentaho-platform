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



package org.pentaho.platform.web.http.context;

import com.crosswalkdata.helix.samples.SampleDatabases;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.web.http.PentahoHttpSessionHelper;
import org.pentaho.platform.web.hsqldb.BundledHsqldb;
import org.pentaho.platform.web.hsqldb.HsqlDatabaseStarterBean;
import org.pentaho.platform.web.hsqldb.messages.Messages;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import javax.naming.Binding;
import javax.naming.InitialContext;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class HsqldbStartupListener implements ServletContextListener {

  private static final Log logger = LogFactory.getLog( HsqldbStartupListener.class );

  /** The legacy databases served on this server (hsqldb-legacy-databases): no seed script ships for them. */
  private final Set<String> legacyDatabases = new HashSet<>();
  private int dbPort = 9001; // default
  /** The databases served this start, once known: the stop checkpoints these, not a new scan. */
  private Map<String, String> served;
  /** CWBA-1122: the installed samples packages' databases started this start. */
  private List<SampleDatabases.Started> sampleDatabases = List.of();

  /**
   * Points each data source whose URL reaches the bundled server on another port at the configured one. The
   * data sources are Tomcat's (DBCP) pools, not yet opened: listeners run before anything connects.
   *
   * @return the names of the data sources changed
   */
  public static List<String> pointAtBundledPort( Map<String, Object> dataSources ) {
    List<String> moved = new ArrayList<>();
    for ( Map.Entry<String, Object> e : dataSources.entrySet() ) {
      Object ds = e.getValue();
      try {
        Method getUrl = ds.getClass().getMethod( "getUrl" );
        Method setUrl = ds.getClass().getMethod( "setUrl", String.class );
        String url = BundledHsqldb.urlFor( (String) getUrl.invoke( ds ) );
        if ( url != null ) {
          setUrl.invoke( ds, url );
          moved.add( e.getKey() );
        }
      } catch ( NoSuchMethodException | ClassCastException ignored ) {
        // not a pool with a URL (e.g. a JNDI link elsewhere): left alone
      } catch ( ReflectiveOperationException | RuntimeException ex ) {
        logger.warn( String.format( "HsqldbStartupListener: could not check data source %s: %s", e.getKey(), ex ) ); //$NON-NLS-1$
      }
    }
    return moved;
  }

  /** The webapp's JNDI data sources under java:comp/env/jdbc, by name; empty outside a container. */
  private static Map<String, Object> jndiDataSources() {
    Map<String, Object> out = new LinkedHashMap<>();
    try {
      InitialContext ic = new InitialContext();
      NamingEnumeration<Binding> bindings = ic.listBindings( "java:comp/env/jdbc" ); //$NON-NLS-1$
      while ( bindings.hasMore() ) {
        Binding b = bindings.next();
        if ( b.getObject() instanceof DataSource ) {
          out.put( "jdbc/" + b.getName(), b.getObject() ); //$NON-NLS-1$
        }
      }
    } catch ( NamingException | RuntimeException e ) {
      logger.debug( "HsqldbStartupListener: no JNDI data sources to check: " + e ); //$NON-NLS-1$
    }
    return out;
  }

  public void contextDestroyed( ServletContextEvent sce ) {
    ServletContext ctx = sce.getServletContext();
    Object obj = ctx.getAttribute( "hsqldb-starter-bean" ); //$NON-NLS-1$
    if ( obj != null ) {
      logger.debug( "Context listener stopping Embedded HSQLDB" ); //$NON-NLS-1$
      
      // Issue CHECKPOINT on all databases to flush all changes to disk before shutdown: those served this start
      Map<String, String> databases = served != null ? served
        : parseDatabases( ctx.getInitParameter( "hsqldb-databases" ) ); //$NON-NLS-1$
      for ( Map.Entry<String, String> entry : databases.entrySet() ) {
        String dbName = entry.getKey();
        String dbUrl = entry.getValue();
        if ( dbUrl.startsWith( "file:" ) ) { //$NON-NLS-1$
          try {
            String jdbcUrl = String.format( "jdbc:hsqldb:hsql://localhost:%d/%s", dbPort, dbName ); //$NON-NLS-1$
            try ( Connection conn = DriverManager.getConnection( jdbcUrl, "sa", "" ); //$NON-NLS-1$ //$NON-NLS-2$
                  Statement stmt = conn.createStatement() ) {
              logger.info( String.format( "HsqldbStartupListener: Issuing CHECKPOINT for database %s to flush changes to disk", dbName ) ); //$NON-NLS-1$
              stmt.execute( "CHECKPOINT" ); //$NON-NLS-1$
            }
          } catch ( SQLException e ) {
            logger.warn( String.format( "HsqldbStartupListener: Could not issue CHECKPOINT for database %s: %s", dbName, e.getMessage() ) ); //$NON-NLS-1$
          }
        }
      }
      
      HsqlDatabaseStarterBean starterBean = ( HsqlDatabaseStarterBean ) obj;
      starterBean.stop();
    }
  }

  private Map<String, String> getDatabases( ServletContext ctx ) {
    Map<String, String> map = parseDatabases( ctx.getInitParameter( "hsqldb-databases" ) ); //$NON-NLS-1$
    // CWBA-1122: the databases of the installed samples packages, then the legacy ones; a name the server's own list
    // has is never a package's (SampleDatabases.RESERVED keeps them apart)
    SampleDatabases.Result samples = sampleDatabases( ctx );
    List<SampleDatabases.Started> startedNow = new ArrayList<>();
    for ( SampleDatabases.Started s : samples.started() ) {
      if ( map.containsKey( s.name() ) ) {
        logger.warn( String.format( "HsqldbStartupListener: %s's database %s is not served: hsqldb-databases has it", //$NON-NLS-1$
          s.pkg(), s.name() ) );
        continue;
      }
      map.put( s.name(), s.url() );
      startedNow.add( s );
    }
    sampleDatabases = List.copyOf( startedNow );
    // CWBA-525: a database no build ships any more is served only where its files exist already (a server updated
    // from a build that had it), so its old content keeps working. A new server has no such files.
    for ( Map.Entry<String, String> legacy : parseDatabases( ctx.getInitParameter( "hsqldb-legacy-databases" ) ).entrySet() ) { //$NON-NLS-1$
      if ( map.containsKey( legacy.getKey() ) ) {
        continue;
      }
      if ( samples.withheld().contains( legacy.getKey() ) ) {
        logger.debug( String.format( "HsqldbStartupListener: legacy database %s is not served: its package is turned " //$NON-NLS-1$
          + "off or refused", legacy.getKey() ) );
        continue;
      }
      if ( hasDatabaseFiles( legacy.getValue() ) ) {
        logger.info( String.format( "HsqldbStartupListener: serving the legacy database %s: its files exist (%s)", //$NON-NLS-1$
          legacy.getKey(), legacy.getValue() ) );
        map.put( legacy.getKey(), legacy.getValue() );
        legacyDatabases.add( legacy.getKey() );
      } else {
        logger.debug( String.format( "HsqldbStartupListener: legacy database %s has no files (%s): not served", //$NON-NLS-1$
          legacy.getKey(), legacy.getValue() ) );
      }
    }
    served = map;
    return map;
  }

  /**
   * CWBA-1122: the installed samples packages' databases. The seeds go to the hsqldb-init-script folder, where the
   * seeding below looks; the record and the renames are in ./data/hsqldb, where HSQLDB keeps the files.
   */
  private static SampleDatabases.Result sampleDatabases( ServletContext ctx ) {
    SampleDatabases.Result none = new SampleDatabases.Result( List.of(), Set.of(), List.of() );
    try {
      String solutions = PentahoHttpSessionHelper.getSolutionPath( ctx );
      String webapp = ctx.getRealPath( "/" ); //$NON-NLS-1$
      String init = ctx.getInitParameter( "hsqldb-init-script" ); //$NON-NLS-1$
      if ( solutions == null || webapp == null || init == null ) {
        logger.warn( "HsqldbStartupListener: the solution or seed folder is unknown, so no samples package's database " //$NON-NLS-1$
          + "is served" );
        return none;
      }
      Path seeds = Paths.get( webapp ).resolve( init ).normalize();
      Path data = Paths.get( "data", "hsqldb" ).toAbsolutePath().normalize(); //$NON-NLS-1$ //$NON-NLS-2$
      return SampleDatabases.atStart( Paths.get( solutions, "system" ), seeds, data, Clock.systemUTC() ); //$NON-NLS-1$
    } catch ( RuntimeException e ) {
      // never stop the start: the server's own databases are served without them
      logger.error( "HsqldbStartupListener: the samples packages' databases can't be read, so none is served", e ); //$NON-NLS-1$
      return none;
    }
  }

  /** "name@url,name@url" as name to url, in order; a malformed entry is logged and left out. */
  static Map<String, String> parseDatabases( String dbs ) {
    Map<String, String> map = new LinkedHashMap<>();
    if ( dbs != null ) {
      for ( String dbEntry : dbs.split( "," ) ) { //$NON-NLS-1$
        String[] entry = dbEntry.trim().split( "@" ); //$NON-NLS-1$
        if ( ( entry.length != 2 ) || ( StringUtils.isEmpty( entry[0] ) ) || ( StringUtils.isEmpty( entry[1] ) ) ) {
          logger.error(
            Messages.getErrorString( "HsqlDatabaseStartupListener.ERROR_0001_HSQLDB_ENTRY_MALFORMED" ) ); //$NON-NLS-1$
          continue;
        }
        map.put( entry[0], entry[1] );
      }
    }
    return map;
  }

  /**
   * Whether a file database exists already: HSQLDB keeps it as {@code <path>.properties} and {@code <path>.script}
   * (relative paths from the server's working folder, as HSQLDB resolves them). Other URLs (mem:) never do.
   */
  static boolean hasDatabaseFiles( String url ) {
    if ( !url.startsWith( "file:" ) ) { //$NON-NLS-1$
      return false;
    }
    String path = url.substring( "file:".length() ); //$NON-NLS-1$
    return new File( path + ".properties" ).isFile() || new File( path + ".script" ).isFile(); //$NON-NLS-1$ //$NON-NLS-2$
  }

  /**
   * Load all database scripts synchronously before returning from contextInitialized.
   * This ensures data is available when Hibernate and other components initialize.
   * For in-memory databases: scripts load every startup (database is recreated).
   * For file-based databases: the script runs on every start, but a table that exists already keeps its rows
   * (CWBA-726); new tables are created and filled.
   */
  private void loadAllDatabaseScripts( ServletContext ctx, Map<String, String> databases ) {
    String initScriptPath = ctx.getInitParameter( "hsqldb-init-script" ); //$NON-NLS-1$
    logger.info( String.format( "HsqldbStartupListener: initScriptPath=%s, databases=%d", initScriptPath, databases.size() ) ); //$NON-NLS-1$
    if ( initScriptPath != null ) {
      for ( Map.Entry<String, String> entry : databases.entrySet() ) {
        String dbName = entry.getKey();
        String dbUrl = entry.getValue();
        logger.info( String.format( "HsqldbStartupListener: Processing database %s with URL %s", dbName, dbUrl ) ); //$NON-NLS-1$
        
        // Load scripts for BOTH in-memory and file-based databases
        // For in-memory: scripts reload on each startup (database is recreated)
        // For file-based: tables that exist keep their rows (CWBA-726); new ones are created and filled
        if ( dbUrl.startsWith( "mem:" ) || dbUrl.startsWith( "file:" ) ) { //$NON-NLS-1$ //$NON-NLS-2$
          // Resolve the script path relative to the web app context
          String webappPath = ctx.getRealPath( "/" ); //$NON-NLS-1$
          String scriptFilePath = null;
          if ( webappPath != null ) {
            // Convert ../../data/hsqldb to absolute path
            File baseDir = new File( webappPath );
            File scriptFile = new File( baseDir, initScriptPath + File.separator + dbName + ".script" ); //$NON-NLS-1$
            scriptFilePath = scriptFile.getAbsolutePath();
            logger.info( String.format( "HsqldbStartupListener: webappPath=%s, scriptFile=%s, exists=%b", webappPath, scriptFilePath, scriptFile.exists() ) ); //$NON-NLS-1$
          } else {
            logger.warn( "HsqldbStartupListener: webappPath is null" ); //$NON-NLS-1$
          }
          if ( scriptFilePath != null ) {
            logger.info( String.format( "HsqldbStartupListener: Loading script for database %s from %s", dbName, scriptFilePath ) ); //$NON-NLS-1$
            loadDatabaseFromScriptWithUrl( dbName, scriptFilePath, dbUrl );
          } else {
            logger.warn( String.format( "HsqldbStartupListener: Could not resolve script path for database %s", dbName ) ); //$NON-NLS-1$
          }
        } else {
          logger.warn( String.format( "HsqldbStartupListener: Skipping database %s (URL does not start with mem: or file:)", dbName ) ); //$NON-NLS-1$
        }
      }
    } else {
      logger.warn( "HsqldbStartupListener: hsqldb-init-script parameter not set" ); //$NON-NLS-1$
    }
  }

  /**
   * Load data from .script file into HSQLDB database using the configured URL
   *
   * @param dbName     The database name (e.g., "sampledata")
   * @param scriptPath The path to the .script file
   * @param configUrl  The configured JDBC URL (mem: or file:)
   */
  private void loadDatabaseFromScriptWithUrl( String dbName, String scriptPath, String configUrl ) {
    File scriptFile = new File( scriptPath );
    if ( !scriptFile.exists() && legacyDatabases.contains( dbName ) ) {
      logger.debug( String.format( "No seed script for the legacy database %s, as expected", dbName ) ); //$NON-NLS-1$
      return;
    }
    if ( !scriptFile.exists() ) {
      logger.warn( String.format( "Script file not found for database %s: %s", dbName, scriptPath ) ); //$NON-NLS-1$
      return;
    }

    try {
      loadScriptIntoDatabaseWithUrl( dbName, configUrl, scriptFile );
    } catch ( Exception e ) {
      logger.warn( String.format( "Failed to load data for database %s: %s", dbName, e.getMessage() ) ); //$NON-NLS-1$
    }
  }

  /**
   * Executes SQL statements from a script file against a database connection
   * For in-memory databases, connects directly using the mem: URL
   * For file-based databases, connects through the server port (hsql://localhost:9001/)
   *
   * @param dbName     The database name for logging
   * @param configUrl  The configured URL (mem:name or file:./path format)
   * @param scriptFile The script file to load
   * @throws SQLException if an error occurs during script execution
   */
  private void loadScriptIntoDatabaseWithUrl( String dbName, String configUrl, File scriptFile ) throws Exception {
    // Construct appropriate JDBC URL based on config URL type
    // SA credentials are defined in the script files themselves
    String jdbcUrl;
    
    if ( configUrl.startsWith( "mem:" ) ) {
      // For in-memory: connect directly using mem: URL
      jdbcUrl = "jdbc:hsqldb:" + configUrl; //$NON-NLS-1$
    } else if ( configUrl.startsWith( "file:" ) ) {
      // For file-based: connect through server port
      jdbcUrl = String.format( "jdbc:hsqldb:hsql://localhost:%d/%s", dbPort, dbName ); //$NON-NLS-1$
    } else {
      throw new IllegalArgumentException( "Unsupported HSQLDB URL format: " + configUrl ); //$NON-NLS-1$
    }
    
    logger.info( String.format( "HsqldbStartupListener: Connecting to database %s using URL %s as user sa", dbName, jdbcUrl ) ); //$NON-NLS-1$
    try ( Connection conn = DriverManager.getConnection( jdbcUrl, "sa", "" ) ) { //$NON-NLS-1$ //$NON-NLS-2$
      logger.info( String.format( "HsqldbStartupListener: Successfully connected to %s, loading script %s", dbName, scriptFile.getAbsolutePath() ) ); //$NON-NLS-1$
      // CWBA-726: tables that exist already keep their rows; the script's rows go only into new tables
      SeedScript.Result result;
      try ( Reader script = new InputStreamReader( new FileInputStream( scriptFile ), StandardCharsets.UTF_8 ) ) {
        result = SeedScript.run( dbName, conn, script );
      }
      logger.info( String.format( "Loaded database %s from %s; %d existing tables kept their rows", dbName, //$NON-NLS-1$
        scriptFile.getAbsolutePath(), result.kept().size() ) );
      String files = configUrl.startsWith( "file:" ) //$NON-NLS-1$
        ? new File( configUrl.substring( "file:".length() ) ).getAbsoluteFile().toPath().normalize().toString() : dbName; //$NON-NLS-1$
      String warning = SeedScript.warning( dbName, result, files );
      if ( warning != null ) {
        logger.warn( warning );
      }
    } catch ( Exception e ) {
      logger.error( String.format( "HsqldbStartupListener: Failed to connect to %s at %s: %s", dbName, jdbcUrl, e.getMessage() ), e ); //$NON-NLS-1$
      throw e;
    }
  }

  public void contextInitialized( ServletContextEvent sce ) {
    ServletContext ctx = sce.getServletContext();
    logger.debug( "Context listener initializing Embedded HSQLDB" ); //$NON-NLS-1$
    HsqlDatabaseStarterBean starterBean = new HsqlDatabaseStarterBean();

    // Check for port override
    String port = ctx.getInitParameter( "hsqldb-port" ); //$NON-NLS-1$
    Integer portNum = null;
    if ( !StringUtils.isEmpty( port ) ) {
      logger.debug( String.format( "Port override specified: %s", port ) ); //$NON-NLS-1$
      try {
        portNum = Integer.parseInt( port );
        this.dbPort = portNum; // Update the default port for use in JDBC URL construction
        starterBean.setPort( portNum );
      } catch ( NumberFormatException ex ) {
        logger.error( Messages.getErrorString( "HsqldbStartupListener.ERROR_0004_INVALID_PORT", "9001" ) ); //$NON-NLS-1$
        port = null; // force check default port
      }
    }

    Map<String, String> databases = getDatabases( ctx );
    starterBean.setDatabases( databases );

    // CWBA-341: hsqldb-port is the one setting. The webapp's data sources (META-INF/context.xml) and the
    // repository's sample connections follow it, so moving the port means changing web.xml only.
    BundledHsqldb.configure( dbPort, databases.keySet() );
    Map<String, String> legacy = new LinkedHashMap<>();
    for ( String name : legacyDatabases ) {
      legacy.put( name, databases.get( name ) );
    }
    BundledHsqldb.configureLegacy( legacy );
    for ( String moved : pointAtBundledPort( jndiDataSources() ) ) {
      logger.info( String.format( "HsqldbStartupListener: data source %s now uses HSQLDB port %d (web.xml hsqldb-port)", //$NON-NLS-1$
        moved, dbPort ) );
    }

    String sampleDataAllowPortFailover = ctx.getInitParameter( "hsqldb-allow-port-failover" ); //$NON-NLS-1$
    if ( ( sampleDataAllowPortFailover != null ) && ( sampleDataAllowPortFailover.equalsIgnoreCase( "true" ) ) ) { //$NON-NLS-1$
      logger.debug( String.format( "Allow Port Failover specified" ) ); //$NON-NLS-1$
      starterBean.setAllowPortFailover( true );
    }

    if ( starterBean.start() ) {
      ctx.setAttribute( "hsqldb-starter-bean", starterBean ); //$NON-NLS-1$
      for ( SampleDatabases.Started s : sampleDatabases ) {
        logger.info( String.format( "HsqldbStartupListener: sample database %s started, from package %s %s (%s)", //$NON-NLS-1$
          s.name(), s.pkg(), s.version(), s.url() ) );
      }

      // Give the server a moment to fully initialize and bind to the port
      try {
        Thread.sleep( 500 );
      } catch ( InterruptedException e ) {
        Thread.currentThread().interrupt();
      }

      // Load database scripts synchronously for both in-memory and file-based databases before other components initialize
      // SA credentials are defined in the script files themselves
      loadAllDatabaseScripts( ctx, databases );

      logger.info( "HSQLDB data loading completed. Proceeding with application initialization." ); //$NON-NLS-1$
    }

  }


}
