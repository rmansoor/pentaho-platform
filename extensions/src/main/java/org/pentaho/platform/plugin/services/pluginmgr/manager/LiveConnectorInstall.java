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
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.helix.plugins.pkg.PluginPackage;
import org.pentaho.helix.plugins.stage.Action;
import org.pentaho.helix.plugins.stage.Applier;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.PluginLock;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

/**
 * Adds a connector without a restart (CWBA-633). A new plugin that only brings connectors has no part the platform
 * loads at start (no content types, menus, REST paths, permissions or settings), and the connector registry owns each
 * connector's class loader, so its install can be applied as soon as it is staged and its connectors loaded at once.
 * Anything else, an upgrade or a removal included, keeps waiting for the next start: a loaded connector is never
 * replaced while pools may use it (design D8).
 *
 * <p>The plugin counts as a connector-only plugin when all of these hold, else it is staged as usual:
 * <ul>
 *   <li>the change is an install of a plugin that is not on the server, of kind server, with no pdi/ part;</li>
 *   <li>its manifest provides connectors and nothing else, and asks for no permission, setting or data folder;</li>
 *   <li>its server part holds only {@code plugin.xml}, {@code connectors/} and licence or read-me files, and its
 *   {@code plugin.xml} is a bare {@code <plugin/>} element;</li>
 *   <li>none of its connector ids is already on the server;</li>
 *   <li>the server has loaded its connectors, and {@code live-connectors} is not {@code false}.</li>
 * </ul>
 */
public final class LiveConnectorInstall {

