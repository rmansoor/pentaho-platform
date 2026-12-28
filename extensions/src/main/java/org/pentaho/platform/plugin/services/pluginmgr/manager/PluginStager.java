/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.Refusal.Reason;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.helix.plugins.pkg.PluginPackage;
import org.pentaho.helix.plugins.resolve.Resolver;
import org.pentaho.helix.plugins.resolve.ServerFacts;
import org.pentaho.helix.plugins.sign.SignatureVerifier;
import org.pentaho.helix.plugins.sign.TrustedKeys;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.PackageCheck;
import org.pentaho.helix.plugins.stage.Stager;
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
 * (CWBA-558) moves it into place. A package's pdi/ part is staged the same way in the server's Kettle plugins folder
 * (CWBA-589, {@link PluginParts}), so a package of kind pdi or both gives the server the same steps as the workers.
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
  private final Clock clock;

  public PluginStager( PluginManagerFolders folders, TrustedKeys trusted, boolean allowUnsigned, Clock clock ) {
    this.folders = folders;
    this.trusted = trusted;
    this.allowUnsigned = allowUnsigned;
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
      try ( PackageCheck.Checked c = checked( file, fileName, action ) ) {
        PluginPackage pkg = c.pkg();
        SignatureVerifier.Verified verified = c.verified();
        Manifest m = pkg.manifest();
        String id = m.id();
        List<String> warnings = c.warnings();
        checkReplaces( m, verified );

        // writing pending/<id>/ and pending/<id>.json, under the Plugin Manager's lock: helix-plugin-core (CWBA-558);
        // each part in its own place (CWBA-589), and if the second refuses, the first is taken back
        List<Layout> done = new ArrayList<>();
        String signedBy = null;
        try {
          for ( Layout layout : places( pkg ) ) {
            // install or upgrade per place: a new version may add a part the installed one did not have
            boolean there = layout.kind() == Layout.Kind.SERVER ? Files.isDirectory( folders.system().resolve( id ) )
              : PluginParts.pdiInstalled( folders.system(), id );
            Stager.Staged s = new Stager( layout, clock ).stage( pkg, verified, action == Action.UPGRADE && there
              ? org.pentaho.helix.plugins.stage.Action.UPGRADE : org.pentaho.helix.plugins.stage.Action.INSTALL, user,
              source );
            done.add( layout );
            signedBy = s.signedBy();
          }
        } catch ( PackageRefusedException | IOException | RuntimeException e ) {
          PluginParts.undo( done, id, user, clock );
          throw e;
        }
        return new Staged( id, m.name(), m.version().toString(), action, pkg.sha256(), signedBy, List.copyOf( warnings ) );
      }
    }
  }

  /** Where the package's parts go: the server part into system/, the pdi part into the server's Kettle plugins. */
  private List<Layout> places( PluginPackage pkg ) {
    List<Layout> out = new ArrayList<>();
    if ( pkg.hasPart( PluginPackage.SERVER ) ) {
      out.add( PluginParts.server( folders.system() ) );
    }
    if ( pkg.hasPart( PluginPackage.PDI ) ) {
      out.add( PluginParts.pdi( folders.system() ) );
    }
    return out;
  }

  /** True when the plugin is on this server: its server part in system/, or its pdi part in Kettle's plugins. */
  private boolean installed( String id ) {
    return Files.isDirectory( folders.system().resolve( id ) ) || PluginParts.pdiInstalled( folders.system(), id );
  }

  /**
   * The checks every install shares (helix-plugin-core PackageCheck, CWBA-716): the package and its checksums, the
   * signature, then the server's own checks (a part to install, the action, provides.json) and the requirements. The
   * server's checks run where they always did: after the signature, before the requirements.
   *
   * @param action install or upgrade; null for a preview, which decides by whether the plugin is there
   */
  private PackageCheck.Checked checked( Path file, String fileName, Action action )
    throws PackageRefusedException, IOException {
    return PackageCheck.check( file, fileName, trusted, allowUnsigned, pkg -> {
      String id = pkg.manifest().id();
      serverChecks( pkg, action == null ? ( installed( id ) ? Action.UPGRADE : Action.INSTALL ) : action );
      return target( id );
    } );
  }

  /** The server's checks between the signature and the requirements: the parts, the action. */
  private void serverChecks( PluginPackage pkg, Action action ) throws PackageRefusedException {
    Manifest m = pkg.manifest();
    String who = m.name() + " " + m.version();
    if ( places( pkg ).isEmpty() ) {
      throw refused( Reason.BAD_MANIFEST, who + " has nothing to install on a Helix server (no server/ or pdi/ part)"
        + ( m.kind() == Manifest.Kind.LIBRARY ? "; it is a library: the plugins that use it carry their own copy" : "" ) );
    }
    checkAction( m, action, who );
  }

  /** What staging a package would do, without staging it (CWBA-563). */
  public record Preview( String id, String name, String version, Action action, String from, String sha256,
                         String signedBy, List<String> requires, List<String> data, boolean signIn,
                         List<String> warnings ) {
  }

  /**
   * Runs every check {@link #stage} runs and says what would change: install or upgrade (by whether the plugin is
   * there), from which version to which, and what the package requires. Writes nothing.
   */
  public Preview preview( Path file, String fileName ) throws PackageRefusedException, IOException {
    try ( PackageCheck.Checked c = checked( file, fileName, null ) ) {
      PluginPackage pkg = c.pkg();
      SignatureVerifier.Verified verified = c.verified();
      Manifest m = pkg.manifest();
      String id = m.id();
      checkReplaces( m, verified );
      Action action = installed( id ) ? Action.UPGRADE : Action.INSTALL;
      List<String> warnings = c.warnings();
      Manifest.Requires r = m.requires();
      List<String> requires = new ArrayList<>();
      if ( r.helix() != null ) {
        requires.add( "Helix " + r.helix() );
      }
      if ( r.java() != null ) {
        requires.add( "Java " + r.java() );
      }
      r.libraries().forEach( l -> requires.add( l.name() + " " + l.version() ) );
      r.plugins().forEach( x -> requires.add( x.id() + ( x.version() == null ? "" : " " + x.version() ) ) );
      return new Preview( id, m.name(), m.version().toString(), action,
        action == Action.UPGRADE ? installedVersion( id ).map( Object::toString ).orElse( null ) : null,
        pkg.sha256(), verified.keyId().orElse( null ), List.copyOf( requires ),
        m.data().stream().map( d -> d.root() + ":" + d.path() ).toList(), SignInSafety.appliesTo( m ),
        List.copyOf( warnings ) );
    }
  }

  private void checkAction( Manifest m, Action action, String who ) throws PackageRefusedException {
    String id = m.id();
    checkPermissions( m );
    if ( PluginParts.waiting( folders.system(), id ) ) {
      throw refused( Reason.CLASH, id + " already has a change waiting for the next start of the server" );
    }
    boolean installed = installed( id );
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

  /**
   * CWBA-1114: a plugin that {@code replaces} another takes over what is kept for it, so only a package signed with the
   * old plugin's key may, and only once the old plugin is off or being removed in the same apply.
   */
  private void checkReplaces( Manifest m, SignatureVerifier.Verified verified ) throws PackageRefusedException {
    if ( m.replaces().isEmpty() ) {
      return;
    }
    Optional<String> why;
    try {
      Layout server = PluginParts.server( folders.system() );
      java.util.Set<String> removing = new java.util.HashSet<>();
      for ( String old : m.replaces() ) {
        Path change = server.action( old );
        if ( Files.isRegularFile( change )
          && "remove".equals( JSON.readTree( change.toFile() ).path( "action" ).asText() ) ) {
          removing.add( old );
        }
      }
      why = com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissions.replacesRefusal( folders.system(), m,
        verified.keyId(), removing );
    } catch ( IOException e ) {
      throw refused( Reason.CLASH, "what this server keeps for the plugins " + m.id() + " replaces can't be read, so "
        + "it can't be checked" );
    }
    if ( why.isPresent() ) {
      throw refused( Reason.CLASH, why.get() );
    }
  }

  /**
   * CWBA-1114: a plugin declares only permission ids that are its own to declare: not one of the server's, not one
   * another installed plugin declares, not one kept for a removed plugin's role assignments.
   */
  private void checkPermissions( Manifest m ) throws PackageRefusedException {
    if ( m.permissions().isEmpty() ) {
      return;
    }
    Optional<String> why;
    try {
      why = com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissions.refusal( folders.system(), m,
        com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissionRegistrar.serverActionNames() );
    } catch ( IOException e ) {
      throw refused( Reason.CLASH, "the permissions this server has given out can't be read ("
        + com.crosswalkdata.platform.pluginmgr.permissions.PermissionRecord.FILE + "), so " + m.id()
        + "'s permissions can't be checked" );
    }
    if ( why.isPresent() ) {
      throw refused( Reason.CLASH, why.get() );
    }
  }

  /**
   * The server to check against: its provides.json, and the other plugins the manager installed, in system/ and in
   * the server's Kettle plugins (so two plugins can't claim one Kettle plugin folder).
   */
  private Resolver.Target target( String id ) throws IOException, PackageRefusedException {
    List<Manifest> others = new ArrayList<>( PluginParts.installed( folders.system(), clock ).stream()
      .filter( o -> !o.id().equals( id ) ).toList() );
    // plugins that ship with the server and carry their manifest in their own folder count too (CWBA-1116): a plugin
    // may require one (studio-reporting requires the reporting runtime and uses its permissions)
    java.util.Set<String> have = new java.util.HashSet<>();
    others.forEach( o -> have.add( o.id() ) );
    for ( Manifest m : com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissions.manifests( folders.system() )
      .values() ) {
      if ( !m.id().equals( id ) && !have.contains( m.id() )
        && com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissions.builtIn( folders.system(), m.id() )
        && com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissions.turnedOn( folders.system(), m.id() ) ) {
        others.add( m );
      }
    }
    if ( !Files.isRegularFile( folders.provides() ) ) {
      // a server built before the Plugin Manager (CWBA-554): nothing to check the plugin against
      throw refused( Reason.HELIX_VERSION, "This server has no " + PluginManagerFolders.ROOT
        + "/provides.json, so it can't tell whether " + id + " fits it. Plugins need a server built with the Plugin Manager." );
    }
    return Resolver.Target.server( ServerFacts.read( folders.system() ), List.copyOf( others ) );
  }

  /** The installed version: the manager's manifest (server part, else pdi part), else the folder's version.xml. */
  private Optional<Version> installedVersion( String id ) {
    Optional<Version> v = manifestVersion( folders.manifest( id ) );
    if ( v.isPresent() ) {
      return v;
    }
    v = PluginParts.installed( folders.system(), id ).map( Manifest::version );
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

  private static PackageRefusedException refused( Reason reason, String message ) {
    return new PackageRefusedException( List.of( new Refusal( reason, message ) ) );
  }
}
