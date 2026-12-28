/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.catalog.CatalogFiles;
import org.pentaho.helix.plugins.catalog.CatalogFreshness;
import org.pentaho.helix.plugins.catalog.CatalogOffers;
import org.pentaho.helix.plugins.catalog.CatalogSource;
import org.pentaho.helix.plugins.catalog.MirrorClient;
import org.pentaho.helix.plugins.catalog.PluginCatalog;
import org.pentaho.helix.plugins.catalog.PortalClient;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.helix.plugins.resolve.Resolver;
import org.pentaho.helix.plugins.resolve.ServerFacts;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.version.Version;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The license portal's plugin catalog on this server (CWBA-588): the link, what the catalog offers this server, and a
 * package downloaded from it. The files are helix-plugin-core's {@link CatalogFiles} in {@code .plugin-manager/}, the
 * same the {@code helix-plugins} command line reads, so the Plugins page and the command line offer the same. A
 * server without a link keeps using package files and bundles.
 *
 * <p>With {@code catalog-mirror} in {@code plugin-manager.properties} (CWBA-568) the catalog and packages come from that
 * internal mirror instead, with the same checks and no token; the link is then not needed.
 */
public class PortalCatalog {

  private final PluginManagerFolders folders;
  private final Clock clock;
  private final BiFunction<URI, String, ? extends CatalogSource> clients;
  private final Function<URI, ? extends CatalogSource> mirrors;

  public PortalCatalog( PluginManagerFolders folders, Clock clock ) {
    this( folders, clock, PortalClient::new, MirrorClient::new );
  }

  public PortalCatalog( PluginManagerFolders folders, Clock clock, BiFunction<URI, String, PortalClient> clients ) {
    this( folders, clock, clients, MirrorClient::new );
  }

  public PortalCatalog( PluginManagerFolders folders, Clock clock,
                        BiFunction<URI, String, ? extends CatalogSource> clients,
                        Function<URI, ? extends CatalogSource> mirrors ) {
    this.folders = folders;
    this.clock = clock;
    this.clients = clients;
    this.mirrors = mirrors;
  }

  /** The server isn't linked to the portal, and has no catalog mirror. */
  public static final class NotLinked extends Exception {
    public NotLinked() {
      super( "This server isn't linked to the license portal. Link it with a server link token from the portal, set"
        + " a catalog mirror, or install from package files." );
    }
  }

  /** Where the catalog comes from: the mirror when one is set, else the linked portal. */
  private CatalogSource source() throws IOException, NotLinked {
    return CatalogFiles.source( layout(), clients, mirrors ).orElseThrow( NotLinked::new );
  }

  private Layout layout() {
    return Layout.server( folders.system() );
  }

  /** Whether the server is linked, to which portal, when and by whom; and how many catalog keys it trusts. */
  public Map<String, Object> status() throws IOException {
    Map<String, Object> s = new LinkedHashMap<>();
    Optional<CatalogFiles.Link> link = CatalogFiles.link( layout() );
    s.put( "linked", link.isPresent() );
    link.ifPresent( l -> {
      s.put( "portal", l.portal().toString() );
      s.put( "linkedAt", l.linkedAt() == null ? null : l.linkedAt().toString() );
      s.put( "linkedBy", l.linkedBy() );
    } );
    s.put( "catalogKeys", CatalogFiles.catalogKeys( layout() ).active().size() );
    // CWBA-568: set in plugin-manager.properties, not here; when set, the catalog comes from it
    s.put( "mirror", CatalogFiles.mirror( layout() ).map( URI::toString ).orElse( null ) );
    // the newest catalog this server has accepted; an older one is refused
    Optional<CatalogFreshness.Seen> seen = CatalogFreshness.seen( layout() );
    s.put( "catalogGeneratedAt", seen.map( x -> x.generatedAt().toString() ).orElse( null ) );
    s.put( "catalogAgeDays", seen.map( x -> Math.max( 0, java.time.Duration.between( x.generatedAt(),
      clock.instant() ).toDays() ) ).orElse( null ) );
    return s;
  }

  public CatalogFiles.Link link( String portal, String token, String user ) throws IOException {
    return CatalogFiles.writeLink( layout(), CatalogFiles.portalUri( portal == null ? "" : portal ), token, user,
      clock.instant() );
  }

  public boolean unlink() throws IOException {
    return CatalogFiles.unlink( layout() );
  }

  /** The catalog, its signature checked against this server's catalog keys. */
  public PluginCatalog catalog() throws IOException, PackageRefusedException, NotLinked {
    return catalog( source() );
  }

  private PluginCatalog catalog( CatalogSource source ) throws IOException, PackageRefusedException {
    PortalClient.Fetched f = source.catalog();
    PluginCatalog c = PluginCatalog.read( f.json(), f.signature(), CatalogFiles.catalogKeys( layout() ) );
    // CWBA-568: never an older catalog than one this server already read
    CatalogFreshness.check( layout(), c, clock.instant() );
    return c;
  }

