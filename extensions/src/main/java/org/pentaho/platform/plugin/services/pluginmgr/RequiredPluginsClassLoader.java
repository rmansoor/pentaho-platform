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

package org.pentaho.platform.plugin.services.pluginmgr;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The parent class loader of a plugin that requires more than one other plugin. It looks for a class or resource in
 * each required plugin's class loader, in the order the plugin declared them, and then in the web application's class
 * loader (its own parent). A plugin that requires exactly one plugin uses that plugin's class loader as its parent
 * directly and does not need this class.
 */
class RequiredPluginsClassLoader extends ClassLoader {

  private final List<ClassLoader> required;

  RequiredPluginsClassLoader( ClassLoader webApplicationLoader, List<ClassLoader> required ) {
    super( webApplicationLoader );
    this.required = new ArrayList<>( required );
  }

  @Override
  protected Class<?> loadClass( String name, boolean resolve ) throws ClassNotFoundException {
    for ( ClassLoader loader : required ) {
      try {
        return loader.loadClass( name );
      } catch ( ClassNotFoundException e ) {
        // try the next required plugin
      }
    }
    return super.loadClass( name, resolve );
  }

  @Override
  public URL getResource( String name ) {
    for ( ClassLoader loader : required ) {
      URL url = loader.getResource( name );
      if ( url != null ) {
        return url;
      }
    }
    return super.getResource( name );
  }

  @Override
  public Enumeration<URL> getResources( String name ) throws IOException {
    Set<URL> all = new LinkedHashSet<>();
    for ( ClassLoader loader : required ) {
      all.addAll( Collections.list( loader.getResources( name ) ) );
    }
    all.addAll( Collections.list( super.getResources( name ) ) );
    return Collections.enumeration( all );
  }
}
