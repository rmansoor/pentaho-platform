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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What is installed in a server's system folder, for the Plugin Manager API v1 (CWBA-555). Read-only: it changes
 * nothing. A plugin is a folder in system/ with a plugin.xml. Plugins the Plugin Manager installed have their manifest
 * in .plugin-manager/installed/&lt;id&gt;/ and their history in .plugin-manager/state.json; every other plugin is
 * listed as built-in. A plugin with only a pdi/ part, which the manager put in the server's Kettle plugins folder
 * (CWBA-589), is listed too, from that folder's own .plugin-manager.
 */
public class PluginInventory {

  private static final Logger log = LoggerFactory.getLogger( PluginInventory.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern VERSION = Pattern.compile( "^[0-9A-Za-z.+-]{1,64}$" );
  /**
   * Markers that make the plugin scan skip a folder (SystemPathXmlPluginProvider); the connectors skip it too
   * (CWBA-632).
   */
  public static final List<String> SKIP_MARKERS = List.of( ".kettle-ignore", ".plugin-manager-delete", PluginToggles.MARKER );

  private final PluginManagerFolders folders;
  private final Supplier<? extends Collection<String>> registered;
  private final Supplier<List<String>> loadMessages;

  /**
   * @param systemFolder pentaho-solutions/system
   * @param registered   the ids of the plugins the plugin manager loaded
   * @param loadMessages the messages of the last plugin load
   */
  public PluginInventory( Path systemFolder, Supplier<? extends Collection<String>> registered,
                          Supplier<List<String>> loadMessages ) {
    this.folders = new PluginManagerFolders( systemFolder );
    this.registered = registered;
    this.loadMessages = loadMessages;
  }

  /** The result of the last start's plugins.yaml (CWBA-566), when there is one. */
  public java.util.Optional<Map<String, Object>> wanted() {
    return WantedStartup.lastReport( folders.system() );
  }

  /** Every plugin, sorted by id. */
  public List<InstalledPlugin> list() throws IOException {
    Set<String> running = Set.copyOf( registered.get() );
    // connector plugins installed while the server runs: their connectors are in use, the platform loads them at start
    Set<String> addedLive = org.pentaho.platform.plugin.services.connectors.Connectors.addedLive();
    List<String> messages = loadMessages.get();
    Map<String, JsonNode> state = state();
    Map<String, InstalledPlugin> out = new TreeMap<>();
    try ( Stream<Path> kids = Files.list( folders.system() ) ) {
      for ( Path dir : (Iterable<Path>) kids.sorted()::iterator ) {
        String folder = dir.getFileName().toString();
        if ( folder.startsWith( "." ) || !Files.isDirectory( dir ) || !Files.isRegularFile( dir.resolve( "plugin.xml" ) ) ) {
          continue;
        }
        String[] idAndTitle = pluginXml( dir );
        // the id the platform loads it under: name, else title (SystemPathXmlPluginProvider), else the folder (CWBA-687)
        String id = idAndTitle[ 0 ] != null ? idAndTitle[ 0 ] : idAndTitle[ 1 ] != null ? idAndTitle[ 1 ] : folder;
        Manifest manifest = manifest( folder );
        JsonNode s = state.get( folder );
        InstalledPlugin.Status status;
        String reason = null;
        if ( pending( folder ) || PluginToggles.changedSinceStart( folder ) ) {
          status = InstalledPlugin.Status.RESTART_NEEDED;
        } else if ( SKIP_MARKERS.stream().anyMatch( m -> Files.exists( dir.resolve( m ) ) ) ) {
          status = InstalledPlugin.Status.DISABLED;
        } else if ( running.contains( id ) || addedLive.contains( folder ) ) {
          status = InstalledPlugin.Status.RUNNING;
        } else {
          status = InstalledPlugin.Status.FAILED;
          reason = reason( messages, id, dir );
        }
        String name = manifest != null ? manifest.name() : idAndTitle[ 1 ] != null ? idAndTitle[ 1 ] : id;
        String version = manifest != null ? manifest.version().toString() : versionXml( dir );
        out.put( folder, new InstalledPlugin( folder, name, version,
          manifest != null ? manifest.vendor() : null,
          manifest != null ? manifest.kind().json() : null,
          manifest != null ? manifest.license() : null,
          manifest == null, status, reason,
          text( s, "source" ), text( s, "sha256" ), text( s, "installedAt" ), text( s, "installedBy" ),
          data( manifest ), SignInSafety.appliesTo( folders.system(), folder ),
          PluginParts.hasPrevious( folders.system(), folder ) ) );
      }
    }
    // plugins with only a pdi/ part, in the server's Kettle plugins (CWBA-589): Kettle loads them when it starts
    org.pentaho.helix.plugins.stage.Layout pdi = PluginParts.pdi( folders.system() );
    Map<String, JsonNode> pdiState = state( pdi.state() );
    for ( Manifest m : new org.pentaho.helix.plugins.stage.Stager( pdi, java.time.Clock.systemUTC() ).installed() ) {
      String id = m.id();
      if ( out.containsKey( id ) || !Files.exists( pdi.live( pdi.folderName( m ) ) ) ) {
        continue;
      }
      JsonNode s = pdiState.get( id );
      out.put( id, new InstalledPlugin( id, m.name(), m.version().toString(), m.vendor(), m.kind().json(), m.license(),
        false, PluginParts.waiting( folders.system(), id ) ? InstalledPlugin.Status.RESTART_NEEDED
          : InstalledPlugin.Status.RUNNING, null, text( s, "source" ), text( s, "sha256" ), text( s, "installedAt" ),
        text( s, "installedBy" ), data( m ), false, PluginParts.hasPrevious( folders.system(), id ) ) );
    }
    // plugins staged for their first install: nothing in system/ (or the Kettle plugins) yet
    for ( org.pentaho.helix.plugins.stage.Layout place : PluginParts.layouts( folders.system() ) ) {
      if ( !Files.isDirectory( place.pending() ) ) {
        continue;
      }
      try ( Stream<Path> staged = Files.list( place.pending() ) ) {
        for ( Path p : (Iterable<Path>) staged.sorted()::iterator ) {
          String id = p.getFileName().toString().replaceFirst( "\\.json$", "" );
          if ( !id.startsWith( "." ) && !out.containsKey( id ) ) {
            Manifest m = stagedManifest( place.action( id ) );
            out.put( id, new InstalledPlugin( id, m != null ? m.name() : id, m != null ? m.version().toString() : null,
              m != null ? m.vendor() : null, m != null ? m.kind().json() : null, m != null ? m.license() : null,
              m == null, InstalledPlugin.Status.RESTART_NEEDED, null, null, null, null, null, data( m ),
              m != null && SignInSafety.appliesTo( m ), false ) );
          }
        }
      }
    }
    return List.copyOf( out.values() );
  }

  private static List<String> data( Manifest m ) {
    return m == null ? List.of() : m.data().stream().map( d -> d.root() + ":" + d.path() ).toList();
  }

  /** The changes waiting for the next start: staged ones, then plugins turned off or on since this start. */
  public List<Map<String, String>> pendingChanges() throws IOException {
    List<Map<String, String>> out = new ArrayList<>();
    for ( org.pentaho.helix.plugins.stage.Stager.Change c
      : PluginParts.pending( folders.system(), java.time.Clock.systemUTC() ) ) {
      Map<String, String> m = new LinkedHashMap<>();
      m.put( "id", c.id() );
      m.put( "action", c.action() == null ? null : c.action().json() );
      m.put( "version", c.version() );
      m.put( "stagedBy", c.stagedBy() );
      m.put( "stagedAt", c.stagedAt() );
      out.add( m );
    }
    for ( String id : PluginToggles.changedSinceStart() ) {
      Map<String, String> m = new LinkedHashMap<>();
      m.put( "id", id );
      m.put( "action", Files.exists( folders.system().resolve( id ).resolve( PluginToggles.MARKER ) ) ? "disable" : "enable" );
      out.add( m );
    }
    return out;
  }

  /** True when a change waits for the next start. */
  public boolean restartNeeded() throws IOException {
    if ( PluginToggles.anyChangedSinceStart() ) {
      return true;
    }
    for ( org.pentaho.helix.plugins.stage.Layout place : PluginParts.layouts( folders.system() ) ) {
      if ( Files.isDirectory( place.pending() ) ) {
        try ( Stream<Path> s = Files.list( place.pending() ) ) {
          if ( s.anyMatch( p -> !p.getFileName().toString().startsWith( "." ) ) ) {
            return true;
          }
        }
      }
    }
    return false;
  }

  private boolean pending( String id ) {
    return PluginParts.waiting( folders.system(), id );
  }

  private Manifest manifest( String id ) {
    Path file = folders.manifest( id );
    if ( !Files.isRegularFile( file ) ) {
      return null;
    }
    try ( InputStream in = Files.newInputStream( file ) ) {
      return ManifestReader.read( in );
    } catch ( IOException | PackageRefusedException e ) {
      log.warn( "Plugin Manager: the manifest of {} can't be read ({}); it is listed as built-in", id, e.getMessage() );
      return null;
    }
  }

  /** The manifest saved with a staged plugin (CWBA-557), from its pending/&lt;id&gt;.json, if it can be read. */
  private static Manifest stagedManifest( Path file ) {
    if ( !Files.isRegularFile( file ) ) {
      return null;
    }
    try {
      return ManifestReader.read( JSON.readTree( file.toFile() ).path( "manifest" ) );
    } catch ( IOException | PackageRefusedException e ) {
      return null;
    }
  }

  private Map<String, JsonNode> state() {
    return state( folders.state() );
  }

  private static Map<String, JsonNode> state( Path file ) {
    Map<String, JsonNode> map = new TreeMap<>();
    if ( Files.isRegularFile( file ) ) {
      try {
        JsonNode plugins = JSON.readTree( file.toFile() ).path( "plugins" );
        plugins.fields().forEachRemaining( e -> map.put( e.getKey(), e.getValue() ) );
      } catch ( IOException e ) {
        log.warn( "Plugin Manager: {} can't be read: {}", file, e.getMessage() );
      }
    }
    return map;
  }

  private static String text( JsonNode node, String field ) {
    return node == null || !node.path( field ).isTextual() ? null : node.path( field ).asText();
  }

  /** The last message of the last plugin load that names this plugin or its folder. */
  static String reason( List<String> messages, String id, Path dir ) {
    String path = dir.toAbsolutePath().toString();
    Pattern word = Pattern.compile( "(^|[^A-Za-z0-9_-])" + Pattern.quote( id ) + "($|[^A-Za-z0-9_-])" );
    String found = null;
    for ( String m : messages ) {
      if ( m != null && ( m.contains( path ) || word.matcher( m ).find() ) ) {
        found = m;
      }
    }
    return found != null ? found : "The plugin did not load. The server log from the last start says why.";
  }

  /** The id (name attribute) and title from plugin.xml; nulls when absent or unreadable. */
  static String[] pluginXml( Path dir ) {
    try ( InputStream in = Files.newInputStream( dir.resolve( "plugin.xml" ) ) ) {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      f.setExpandEntityReferences( false );
      Document doc = f.newDocumentBuilder().parse( in );
      Element root = doc.getDocumentElement();
      return new String[] { blank( root.getAttribute( "name" ) ), blank( root.getAttribute( "title" ) ) };
    } catch ( Exception e ) {
      return new String[] { null, null };
    }
  }

  /** The version in a plugin's version.xml (&lt;version&gt;0.1.0-SNAPSHOT&lt;/version&gt;), if it has one. */
  static String versionXml( Path dir ) {
    Path file = dir.resolve( "version.xml" );
    if ( !Files.isRegularFile( file ) ) {
      return null;
    }
    try ( InputStream in = Files.newInputStream( file ) ) {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      String v = f.newDocumentBuilder().parse( in ).getDocumentElement().getTextContent().trim();
      return VERSION.matcher( v ).matches() ? v : null;
    } catch ( Exception e ) {
      return null;
    }
  }

  private static String blank( String s ) {
    return s == null || s.isBlank() ? null : s;
  }
}
