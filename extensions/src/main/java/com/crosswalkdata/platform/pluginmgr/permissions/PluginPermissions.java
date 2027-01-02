/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginManagerFolders;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginToggles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * The permissions plugins declare (CWBA-1114), from two places:
 * <ul>
 *   <li>the manifests the Plugin Manager keeps for the plugins it installed,
 *   {@code .plugin-manager/installed/<id>/helix-plugin.json};</li>
 *   <li>a {@code helix-plugin.json} in the folder of a built-in plugin, one the Plugin Manager doesn't manage
 *   (reporting and the other engines ship one from CWBA-1116).</li>
 * </ul>
 * Also the rule that keeps a plugin from declaring an id that isn't its own to declare.
 */
public final class PluginPermissions {

  private static final Logger log = LoggerFactory.getLogger( PluginPermissions.class );

  /** A permission and the plugin that declares it. */
  public record Declared( String pluginId, String pluginName, Manifest.Permission permission ) {
  }

  private PluginPermissions() {
  }

  /**
   * The permissions of the plugins that loaded, by permission id. A plugin turned off, removed, refused at load (a
   * required plugin missing, failed or circular) or failed declares none. Should two plugins declare one id
   * (staging refuses that), the first by plugin id keeps it.
   *
   * @param loaded the platform ids of the plugins that loaded ({@code LoadedPlugins.of})
   */
  public static Map<String, Declared> active( Path system, Collection<String> loaded ) {
    Map<String, Declared> out = new LinkedHashMap<>();
    for ( Manifest m : loaded( system, loaded ) ) {
      for ( Manifest.Permission p : m.permissions() ) {
        Declared d = out.putIfAbsent( p.id(), new Declared( m.id(), m.name(), p ) );
        if ( d != null ) {
          log.warn( "Plugin Manager: {} and {} both declare the permission {}; only {} gets it", d.pluginId(), m.id(),
            p.id(), d.pluginId() );
        }
      }
    }
    return out;
  }

  /**
   * Why {@code m} may not take over what is kept for the plugins it {@code replaces}, if it may not (CWBA-1114 review):
   * <ul>
   *   <li>only a signed package may use {@code replaces}, signed with the key the old plugin was signed with;</li>
   *   <li>an old plugin that was unsigned or built-in can't be replaced, once anything is kept for it;</li>
   *   <li>the old plugin must not be installed and turned on, unless it is being removed in the same apply.</li>
   * </ul>
   *
   * @param signer   the key the package of {@code m} is signed with; empty when unsigned
   * @param removing the plugins with a removal waiting for the next start
   */
  public static Optional<String> replacesRefusal( Path system, Manifest m, Optional<String> signer,
                                                  Set<String> removing ) throws IOException {
    if ( m.replaces().isEmpty() ) {
      return Optional.empty();
    }
    if ( signer.isEmpty() ) {
      return Optional.of( m.id() + " replaces " + String.join( ", ", m.replaces() ) + ", which only a signed package "
        + "from the same publisher may do; this package isn't signed" );
    }
    PermissionRecord record = new PermissionRecord( new PluginManagerFolders( system ).root() );
    PermissionRecord.Content kept = record.read();
    Map<String, Manifest> manifests = manifests( system );
    for ( String old : m.replaces() ) {
      if ( turnedOn( system, old ) && !removing.contains( old ) ) {
        return Optional.of( m.id() + " replaces " + old + ", which is still installed: remove " + old + " first, or "
          + "in the same change" );
      }
      boolean anythingKept = kept.plugins().containsKey( old ) || manifests.containsKey( old )
        || kept.permissions().values().stream().anyMatch( e -> old.equals( e.plugin() ) );
      if ( !anythingKept ) {
        continue;
      }
      String oldSigner = Optional.ofNullable( record.signer( old ) ).orElseGet( () -> signedBy( system, old ) );
      if ( oldSigner == null ) {
        return Optional.of( m.id() + " replaces " + old + ", which wasn't installed from a signed package, so what "
          + "is kept for it can't pass to another plugin" );
      }
      if ( !oldSigner.equals( signer.get() ) ) {
        return Optional.of( m.id() + " replaces " + old + ", which was signed by the key " + oldSigner + "; this "
          + "package is signed by " + signer.get() + ". Only a package from the same publisher may replace it" );
      }
    }
    return Optional.empty();
  }