  private static final Logger log = LoggerFactory.getLogger( LiveConnectorInstall.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Files a connector-only plugin may carry next to plugin.xml and connectors/. */
  private static final Pattern NOTES = Pattern.compile( "(?i)(licen[cs]e|notice|readme|third[-_]party)[\\w.-]*" );

  /**
   * What happened: {@code live} when the plugin was applied and its connectors added now; {@code why} says why not.
   * {@code problems} lists connectors of a live plugin that could not be used.
   */
  public record Outcome( boolean live, String why, List<String> connectors, List<String> problems ) {
    static Outcome notNow( String why ) {
      return new Outcome( false, why, List.of(), List.of() );
    }
  }

  private LiveConnectorInstall() {
  }

  /** Applies the staged install of {@code id} now when it is a new connector-only plugin; never throws. */
  public static Outcome tryNow( Path system, PluginManagerConfig config, String id, String user, Clock clock ) {
    try {
      Optional<String> no = whyNot( system, config, id );
      if ( no.isPresent() ) {
        log.debug( "Plugin Manager: {} applies at the next start: {}", id, no.get() );
        return Outcome.notNow( no.get() );
      }
      Layout layout = PluginParts.server( system );
      Optional<Applier.Result> applied = new Applier( layout, clock ).apply( id );
      if ( applied.isEmpty() ) {
        return Outcome.notNow( "another change has to finish at the next start first" );
      }
      Applier.Result r = applied.get();
      if ( r.outcome() != Applier.Outcome.APPLIED ) {
        PluginAudit.line( "apply-failed", r.id(), r.version(), user, r.message() );
        log.error( "Plugin Manager: {} {} could not be put in place: {}", r.id(), r.version(), r.message() );
        return new Outcome( false, "it could not be put in place: " + r.message(), List.of(), List.of() );
      }
      PluginAudit.line( "apply-install", r.id(), r.version(), user, "applied while the server runs (connector plugin)" );
      Optional<ConnectorRegistry.Added> added = Connectors.addLive( layout.live( id ) );
      if ( added.isEmpty() ) {
        return new Outcome( false, "the server's connectors are not loaded; they load at the next start", List.of(),
          List.of() );
      }
      List<String> loaded = added.get().loaded().stream().map( ConnectorRegistry.Connector::id ).toList();
      List<String> problems = added.get().problems().stream().map( p -> p.connectorId() + ": " + p.message() )
        .toList();
      return new Outcome( true, null, loaded, problems );
    } catch ( PluginLock.Busy e ) {
      return Outcome.notNow( "another process holds the Plugin Manager's lock" );
    } catch ( IOException | RuntimeException e ) {
      log.error( "Plugin Manager: {} could not be added while the server runs; it applies at the next start", id, e );
      return Outcome.notNow( "it could not be added now: " + e.getMessage() );
    }
  }

  /** Why the staged change of {@code id} must wait for the next start, or empty when it can apply now. */
  static Optional<String> whyNot( Path system, PluginManagerConfig config, String id ) throws IOException {
    if ( !config.liveConnectors() ) {
      return Optional.of( "live-connectors is false" );
    }
    Optional<ConnectorRegistry> registry = Connectors.registry();
    if ( registry.isEmpty() ) {
      return Optional.of( "the server's connectors are not loaded" );
    }
    Layout layout = PluginParts.server( system );
    if ( !Files.isRegularFile( layout.action( id ) ) ) {
      return Optional.of( "nothing is staged for it" );
    }
    if ( Files.exists( PluginParts.pdi( system ).action( id ) ) ) {
      return Optional.of( "it has a pdi/ part" );
    }
    JsonNode action = JSON.readTree( layout.action( id ).toFile() );
    if ( !Action.INSTALL.json().equals( action.path( "action" ).asText() ) ) {
      return Optional.of( "only a new install applies at once" );
    }
    Manifest m;
    try {
      m = ManifestReader.read( action.path( "manifest" ) );
    } catch ( PackageRefusedException e ) {
      return Optional.of( "its manifest can't be read" );
    }
    if ( !m.id().equals( id ) || Files.exists( layout.live( id ), LinkOption.NOFOLLOW_LINKS ) ) {
      return Optional.of( "it is not a new plugin" );
    }
    return connectorOnly( registry.get(), m, layout.pending( id ) );
  }

  /** The manifest and server files of a new plugin: connector-only, with connectors the server doesn't have yet. */
  private static Optional<String> connectorOnly( ConnectorRegistry registry, Manifest m, Path serverPart )
    throws IOException {
    Optional<String> manifest = notConnectorOnly( m );
    if ( manifest.isPresent() ) {
      return manifest;
    }
    Optional<String> files = notConnectorOnly( serverPart );
    if ( files.isPresent() ) {
      return files;
    }
    Set<String> taken = new HashSet<>();
    registry.connectors().forEach( c -> taken.add( c.id() ) );
    registry.waiting().forEach( w -> taken.add( w.descriptor().id() ) );
    for ( String connector : connectorIds( serverPart ) ) {
      if ( taken.contains( connector ) ) {
        return Optional.of( "the connector " + connector + " is already on the server" );
      }
    }
    return Optional.empty();
  }

  /**
   * Whether installing this checked package would apply at once (CWBA-840), so the check can say so before anything is
   * staged: the same rules as {@link #tryNow}, on the package instead of its staged files. Empty when it would; else
   * why it waits for the next start. Never throws.
   */
  public static Optional<String> wouldApplyNow( Path system, PluginManagerConfig config, Path upload, String fileName ) {
    if ( !config.liveConnectors() ) {
      return Optional.of( "live-connectors is false" );
    }
    Optional<ConnectorRegistry> registry = Connectors.registry();
    if ( registry.isEmpty() ) {
      return Optional.of( "the server's connectors are not loaded" );
    }
    Path tmp = null;
    try ( PluginPackage pkg = PluginPackage.open( upload, fileName, Limits.DEFAULT ) ) {
      Manifest m = pkg.manifest();
      Layout layout = PluginParts.server( system );
      if ( pkg.hasPart( PluginPackage.PDI ) ) {
        return Optional.of( "it has a pdi/ part" );
      }
      if ( !pkg.hasPart( PluginPackage.SERVER ) ) {
        return Optional.of( "it has no server part" );
      }
      if ( Files.exists( layout.live( m.id() ), LinkOption.NOFOLLOW_LINKS ) || Files.exists( layout.action( m.id() ) ) ) {
        return Optional.of( "it is not a new plugin" );
      }
      tmp = Files.createTempDirectory( "helix-live-check" );
      Path server = tmp.resolve( "server" );
      pkg.unpack( PluginPackage.SERVER, server );
      return connectorOnly( registry.get(), m, server );
    } catch ( PackageRefusedException | IOException | RuntimeException e ) {
      return Optional.of( "it could not be checked: " + e.getMessage() );
    } finally {
      if ( tmp != null ) {
        try ( java.util.stream.Stream<Path> all = Files.walk( tmp ) ) {
          for ( Path p : (Iterable<Path>) all.sorted( java.util.Comparator.reverseOrder() )::iterator ) {
            Files.deleteIfExists( p );
          }
        } catch ( IOException | RuntimeException e ) {
          log.warn( "Plugin Manager: {} could not be deleted: {}", tmp, e.getMessage() );
        }
      }
    }
  }

  static Optional<String> notConnectorOnly( Manifest m ) {
    if ( m.kind() != Manifest.Kind.SERVER ) {
      return Optional.of( "it is not a server-only plugin" );
    }
    Manifest.Provides p = m.provides() == null ? Manifest.Provides.NOTHING : m.provides();
    if ( empty( p.connectors() ) ) {
      return Optional.of( "it provides no connector" );
    }
    if ( !empty( p.contentTypes() ) || !empty( p.menus() ) || !empty( p.adminTabs() ) || !empty( p.restPaths() )
      || !empty( p.steps() ) || !empty( p.jobEntries() ) || !empty( p.bundles() ) ) {
      return Optional.of( "it provides more than connectors" );
    }
    if ( !empty( m.permissions() ) || !empty( m.settings() ) || !empty( m.data() ) ) {
      return Optional.of( "it has permissions, settings or data folders" );
    }
    return Optional.empty();
  }

  /**
   * The staged server part: only plugin.xml (a bare element), connectors/ and notes, beside the checksums the plugin
   * manager writes (CWBA-799).
   */
  static Optional<String> notConnectorOnly( Path staged ) throws IOException {
    if ( !Files.isDirectory( staged, LinkOption.NOFOLLOW_LINKS ) ) {
      return Optional.of( "its staged files are missing" );
    }
    boolean pluginXml = false;
    boolean connectors = false;
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( staged ) ) {
      for ( Path p : s ) {
        String name = p.getFileName().toString();
        if ( name.equals( "plugin.xml" ) && Files.isRegularFile( p, LinkOption.NOFOLLOW_LINKS ) ) {
          pluginXml = true;
        } else if ( name.equals( ConnectorDescriptor.FOLDER ) && Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ) {
          connectors = true;
        } else if ( name.equals( org.pentaho.helix.plugins.pkg.InstalledFiles.FILE )
          && Files.isRegularFile( p, LinkOption.NOFOLLOW_LINKS ) ) {
          // the checksums the plugin manager writes at staging (CWBA-799), not part of the package
          continue;
        } else if ( !( NOTES.matcher( name ).matches() && Files.isRegularFile( p, LinkOption.NOFOLLOW_LINKS ) ) ) {
          return Optional.of( "it carries more than connectors (" + name + ")" );
        }
      }
    }
    if ( !pluginXml || !connectors ) {
      return Optional.of( "it has no plugin.xml or no connectors/ folder" );
    }
    if ( !barePluginXml( staged.resolve( "plugin.xml" ) ) ) {
      return Optional.of( "its plugin.xml declares more than the plugin's name" );
    }
    return Optional.empty();
  }

  /** True when the file is a {@code <plugin>} element with no child elements. */
  static boolean barePluginXml( Path file ) {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setXIncludeAware( false );
      f.setExpandEntityReferences( false );
      Document d;
      try ( InputStream in = Files.newInputStream( file ) ) {
        d = f.newDocumentBuilder().parse( in );
      }
      Node root = d.getDocumentElement();
      if ( !"plugin".equals( root.getNodeName() ) ) {
        return false;
      }
      for ( Node n = root.getFirstChild(); n != null; n = n.getNextSibling() ) {
        if ( n.getNodeType() == Node.ELEMENT_NODE ) {
          return false;
        }
      }
      return true;
    } catch ( Exception e ) {
      return false;
    }
  }

  static List<String> connectorIds( Path staged ) throws IOException {
    List<String> out = new ArrayList<>();
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( staged.resolve( ConnectorDescriptor.FOLDER ) ) ) {
      for ( Path p : s ) {
        if ( Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ) {
          out.add( p.getFileName().toString() );
        }
      }
    }
    return out;
  }

  private static boolean empty( List<?> l ) {
    return l == null || l.isEmpty();
  }
}
