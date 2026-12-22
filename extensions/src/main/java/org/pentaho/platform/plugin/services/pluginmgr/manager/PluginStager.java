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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.Refusal.Reason;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.helix.plugins.pkg.PluginPackage;
import org.pentaho.helix.plugins.resolve.Resolver;
import org.pentaho.helix.plugins.resolve.ServerFacts;
import org.pentaho.helix.plugins.sign.SignatureVerifier;
import org.pentaho.helix.plugins.sign.TrustedKeys;
import org.pentaho.helix.plugins.version.Version;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * Checks a plugin package and stages it for the next start (CWBA-557): signature, checksums, size and paths
 * (helix-plugin-core), then the server's requirements, then the rules for install and upgrade. A package that passes
 * is unpacked into {@code .plugin-manager/pending/<id>/} with {@code pending/<id>.json} saying what to do and who
 * asked. Nothing in the live {@code system/} folder changes, and no plugin code runs: the apply step at the next start
 * (CWBA-558) moves it into place.
 */
public class PluginStager {

  public enum Action {
    INSTALL( "install" ), UPGRADE( "upgrade" );

    private final String json;

    Action( String json ) {
      this.json = json;
    }

    public String json() {
      return json;
    }
  }

  /** What was staged. */
  public record Staged( String id, String name, String version, Action action, String sha256, String signedBy,
                        List<String> warnings ) { }

  private static final ObjectMapper JSON = new ObjectMapper();
  /** One change at a time: staging is quick, and two at once could both pass the checks for one id. */
  private static final Object LOCK = new Object();

  private final PluginManagerFolders folders;
  private final TrustedKeys trusted;
  private final boolean allowUnsigned;
  private final Limits limits;
  private final Clock clock;

  public PluginStager( PluginManagerFolders folders, TrustedKeys trusted, boolean allowUnsigned, Limits limits,
                       Clock clock ) {
    this.folders = folders;
    this.trusted = trusted;
    this.allowUnsigned = allowUnsigned;
    this.limits = limits;
    this.clock = clock;
  }

  /**
   * @param file     the package, already on disk
   * @param fileName the name it was uploaded with, which must agree with the manifest
   * @param action   install (the plugin must not be there) or upgrade (it must)
   * @param user     who asked
   * @param source   where it came from, such as "upload:&lt;file name&gt;"
   */
  public Staged stage( Path file, String fileName, Action action, String user, String source )
    throws PackageRefusedException, IOException {
    synchronized ( LOCK ) {
      try ( PluginPackage pkg = PluginPackage.open( file, fileName, limits ) ) {
        SignatureVerifier.Verified verified = SignatureVerifier.verify( pkg, trusted, allowUnsigned );
        Manifest m = pkg.manifest();
        String id = m.id();
        String who = m.name() + " " + m.version();
        if ( !pkg.hasPart( PluginPackage.SERVER ) ) {
          throw refused( Reason.BAD_MANIFEST, who + " has nothing for a Helix server (no server/ part); it is for PDI" );
        }
        checkAction( m, action, who );
        List<String> warnings = new ArrayList<>();
        Resolver.Result result = Resolver.check( m, target( id, warnings ) );
        if ( !result.ok() ) {
          throw new PackageRefusedException( result.refusals() );
        }
        warnings.addAll( result.warnings() );

        String signedBy = verified.keyId().orElse( null );
        String now = Instant.now( clock ).toString();
        Files.createDirectories( folders.pending() );
        Path work = folders.pending().resolve( ".stage-" + id + "-" + UUID.randomUUID() );
        Path actionTmp = folders.pending().resolve( ".stage-" + id + "-" + UUID.randomUUID() + ".json" );
        try {
          pkg.unpack( PluginPackage.SERVER, work );
          ObjectNode a = JSON.createObjectNode();
          a.put( "version", 1 );
          a.put( "action", action.json() );
          a.put( "id", id );
          a.put( "pluginVersion", m.version().toString() );
          a.put( "sha256", pkg.sha256() );
          a.put( "source", source );
          a.put( "stagedBy", user );
          a.put( "stagedAt", now );
          if ( signedBy != null ) {
            a.put( "signedBy", signedBy );
          }
          a.set( "manifest", JSON.readTree( rawManifest( file ) ) );
          JSON.writerWithDefaultPrettyPrinter().writeValue( actionTmp.toFile(), a );
          // the folder first, the action file last: the apply step only acts on a plugin whose action file exists
          Files.move( work, folders.pending( id ), StandardCopyOption.ATOMIC_MOVE );
          Files.move( actionTmp, folders.action( id ), StandardCopyOption.ATOMIC_MOVE );
        } finally {
          deleteTree( work );
          Files.deleteIfExists( actionTmp );
        }

        Map<String, String> event = new LinkedHashMap<>();
        event.put( "at", now );
        event.put( "by", user );
        event.put( "action", "stage-" + action.json() );
        event.put( "id", id );
        event.put( "version", m.version().toString() );
        event.put( "source", source );
        event.put( "sha256", pkg.sha256() );
        event.put( "signedBy", signedBy );
        new PluginStateFile( folders.state() ).append( event );
        return new Staged( id, m.name(), m.version().toString(), action, pkg.sha256(), signedBy, List.copyOf( warnings ) );
      }
    }
  }