  /** The key the Plugin Manager recorded for an installed plugin's package (state.json); null when none. */
  public static String signedBy( Path system, String pluginId ) {
    Path state = new PluginManagerFolders( system ).state();
    if ( !Files.isRegularFile( state ) ) {
      return null;
    }
    try {
      String k = new com.fasterxml.jackson.databind.ObjectMapper().readTree( state.toFile() ).path( "plugins" )
        .path( pluginId ).path( "signedBy" ).asText( null );
      return k == null || k.isBlank() ? null : k;
    } catch ( IOException e ) {
      log.warn( "Plugin Manager: {} can't be read: {}", state, e.getMessage() );
      return null;
    }
  }

  /** The keys recorded for the given installed plugins, by plugin id; unsigned and built-in ones are left out. */
  public static Map<String, String> signers( Path system, Collection<String> pluginIds ) {
    Map<String, String> out = new LinkedHashMap<>();
    for ( String id : pluginIds ) {
      String k = signedBy( system, id );
      if ( k != null ) {
        out.put( id, k );
      }
    }
    return out;
  }

  /** True when the plugin's folder is in system/, with its plugin.xml, and not turned off. */
  /**
   * A plugin that ships with the server (CWBA-1115): its manifest is in its own folder, and the Plugin Manager didn't
   * install it. Its folder was there before its manifest named any permission, so it seeds like an upgrade.
   */
  public static boolean builtIn( Path system, String id ) {
    return !Files.isDirectory( new PluginManagerFolders( system ).root().resolve( "installed" ).resolve( id ) )
      && Files.isRegularFile( system.resolve( id ).resolve( "helix-plugin.json" ) );
  }

  /**
   * The markers that mean "not loaded" in a plugin folder, the same the Plugin Manager's inventory uses: turned off,
   * ignored by Kettle, or waiting to be deleted.
   */
  private static final java.util.List<String> SKIP_MARKERS =
    java.util.List.of( ".kettle-ignore", ".plugin-manager-delete", PluginToggles.MARKER );

  public static boolean turnedOn( Path system, String id ) {
    Path dir = system.resolve( id );
    return Files.isRegularFile( dir.resolve( "plugin.xml" ) )
      && SKIP_MARKERS.stream().noneMatch( m -> Files.exists( dir.resolve( m ) ) );
  }

  /**
   * The id the platform loads the plugin in {@code dir} under: plugin.xml's name, else its title, else the folder name.
   */
  private static String platformId( Path dir ) {
    try ( InputStream in = Files.newInputStream( dir.resolve( "plugin.xml" ) ) ) {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      Element plugin = factory.newDocumentBuilder().parse( in ).getDocumentElement();
      for ( String attribute : new String[] { "name", "title" } ) {
        if ( plugin.hasAttribute( attribute ) ) {
          return plugin.getAttribute( attribute );
        }
      }
    } catch ( Exception e ) {
      // an unreadable plugin.xml: the folder name, as for one without either attribute
    }
    return dir.getFileName().toString();
  }

  /** The manifests of the plugins that loaded, sorted by plugin id. */
  public static List<Manifest> loaded( Path system, Collection<String> loaded ) {
    Set<String> running = new HashSet<>( loaded );
    List<Manifest> out = new ArrayList<>();
    for ( Manifest m : manifests( system ).values() ) {
      Path dir = system.resolve( m.id() );
      if ( Files.isRegularFile( dir.resolve( "plugin.xml" ) ) && running.contains( platformId( dir ) ) ) {
        out.add( m );
      }
    }
    return out;
  }

  /**
   * The manifests of the plugins with a server part that are on this server but didn't load: turned off, or refused
   * at load (for example because a plugin they require is missing). Sorted by plugin id. Their file types stay closed
   * while they are out (CWBA-1116): nothing of theirs is served, and nothing falls back to plain repository rights.
   */
  public static List<Manifest> notLoaded( Path system, Collection<String> loaded ) {
    Set<String> running = new HashSet<>();
    loaded( system, loaded ).forEach( m -> running.add( m.id() ) );
    List<Manifest> out = new ArrayList<>();
    for ( Manifest m : manifests( system ).values() ) {
      if ( m.kind() != null && m.kind().hasServerPart() && !running.contains( m.id() ) ) {
        out.add( m );
      }
    }
    return out;
  }

