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



package org.pentaho.platform.plugin.services.importer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FilenameFilter;
import java.text.SimpleDateFormat;
import java.util.Date;

import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.platform.util.logging.Logger;

/**
 * Will import all the zip files in a given directory using the supplied IPlatformImporter
 * 
 * User: kwalker Date: 6/20/13
 */
public class ArchiveLoader {
  public static final FilenameFilter ZIPS_FILTER = new FilenameFilter() {
    @Override
    public boolean accept( File dir, String name ) {
      return name.endsWith( ".zip" );
    }
  };
  static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat( ".yyyyMMddHHmm" );

  private IPlatformImporter importer;
  private Date loadStamp;

  public ArchiveLoader( IPlatformImporter importer ) {
    this( importer, new Date() );
  }

  ArchiveLoader( IPlatformImporter importer, Date loadStamp ) {
    this.importer = importer;
    ImportSession.getSession().setAclProperties( true, true, false );
    this.loadStamp = loadStamp;
  }

  public void loadAll( File directory, FilenameFilter filenameFilter ) {
    File[] files = directory.listFiles( filenameFilter );
    if ( files != null ) {
      for ( File file : files ) {
        try {
          Logger.debug( this.getClass().getName(), this.getClass().getName() + ": importing " + file.getName() );
          importer.importFile( createBundle( file ) );
        } catch ( Exception e ) {
          Logger.error( this.getClass().getName(), e.getMessage(), e );
        } finally {
          ImportSession.clearSession();
          file.renameTo( new File( file.getPath() + DATE_FORMAT.format( loadStamp ) ) );
        }
      }
    }
  }

  /**
   * Imports one archive and leaves the file where it is: a plugin's own default content, which belongs to the plugin's
   * folder (CWBA-773). Errors are thrown, not logged.
   */
  public void loadOne( File file ) throws Exception {
    ImportSession.getSession().setAclProperties( true, true, false );
    try {
      importer.importFile( createBundle( file ) );
    } finally {
      ImportSession.clearSession();
    }
  }

  /**
   * Imports one archive held in memory, and never overwrites anything that is in the repository: a file, model,
   * catalog or connection that exists is left as it is (CWBA-1119, the samples packages). Errors are thrown, not logged.
   *
   * @param name the archive's name, for the importer's logs
   * @param zip  the archive
   */
  public void loadNew( String name, byte[] zip ) throws Exception {
    ImportSession.getSession().setAclProperties( true, true, false );
    try {
      importer.importFile( createBundle( new java.io.ByteArrayInputStream( zip ), name, false ) );
    } finally {
      ImportSession.clearSession();
    }
  }

  /**
   * Imports one archive held in memory over what is in the repository: the files are updated in place (the same path
   * and id), the models and catalogs replaced (CWBA-1121, the samples packages' upgrades). The caller gives only the
   * pieces to replace. Errors are thrown, not logged.
   *
   * @param name the archive's name, for the importer's logs
   * @param zip  the archive
   */
  public void loadReplacing( String name, byte[] zip ) throws Exception {
    ImportSession.getSession().setAclProperties( true, true, false );
    try {
      importer.importFile( createBundle( new java.io.ByteArrayInputStream( zip ), name, true ) );
    } finally {
      ImportSession.clearSession();
    }
  }

  private IPlatformImportBundle createBundle( File file ) throws FileNotFoundException {
    return createBundle( createInputStream( file ), file.getName(), true );
  }

  private IPlatformImportBundle createBundle( java.io.InputStream input, String name, boolean overwrite ) {

    RepositoryFileImportBundle.Builder bundleBuilder = new RepositoryFileImportBundle.Builder();
    bundleBuilder.input( input );
    bundleBuilder.charSet( "UTF-8" );
    bundleBuilder.hidden( true );
    bundleBuilder.schedulable( RepositoryFile.SCHEDULABLE_BY_DEFAULT );
    bundleBuilder.path( "/" );
    bundleBuilder.overwriteFile( overwrite );
    bundleBuilder.name( name );
    bundleBuilder.applyAclSettings( true );
    bundleBuilder.overwriteAclSettings( false );
    bundleBuilder.retainOwnership( true );
    bundleBuilder.preserveDsw( true );
    return bundleBuilder.build();
  }

  FileInputStream createInputStream( File file ) throws FileNotFoundException {
    return new FileInputStream( file );
  }
}
