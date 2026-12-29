/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importer;

import org.pentaho.di.core.exception.KettleMissingPluginsException;
import org.pentaho.platform.plugin.services.messages.Messages;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * CWBA-991, CWBA-1150: Kettle steps that Helix no longer ships, so that a file using them is refused with words that
 * say what happened and what to do, not only "missing plugins".
 */
public final class RemovedKettlePlugins {

  /** The MongoDB Input and Output steps of the removed pentaho-mongodb-plugin. */
  static final Set<String> MONGODB = Set.of( "MongoDbInput", "MongoDbOutput" );

  /** CWBA-1150: RSS Input and Output, HL7 Input, and the HL7 MLLP Input and Acknowledge job entries. */
  static final Set<String> RSS_HL7 = Set.of( "RssInput", "RssOutput", "HL7Input", "HL7MLLPInput", "HL7MLLPAcknowledge" );

  private RemovedKettlePlugins() {
  }

  /** The explanation for a load that failed on removed steps, if the cause chain holds such a failure. */
  public static Optional<String> explain( Throwable failure ) {
    for ( Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause() ) {
      if ( t instanceof KettleMissingPluginsException ) {
        Set<String> mongo = new TreeSet<>();
        Set<String> rssHl7 = new TreeSet<>();
        for ( String id : pluginIds( (KettleMissingPluginsException) t ) ) {
          if ( MONGODB.contains( id ) ) {
            mongo.add( id );
          }
          if ( RSS_HL7.contains( id ) ) {
            rssHl7.add( id );
          }
        }
        List<String> words = new ArrayList<>();
        if ( !mongo.isEmpty() ) {
          words.add( Messages.getInstance().getString( "RemovedKettlePlugins.MONGODB", String.join( ", ", mongo ) ) );
        }
        if ( !rssHl7.isEmpty() ) {
          words.add( Messages.getInstance().getString( "RemovedKettlePlugins.RSS_HL7", String.join( ", ", rssHl7 ) ) );
        }
        return words.isEmpty() ? Optional.empty() : Optional.of( String.join( " ", words ) );
      }
    }
    return Optional.empty();
  }

  /**
   * The ids of the missing plugins: from the exception's details, or else from its message. The repository's converters
   * (PUR plugin, StreamToTransNodeConverter and StreamToJobNodeConverter) throw it with the message only, one line per
   * missing step or job entry: "- &lt;name&gt; - &lt;plugin id&gt;". A name may contain " - ", so the id is the text after the
   * last one.
   */
  static Set<String> pluginIds( KettleMissingPluginsException e ) {
    Set<String> ids = new TreeSet<>();
    if ( e.getMissingPluginDetailsList() != null ) {
      for ( KettleMissingPluginsException.PluginDetails d : e.getMissingPluginDetailsList() ) {
        if ( d != null && d.pluginId != null ) {
          ids.add( d.pluginId );
        }
      }
    }
    if ( ids.isEmpty() && e.getMessage() != null ) {
      for ( String line : e.getMessage().split( "\\R" ) ) {
        String l = line.trim();
        int last = l.lastIndexOf( " - " );
        if ( l.startsWith( "- " ) && last > 0 ) {
          String id = l.substring( last + 3 ).trim();
          if ( !id.isEmpty() && !id.contains( " " ) ) {
            ids.add( id );
          }
        }
      }
    }
    return ids;
  }
}