  /**
   * Why {@code m} may not declare the permissions it declares, if it may not: an id that is a permission of the server
   * itself ({@code builtIn}), an id another plugin declares (installed or built-in), or an id kept for another
   * plugin's role assignments that {@code m} doesn't {@code replaces}. Whether {@code m} may use {@code replaces} at
   * all is {@link #replacesRefusal}, checked first.
   */
  public static Optional<String> refusal( Path system, Manifest m, Set<String> builtIn ) throws IOException {
    Map<String, PermissionRecord.Entry> recorded =
      new PermissionRecord( new PluginManagerFolders( system ).root() ).permissions();
    List<Manifest> others = manifests( system ).values().stream()
      .filter( o -> !o.id().equals( m.id() ) && !m.replaces().contains( o.id() ) ).toList();
    for ( Manifest.Permission p : m.permissions() ) {
      String id = p.id();
      if ( builtIn.contains( id ) ) {
        return Optional.of( m.id() + " declares the permission " + id + ", which is one of the server's own" );
      }
      for ( Manifest o : others ) {
        if ( o.permission( id ).isPresent() ) {
          return Optional.of( m.id() + " declares the permission " + id + ", which " + o.id() + " already declares" );
        }
      }
      PermissionRecord.Entry e = recorded.get( id );
      if ( e != null && e.plugin() != null && !e.plugin().equals( m.id() ) && !m.replaces().contains( e.plugin() ) ) {
        return Optional.of( m.id() + " declares the permission " + id + ", which is kept for " + e.plugin()
          + " and its role assignments; it is freed when " + e.plugin() + " is removed with its data, or passes to a "
          + "plugin whose manifest replaces " + e.plugin() );
      }
    }
    return Optional.empty();
  }

  /**
   * Every plugin's manifest by plugin id, sorted: the Plugin Manager's for the plugins it installed, else the one in
   * a built-in plugin's folder. One that can't be read is left out.
   */
  public static Map<String, Manifest> manifests( Path system ) {
    Map<String, Manifest> out = new TreeMap<>();
    Path installed = new PluginManagerFolders( system ).root().resolve( "installed" );
    for ( Path k : list( installed ) ) {
      read( k.resolve( "helix-plugin.json" ) ).ifPresent( m -> out.putIfAbsent( m.id(), m ) );
    }
    for ( Path k : list( system ) ) {
      String folder = k.getFileName().toString();
      if ( !Files.isDirectory( installed.resolve( folder ) ) ) {
        // a built-in plugin's own manifest counts only for its own folder
        read( k.resolve( "helix-plugin.json" ) ).filter( m -> m.id().equals( folder ) )
          .ifPresent( m -> out.putIfAbsent( m.id(), m ) );
      }
    }
    return out;
  }

  private static List<Path> list( Path dir ) {
    List<Path> out = new ArrayList<>();
    if ( !Files.isDirectory( dir ) ) {
      return out;
    }
    try ( Stream<Path> kids = Files.list( dir ) ) {
      kids.filter( k -> !k.getFileName().toString().startsWith( "." ) && Files.isDirectory( k ) ).sorted()
        .forEach( out::add );
    } catch ( IOException e ) {
      log.warn( "Plugin Manager: {} can't be listed: {}", dir, e.getMessage() );
    }
    return out;
  }

  private static Optional<Manifest> read( Path file ) {
    if ( !Files.isRegularFile( file ) ) {
      return Optional.empty();
    }
    try ( InputStream in = Files.newInputStream( file ) ) {
      return Optional.of( ManifestReader.read( in ) );
    } catch ( IOException | PackageRefusedException e ) {
      log.warn( "Plugin Manager: {} can't be read ({}); it declares no permissions", file, e.getMessage() );
      return Optional.empty();
    }
  }
}