  /** This server, as packages are checked against it: its provides.json and every plugin the manager installed. */
  public Resolver.Target target() throws IOException, PackageRefusedException {
    if ( !Files.isRegularFile( folders.provides() ) ) {
      throw new PackageRefusedException( Refusal.Reason.HELIX_VERSION, "This server has no "
        + PluginManagerFolders.ROOT + "/provides.json, so the catalog can't tell which plugins fit it" );
    }
    List<Manifest> installed = PluginParts.installed( folders.system(), clock );
    return Resolver.Target.server( ServerFacts.read( folders.system() ), List.copyOf( installed ) );
  }

  /** What the catalog offers this server, as the Plugins page and the API show it. */
  public Map<String, Object> available( boolean beta ) throws IOException, PackageRefusedException, NotLinked {
    CatalogSource source = source();
    PluginCatalog c = catalog( source );
    CatalogOffers.Result r = CatalogOffers.of( c, target(), beta );
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "portal", CatalogFiles.link( layout() ).map( l -> l.portal().toString() ).orElse( null ) );
    body.put( "source", source.kind() );
    body.put( "mirror", "mirror".equals( source.kind() ) ? source.address().toString() : null );
    body.put( "signedBy", c.signedBy() );
    body.put( "generatedAt", c.generatedAt() );
    CatalogFreshness.Age age = CatalogFreshness.check( layout(), c, clock.instant() );
    body.put( "ageDays", age.days() );
    body.put( "old", age.old() );
    body.put( "ageWarning", age.old() ? age.warning() : null );
    body.put( "available", offers( r.available() ) );
    body.put( "updates", offers( r.updates() ) );
    List<Map<String, Object>> withdrawn = new ArrayList<>();
    for ( CatalogOffers.Withdrawn w : r.withdrawn() ) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "id", w.id() );
      m.put( "version", w.version().toString() );
      m.put( "reason", w.reason() );
      withdrawn.add( m );
    }
    body.put( "withdrawn", withdrawn );
    body.put( "notOffered", r.notOffered() );
    body.put( "skipped", c.skipped() );
    return body;
  }

  private static List<Map<String, Object>> offers( List<CatalogOffers.Offer> list ) {
    List<Map<String, Object>> out = new ArrayList<>();
    for ( CatalogOffers.Offer o : list ) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "id", o.id() );
      m.put( "name", o.name() );
      m.put( "installed", o.installed() == null ? null : o.installed().toString() );
      if ( o.offer() != null ) {
        m.put( "version", o.offer().version().toString() );
        m.put( "channel", o.offer().channel() );
        m.put( "size", o.offer().size() );
        m.put( "published", o.offer().published() );
        m.put( "license", o.offer().manifest().license() );
      }
      if ( o.newer() != null ) {
        m.put( "newerVersion", o.newer().version().toString() );
        m.put( "newerNotHere", o.why() );
      }
      out.add( m );
    }
    return out;
  }

  /**
   * A downloaded package, checked against the catalog's SHA-256, waiting to be staged like an uploaded file.
   *
   * @param kind {@code portal} or {@code mirror}
   * @param from the portal's or the mirror's address
   */
  public record Downloaded( Path file, String fileName, PluginCatalog.Entry entry, String kind, URI from ) {
    /** Where it came from, for the record: {@code portal:<url>/<file>} or {@code mirror:<url>/<file>}. */
    public String source() {
      return kind + ":" + from + "/" + fileName;
    }
  }

  /**
   * Downloads {@code id} (the version given, or the newest this server can run) into {@code dir}. Withdrawn versions
   * are refused.
   */
  public Downloaded download( String id, String version, boolean beta, Path dir ) throws IOException,
    PackageRefusedException, NotLinked {
    CatalogSource source = source();
    PluginCatalog c = catalog( source );
    Version wanted = version == null || version.isBlank() ? null : Version.parse( version );
    PluginCatalog.Entry e = CatalogOffers.choose( c, target(), id, wanted, beta ).orElseThrow( () ->
      new PackageRefusedException( Refusal.Reason.NOT_A_PACKAGE, c.plugin( id ).isEmpty()
        ? id + " isn't in the portal's catalog"
        : wanted != null ? id + " " + wanted + " isn't in the portal's catalog"
        : "The catalog has no version of " + id + " this server can run and doesn't have yet" ) );
    if ( e.withdrawn() ) {
      throw new PackageRefusedException( Refusal.Reason.NOT_A_PACKAGE, id + " " + e.version()
        + " has been withdrawn: " + e.withdrawnReason() );
    }
    String fileName = e.pluginId() + "-" + e.version() + ".hpk";
    Path file = dir.resolve( java.util.UUID.randomUUID() + ".hpk" );
    source.download( e, file, Limits.DEFAULT.packageBytes() );
    return new Downloaded( file, fileName, e, source.kind(), source.address() );
  }
}
