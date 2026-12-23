/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.action.defaultcontent;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;

/**
 * A plugin's own default content (CWBA-773): the zips in {@code system/<plugin id>/default-content/} are imported into
 * the repository at start-up while that plugin is registered, as {@code system/default-content/} is for the server.
 * <p>
 * Unlike the server's own zips, these are not renamed after the import: they belong to the plugin's folder, which the
 * Plugin Manager owns. What was imported is recorded instead, in
 * {@code system/.plugin-manager/imported-default-content.properties} ({@code <plugin id>/<file>=<sha256>}), so each
 * zip is imported once, and again only when a new version of the plugin brings a changed zip. Removing the plugin
 * doesn't remove its content from the repository: a user may have changed or copied it.
 */
public final class PluginDefaultContent {

  static final String FOLDER = "default-content";
  static final String RECORD = ".plugin-manager/imported-default-content.properties";

  private static final Log logger = LogFactory.getLog( PluginDefaultContent.class );

  /** Imports one zip into the repository. */
  @FunctionalInterface
  public interface Importer {
    void importZip( Path zip ) throws Exception;
  }

  private PluginDefaultContent() {
  }

  /**
   * Imports the zips of the given plugins that haven't been imported in this form before.
   *
   * @param system    the {@code pentaho-solutions/system} folder
   * @param pluginIds the registered plugins; a plugin's folder is {@code system/<id>}
   * @return the zips imported, as {@code <plugin id>/<file>}
   */
  public static List<String> importNew( Path system, Collection<String> pluginIds, Importer importer ) {
    Path recordFile = system.resolve( RECORD );
    Properties record = read( recordFile );
    List<String> imported = new ArrayList<>();
    for ( String id : new TreeSet<>( pluginIds ) ) {
      if ( id == null || id.isBlank() || id.contains( "/" ) || id.contains( "\\" ) || id.startsWith( "." ) ) {
        continue;
      }
      Path folder = system.resolve( id ).resolve( FOLDER );
      if ( !Files.isDirectory( folder ) ) {
        continue;
      }
      for ( Path zip : zips( folder ) ) {
        String key = id + "/" + zip.getFileName();
        String sum;
        try {
          sum = sha256( zip );
        } catch ( IOException e ) {
          logger.error( "Default content of " + id + ": can't read " + zip.getFileName() + ": " + e.getMessage() );
          continue;
        }
        if ( sum.equals( record.getProperty( key ) ) ) {
          continue;
        }
        try {
          importer.importZip( zip );
        } catch ( Exception e ) {
          logger.error( "Default content of " + id + ": " + zip.getFileName() + " was not imported: " + e.getMessage(), e );
          continue;
        }
        record.setProperty( key, sum );
        imported.add( key );
        logger.info( "Default content of " + id + ": imported " + zip.getFileName() );
      }
    }
    if ( !imported.isEmpty() ) {
      write( recordFile, record );
    }
    return imported;
  }

  private static List<Path> zips( Path folder ) {
    List<Path> list = new ArrayList<>();
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( folder, "*.zip" ) ) {
      for ( Path p : s ) {
        if ( Files.isRegularFile( p ) ) {
          list.add( p );
        }
      }
    } catch ( IOException e ) {
      logger.error( "Default content: can't list " + folder + ": " + e.getMessage() );
    }
    list.sort( null );
    return list;
  }

  private static Properties read( Path file ) {
    Properties p = new Properties();
    if ( Files.isRegularFile( file ) ) {
      try ( InputStream in = Files.newInputStream( file ) ) {
        p.load( in );
      } catch ( IOException e ) {
        logger.error( "Default content: can't read " + file + "; its zips are imported again: " + e.getMessage() );
      }
    }
    return p;
  }

  private static void write( Path file, Properties p ) {
    try {
      Files.createDirectories( file.getParent() );
      Path tmp = Files.createTempFile( file.getParent(), "imported-default-content", ".tmp" );
      try ( OutputStream out = Files.newOutputStream( tmp ) ) {
        p.store( out, "Plugin default content imported into the repository (CWBA-773): <plugin id>/<zip>=<sha256>" );
      }
      Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    } catch ( IOException e ) {
      throw new UncheckedIOException( "Default content: can't record what was imported in " + file, e );
    }
  }

  static String sha256( Path file ) throws IOException {
    MessageDigest md;
    try {
      md = MessageDigest.getInstance( "SHA-256" );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
    try ( InputStream in = new DigestInputStream( Files.newInputStream( file ), md ) ) {
      in.transferTo( OutputStream.nullOutputStream() );
    }
    return HexFormat.of().formatHex( md.digest() );
  }
}
