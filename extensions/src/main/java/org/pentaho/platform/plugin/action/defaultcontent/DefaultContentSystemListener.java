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



package org.pentaho.platform.plugin.action.defaultcontent;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.plugin.services.importer.ArchiveLoader;
import org.pentaho.platform.plugin.services.importer.IPlatformImporter;
import org.pentaho.platform.util.logging.Logger;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Callable;

import com.crosswalkdata.helix.samples.PlatformSamplesEnvironment;
import com.crosswalkdata.helix.samples.SamplePackages;

public class DefaultContentSystemListener implements IPentahoSystemListener {

  private static final String DEFAULT_CONTENT_FOLDER = "system/default-content";

  @Override
  public void shutdown() {
  }

  @Override
  public boolean startup( IPentahoSession arg0 ) {

    // By default we'll run in a separate thread. This checks to see if someone has disabled this.
    ISystemConfig systemSettings = PentahoSystem.get( ISystemConfig.class );
    Boolean enableAsyncLoading = true;
    if ( systemSettings != null ) {
      String disableLoadAsyncStr = systemSettings.getProperty( "system.enable-async-default-content-loading" );
      enableAsyncLoading = Boolean.valueOf( disableLoadAsyncStr );
    }

    Runnable runnable = new Runnable() {
      @Override public void run() {
        try {
          SecurityHelper.getInstance().runAsSystem( new Callable<Void>() {

            @Override
            public Void call() throws Exception {
              Logger.info( this.getClass().getName(), "Default content importer has started" );

              // get a File reference to the directory
              String solutionPath = PentahoSystem.getApplicationContext().getSolutionPath( DEFAULT_CONTENT_FOLDER );
              File directory = new File( solutionPath );

              // Instantiate the importer
              IPlatformImporter importer = PentahoSystem.get( IPlatformImporter.class );
              ArchiveLoader archiveLoader = new ArchiveLoader( importer );
              archiveLoader.loadAll( directory, ArchiveLoader.ZIPS_FILTER );

              // CWBA-773: then each registered plugin's own system/<id>/default-content/*.zip, once per version
              IPluginManager plugins = PentahoSystem.get( IPluginManager.class );
              if ( plugins != null ) {
                Path system = Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
                PluginDefaultContent.importNew( system, plugins.getRegisteredPlugins(),
                  zip -> archiveLoader.loadOne( zip.toFile() ) );
              }

              // CWBA-1119: then the samples packages the Plugin Manager installed, each on its own: a failure is
              // logged and tried again at the next start, and never stops the others or the start
              try {
                Path system = Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
                SamplePackages.run( new PlatformSamplesEnvironment( system, archiveLoader ) );
              } catch ( Exception | LinkageError e ) {
                Logger.error( DefaultContentSystemListener.class.getName(), "Samples packages: " + e, e );
              }
              return null;
            }
          } );
        } catch ( Exception e ) {
          Logger.error( this.getClass().getName(), e.getMessage() );
        }
      }
    };
    if ( enableAsyncLoading ) {
      Thread t = new Thread( runnable );
      t.setDaemon( true );
      t.setName( "Default Content Loader Thread" );
      t.start();
    } else {
      runnable.run();
    }
    return true;
  }
}
