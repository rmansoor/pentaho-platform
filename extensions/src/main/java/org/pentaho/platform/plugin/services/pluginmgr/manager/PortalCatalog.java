/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.catalog.CatalogFiles;
import org.pentaho.helix.plugins.catalog.CatalogOffers;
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

/**
 * The license portal's plugin catalog on this server (CWBA-588): the link, what the catalog offers this server, and a
 * package downloaded from it. The files are helix-plugin-core's {@link CatalogFiles} in {@code .plugin-manager/}, the
 * same the {@code helix-plugins} command line reads, so the Plugins page and the command line offer the same. A
 * server without a link keeps using package files and bundles.
 */
public class PortalCatalog {

  private final PluginManagerFolders folders;
  private final Clock clock;
  private final BiFunction<URI, String, PortalClient> clients;

  public PortalCatalog( PluginManagerFolders folders, Clock clock ) {
    this( folders, clock, PortalClient::new );
  }

  public PortalCatalog( PluginManagerFolders folders, Clock clock, BiFunction<URI, String, PortalClient> clients ) {
    this.folders = folders;
    this.clock = clock;
    this.clients = clients;
  }

  /** The server isn't linked to the portal. */
  public static final class NotLinked extends Exception {
    public NotLinked() {
      super( "This server isn't linked to the license portal. Link it with a server link token from the portal, or"
        + " install from package files." );
    }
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
    CatalogFiles.Link link = CatalogFiles.link( layout() ).orElseThrow( NotLinked::new );
    PortalClient.Fetched f = clients.apply( link.portal(), CatalogFiles.token( layout() ) ).catalog();
    return PluginCatalog.read( f.json(), f.signature(), CatalogFiles.catalogKeys( layout() ) );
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
    PluginCatalog c = catalog();
    CatalogOffers.Result r = CatalogOffers.of( c, target(), beta );
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "portal", CatalogFiles.link( layout() ).map( l -> l.portal().toString() ).orElse( null ) );
    body.put( "signedBy", c.signedBy() );
    body.put( "generatedAt", c.generatedAt() );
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

  /** A downloaded package, checked against the catalog's SHA-256, waiting to be staged like an uploaded file. */
  public record Downloaded( Path file, String fileName, PluginCatalog.Entry entry, URI portal ) { }

  /**
   * Downloads {@code id} (the version given, or the newest this server can run) into {@code dir}. Withdrawn versions
   * are refused.
   */
  public Downloaded download( String id, String version, boolean beta, Path dir ) throws IOException,
    PackageRefusedException, NotLinked {
    PluginCatalog c = catalog();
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
    CatalogFiles.Link link = CatalogFiles.link( layout() ).orElseThrow( NotLinked::new );
    String fileName = e.pluginId() + "-" + e.version() + ".hpk";
    Path file = dir.resolve( java.util.UUID.randomUUID() + ".hpk" );
    clients.apply( link.portal(), CatalogFiles.token( layout() ) ).download( e, file, Limits.DEFAULT.packageBytes() );
    return new Downloaded( file, fileName, e, link.portal() );
  }
}
