/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.util.messages;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * CWBA-1200: a plugin's Messages class finds its own bundle when the plugin's jar is in the plugin's lib folder, a class
 * loader below the one holding MessagesBase. The reporting plugin showed "!ReportPlugin.OutputType!" there.
 */
public class MessagesBasePluginBundleTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  /** A plugin's Messages class, as a plugin writes it. */
  public static class PluginMessages extends MessagesBase {
    public PluginMessages() {
      super( "cwba1200.plugin.messages" );
    }
  }

  /**
   * Stands in for a plugin's class loader: defines PluginMessages itself (child first) and is the only one holding the
   * plugin's bundle; MessagesBase comes from the parent, as WEB-INF/lib does for a plugin.
   */
  static class PluginLoader extends ClassLoader {
    private final File lib;

    PluginLoader( ClassLoader parent, File lib ) {
      super( parent );
      this.lib = lib;
    }

    @Override
    protected Class<?> loadClass( String name, boolean resolve ) throws ClassNotFoundException {
      if ( name.equals( PluginMessages.class.getName() ) ) {
        synchronized ( getClassLoadingLock( name ) ) {
          Class<?> c = findLoadedClass( name );
          if ( c == null ) {
            String path = name.replace( '.', '/' ) + ".class";
            try ( InputStream in = getParent().getResourceAsStream( path ) ) {
              byte[] bytes = in.readAllBytes();
              c = defineClass( name, bytes, 0, bytes.length );
            } catch ( IOException e ) {
              throw new ClassNotFoundException( name, e );
            }
          }
          return c;
        }
      }
      return super.loadClass( name, resolve );
    }

    @Override
    protected URL findResource( String name ) {
      File f = new File( lib, name );
      try {
        return f.isFile() ? f.toURI().toURL() : null;
      } catch ( MalformedURLException e ) {
        return null;
      }
    }
  }

  @Test
  public void aPluginsMessagesFindItsBundleThroughThePluginsClassLoader() throws Exception {
    File lib = folder.newFolder( "lib" );
    File bundle = new File( lib, "cwba1200/plugin/messages.properties" );
    bundle.getParentFile().mkdirs();
    Files.write( bundle.toPath(), "Plugin.OutputType=Output Type\n".getBytes( StandardCharsets.ISO_8859_1 ) );
    PluginLoader plugin = new PluginLoader( MessagesBase.class.getClassLoader(), lib );
    Class<?> messages = plugin.loadClass( PluginMessages.class.getName() );
    MessagesBase m = (MessagesBase) messages.getDeclaredConstructor().newInstance();

    assertEquals( "the plugin's loader defines it", plugin, m.getClass().getClassLoader() );
    assertEquals( "Output Type", m.getBundle( Locale.ENGLISH ).getString( "Plugin.OutputType" ) );
  }

  @Test
  public void aMissingKeyStillShowsAsTheKey() {
    MessagesBase m = new MessagesBase( "org.pentaho.platform.util.messages.messages" );
    assertEquals( "!No.Such.Key.CWBA1200!", m.getString( "No.Such.Key.CWBA1200" ) );
  }
}