  private void checkAction( Manifest m, Action action, String who ) throws PackageRefusedException {
    String id = m.id();
    if ( Files.exists( folders.pending( id ) ) || Files.exists( folders.action( id ) ) ) {
      throw refused( Reason.CLASH, id + " already has a change waiting for the next start of the server" );
    }
    boolean installed = Files.isDirectory( folders.system().resolve( id ) );
    if ( action == Action.INSTALL && installed ) {
      throw refused( Reason.CLASH, id + " is already installed; upgrade it instead" );
    }
    if ( action == Action.UPGRADE && !installed ) {
      throw refused( Reason.MISSING_PLUGIN, id + " is not installed; install it instead" );
    }
    if ( action == Action.UPGRADE ) {
      if ( Files.exists( folders.manifest( id ) ) && manifestVersion( folders.manifest( id ) ).isEmpty() ) {
        // without the installed version there is no telling an upgrade from a downgrade: refuse
        throw refused( Reason.BAD_MANIFEST, "the installed manifest of " + id + " can't be read, so " + who
          + " can't be compared with it" );
      }
      Optional<Version> current = installedVersion( id );
      if ( current.isPresent() ) {
        int c = m.version().compareTo( current.get() );
        if ( c == 0 ) {
          throw refused( Reason.CLASH, who + " is already installed" );
        }
        if ( c < 0 ) {
          // never by install or upgrade, even for a signed package: going back is the roll back action (CWBA-559)
          throw refused( Reason.CLASH, who + " is older than the installed " + current.get()
            + "; going back to an older version is only possible with Roll back" );
        }
      }
    }
  }

  /** The server to check against: its provides.json, and the other plugins the manager installed. */
  private Resolver.Target target( String id, List<String> warnings ) throws IOException, PackageRefusedException {
    List<Manifest> others = new ArrayList<>();
    Path installed = folders.root().resolve( "installed" );
    if ( Files.isDirectory( installed ) ) {
      try ( Stream<Path> dirs = Files.list( installed ) ) {
        for ( Path d : (Iterable<Path>) dirs.sorted()::iterator ) {
          if ( !d.getFileName().toString().equals( id ) ) {
            manifest( d.resolve( PluginPackage.MANIFEST ) ).ifPresent( others::add );
          }
        }
      }
    }
    if ( !Files.isRegularFile( folders.provides() ) ) {
      // a server built before the Plugin Manager (CWBA-554): nothing to check the plugin against
      throw refused( Reason.HELIX_VERSION, "This server has no " + PluginManagerFolders.ROOT
        + "/provides.json, so it can't tell whether " + id + " fits it. Plugins need a server built with the Plugin Manager." );
    }
    return Resolver.Target.server( ServerFacts.read( folders.system() ), List.copyOf( others ) );
  }

  /** The installed version: the manager's manifest, else the folder's version.xml. */
  private Optional<Version> installedVersion( String id ) {
    Optional<Version> v = manifestVersion( folders.manifest( id ) );
    if ( v.isPresent() ) {
      return v;
    }
    String xml = PluginInventory.versionXml( folders.system().resolve( id ) );
    try {
      return xml == null ? Optional.empty() : Optional.of( Version.parse( xml ) );
    } catch ( IllegalArgumentException e ) {
      return Optional.empty();
    }
  }

  private static Optional<Version> manifestVersion( Path file ) {
    return manifest( file ).map( Manifest::version );
  }

  private static Optional<Manifest> manifest( Path file ) {
    if ( !Files.isRegularFile( file ) ) {
      return Optional.empty();
    }
    try ( InputStream in = Files.newInputStream( file ) ) {
      return Optional.of( ManifestReader.read( in ) );
    } catch ( IOException | PackageRefusedException e ) {
      return Optional.empty();
    }
  }

  /** helix-plugin.json as it is in the package (already checked by {@link PluginPackage#open}). */
  private static byte[] rawManifest( Path file ) throws IOException {
    try ( ZipFile zip = new ZipFile( file.toFile() ) ) {
      try ( InputStream in = zip.getInputStream( zip.getEntry( PluginPackage.MANIFEST ) ) ) {
        return in.readNBytes( 1 << 20 );
      }
    }
  }

  private static PackageRefusedException refused( Reason reason, String message ) {
    return new PackageRefusedException( List.of( new Refusal( reason, message ) ) );
  }

  static void deleteTree( Path dir ) throws IOException {
    if ( !Files.exists( dir ) ) {
      return;
    }
    try ( Stream<Path> all = Files.walk( dir ) ) {
      for ( Path p : (Iterable<Path>) all.sorted( java.util.Comparator.reverseOrder() )::iterator ) {
        Files.deleteIfExists( p );
      }
    }
  }
}
