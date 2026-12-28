/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importer;

import org.pentaho.di.core.exception.KettleMissingPluginsException;
import org.pentaho.platform.plugin.services.messages.Messages;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * CWBA-991: Kettle steps that Helix no longer ships, so that a file using them is refused with words that say what
 * happened and what to use instead, not only "missing plugins".
 */
public final class RemovedKettlePlugins {

  /** The MongoDB Input and Output steps of the removed pentaho-mongodb-plugin. */
  static final Set<String> MONGODB = Set.of( "MongoDbInput", "MongoDbOutput" );

  private RemovedKettlePlugins() {
  }

  /** The explanation for a load that failed on removed steps, if the cause chain holds such a failure. */
  public static Optional<String> explain( Throwable failure ) {
    for ( Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause() ) {
      if ( t instanceof KettleMissingPluginsException ) {
        Set<String> found = new TreeSet<>();
        for ( KettleMissingPluginsException.PluginDetails d
          : ( (KettleMissingPluginsException) t ).getMissingPluginDetailsList() ) {
          if ( d != null && MONGODB.contains( d.pluginId ) ) {
            found.add( d.pluginId );
          }
        }
        return found.isEmpty() ? Optional.empty()
          : Optional.of( Messages.getInstance().getString( "RemovedKettlePlugins.MONGODB", String.join( ", ", found ) ) );
      }
    }
    return Optional.empty();
  }
}
