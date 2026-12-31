/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.Activation;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseStatus;
import com.crosswalkdata.license.LicenseValidationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * CWDI-536: a server linked to the license portal fetches the newer revision of its own activation (a renewal, an
 * early end or a revocation, CWDI-527) and installs it, with no administrator step. It asks
 * {@code GET <portal>/api/v1/server/activation?activation=&revision=} with the server link token, and installs a newer
 * code through the same path as Administration &gt; License; the license reader refuses an older or conflicting
 * revision. Nothing is blocked when the portal can't be reached: the license stays as it is. Codes are never logged.
 */
public class HelixLicenseUpdates {

  /** The portal endpoint (CWDI-536). */
  public static final String PATH = "/api/v1/server/activation";

  private static final Logger log = LoggerFactory.getLogger( HelixLicenseUpdates.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final java.util.regex.Pattern CODE = java.util.regex.Pattern.compile( "HELIXACT-[A-Za-z0-9_-]+" );

  /** What a check did. */
  public enum Outcome {
    /** A newer revision was installed. */
    INSTALLED,
    /** The server has the newest revision. */
    UP_TO_DATE,
    /** The server isn't linked to the portal: nothing asked. */
    NOT_LINKED,
    /** No activation is installed (nothing to update): nothing asked. */
    NO_ACTIVATION,
    /** The portal refused the link token (revoked or expired), or doesn't know this activation. */
    REFUSED,
    /** The portal couldn't be reached, or answered something else. */
    UNREACHABLE,
    /** The portal's code was refused by the license reader (an older or conflicting revision, another machine). */
    INSTALL_REFUSED
  }

  /** The result of one check, for the console and the audit trail. */
  public record Result( Outcome outcome, String message, Long revision, Long newRevision ) {
    public Map<String, Object> toJson() {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "outcome", outcome.name() );
      m.put( "message", message );
      m.put( "revision", revision );
      m.put( "newRevision", newRevision );
      return m;
    }
  }

  /** The link this server has: the portal's address and its server link token. */
  public record Link( URI portal, String token ) { }

  private final Supplier<Optional<Link>> link;
  private final Supplier<LicenseStatus> status;
  private final Supplier<LicenseInstaller> installer;
  private final HttpClient http;
  private final Consumer<Result> installed;
  private Outcome lastLogged;

  /**
   * @param link      the portal link, or empty when the server isn't linked
   * @param status    the license as the server reads it now
   * @param installer installs an activation code (Administration &gt; License's path); looked up at each install
   * @param installed told about every install (the audit trail)
   */
  public HelixLicenseUpdates( Supplier<Optional<Link>> link, Supplier<LicenseStatus> status, Supplier<LicenseInstaller> installer,
                              HttpClient http, Consumer<Result> installed ) {
    this.link = link;
    this.status = status;
    this.installer = installer;
    this.http = http;
    this.installed = installed;
  }

  /** The setting in {@code .plugin-manager/plugin-manager.properties}: hours between checks; 0 turns them off. */
  public static final String HOURS_SETTING = "license-update-check-hours";
  static final double DEFAULT_HOURS = 6;
  /** The first check after start-up, once the server has settled. */
  static final Duration FIRST_CHECK = Duration.ofMinutes( 2 );

  private static volatile HelixLicenseUpdates server;
  private static java.util.concurrent.ScheduledExecutorService schedule;

  /**
   * The server's updater, reading the portal link and token from {@code system/.plugin-manager} (CWBA-588) and
   * installing through the server's {@code LicenseInstaller}; every install goes to the audit trail.
   */
  public static synchronized HelixLicenseUpdates configure( java.nio.file.Path system ) {
    org.pentaho.helix.plugins.stage.Layout layout = org.pentaho.helix.plugins.stage.Layout.server( system );
    server = new HelixLicenseUpdates( () -> {
      try {
        Optional<org.pentaho.helix.plugins.catalog.CatalogFiles.Link> l = org.pentaho.helix.plugins.catalog.CatalogFiles.link( layout );
        if ( l.isEmpty() ) {
          return Optional.empty();
        }
        return Optional.of( new Link( l.get().portal(), org.pentaho.helix.plugins.catalog.CatalogFiles.token( layout ) ) );
      } catch ( IOException e ) {
        throw new java.io.UncheckedIOException( e );
      }
    }, () -> HelixLicense.get().status(),
      () -> org.pentaho.platform.engine.core.system.PentahoSystem.get( LicenseInstaller.class ),
      HttpClient.newBuilder().connectTimeout( Duration.ofSeconds( 15 ) ).followRedirects( HttpClient.Redirect.NEVER ).build(),
      HelixLicenseUpdates::audit );
    return server;
  }

  /** The server's updater ({@link #configure}), or null before start-up. */
  public static HelixLicenseUpdates get() {
    return server;
  }

  /** Starts the regular checks ({@value #HOURS_SETTING}, default 6 hours; 0 or less: none). */
  public static synchronized void startSchedule( java.nio.file.Path system ) {
    stopSchedule();
    double hours = hours( system.resolve( ".plugin-manager" ).resolve( "plugin-manager.properties" ) );
    if ( hours <= 0 || server == null ) {
      log.info( "Helix license: no scheduled update checks ({}={})", HOURS_SETTING, hours );
      return;
    }
    long every = Math.max( 30_000L, (long) ( hours * 3_600_000L ) );
    java.util.concurrent.ScheduledExecutorService s = java.util.concurrent.Executors.newSingleThreadScheduledExecutor( r -> {
      Thread t = new Thread( r, "helix-license-updates" );
      t.setDaemon( true );
      return t;
    } );
    schedule = s;
    HelixLicenseUpdates updates = server;
    java.util.Random random = new java.util.Random();
    int[] failures = { 0 };
    Runnable[] tick = new Runnable[ 1 ];
    tick[ 0 ] = () -> {
      Result r = updates.check();
      // back off while the portal answers 5xx or can't be reached; any other answer resets it
      failures[ 0 ] = r.outcome() == Outcome.UNREACHABLE ? Math.min( failures[ 0 ] + 1, 30 ) : 0;
      if ( !s.isShutdown() ) {
        s.schedule( tick[ 0 ], nextDelay( every, failures[ 0 ], random.nextDouble() ),
          java.util.concurrent.TimeUnit.MILLISECONDS );
      }
    };
    s.schedule( tick[ 0 ], jitter( Math.min( FIRST_CHECK.toMillis(), every ), random.nextDouble() ),
      java.util.concurrent.TimeUnit.MILLISECONDS );
  }

  /** The longest wait after failures (24 hours), unless the interval itself is longer. */
  static final long MAX_BACK_OFF = Duration.ofHours( 24 ).toMillis();

  /**
   * The wait before the next check: the interval, doubled for each failed check in a row (a 5xx, a timeout, no
   * answer) up to {@link #MAX_BACK_OFF}, then ±10% at random so that many servers don't ask the portal together.
   *
   * @param random in [0, 1)
   */
  static long nextDelay( long every, int failures, double random ) {
    long cap = Math.max( every, MAX_BACK_OFF );
    long base = every;
    for ( int i = 0; i < failures && base < cap; i++ ) {
      base = Math.min( cap, base * 2 );
    }
    return jitter( base, random );
  }

  /** {@code millis} ±10%, at {@code random} in [0, 1). */
  static long jitter( long millis, double random ) {
    return Math.round( millis * ( 0.9 + 0.2 * random ) );
  }

  public static synchronized void stopSchedule() {
    if ( schedule != null ) {
      schedule.shutdownNow();
      schedule = null;
    }
  }

  static double hours( java.nio.file.Path properties ) {
    java.util.Properties p = new java.util.Properties();
    try ( java.io.Reader r = java.nio.file.Files.newBufferedReader( properties ) ) {
      p.load( r );
    } catch ( java.nio.file.NoSuchFileException e ) {
      return DEFAULT_HOURS;
    } catch ( IOException e ) {
      log.warn( "Helix license: {} can't be read; checking every {} hours", properties, DEFAULT_HOURS );
      return DEFAULT_HOURS;
    }
    String v = p.getProperty( HOURS_SETTING, "" ).trim();
    if ( v.isEmpty() ) {
      return DEFAULT_HOURS;
    }
    try {
      return Double.parseDouble( v );
    } catch ( NumberFormatException e ) {
      log.warn( "Helix license: {}={} isn't a number; checking every {} hours", HOURS_SETTING, v, DEFAULT_HOURS );
      return DEFAULT_HOURS;
    }
  }

  private static void audit( Result r ) {
    try {
      com.crosswalkdata.platform.util.AuditTrail.record( com.crosswalkdata.platform.api.audit.AuditEvent.of(
        com.crosswalkdata.platform.api.audit.AuditEvent.SECURITY ).outcome( com.crosswalkdata.platform.api.audit.AuditEvent.Outcome.OK )
        .actor( "license-updates" ).target( "license" )
        .detail( "license-update: revision " + r.newRevision() + " from the portal (was " + r.revision() + ")" ) );
    } catch ( RuntimeException | LinkageError e ) {
      log.warn( "Helix license: the update couldn't be audited: {}", e.toString() );
    }
  }

  /** Asks the portal once, and installs a newer revision. Never throws. */
  public synchronized Result check() {
    Result r = ask();
    if ( r.outcome() == Outcome.INSTALLED ) {
      log.info( "Helix license: installed revision {} from the portal (was {})", r.newRevision(), r.revision() );
      installed.accept( r );
    } else if ( r.outcome() != lastLogged && ( r.outcome() == Outcome.REFUSED || r.outcome() == Outcome.UNREACHABLE
      || r.outcome() == Outcome.INSTALL_REFUSED ) ) {
      // once per state change, so a portal that is down doesn't fill the log every check
      log.warn( "Helix license update check: {}", r.message() );
    }
    lastLogged = r.outcome();
    return r;
  }

  private Result ask() {
    Optional<Link> l;
    try {
      l = link.get();
    } catch ( RuntimeException e ) {
      return new Result( Outcome.NOT_LINKED, "The portal link can't be read: " + e.getMessage(), null, null );
    }
    if ( l.isEmpty() ) {
      return new Result( Outcome.NOT_LINKED, "This server isn't linked to the license portal.", null, null );
    }
    Optional<Activation> activation = activation();
    if ( activation.isEmpty() ) {
      return new Result( Outcome.NO_ACTIVATION, "No activation is installed, so there is nothing to update.", null, null );
    }
    UUID id = activation.get().getActivationId();
    long revision = activation.get().getLicense().getRevision();
    URI uri = URI.create( l.get().portal().toString().replaceAll( "/+$", "" ) + PATH + "?activation="
      + URLEncoder.encode( id.toString(), StandardCharsets.UTF_8 ) + "&revision=" + revision );
    HttpResponse<String> response;
    try {
      response = http.send( HttpRequest.newBuilder( uri ).timeout( Duration.ofSeconds( 30 ) )
        .header( "Authorization", "Bearer " + l.get().token() ).header( "Accept", "application/json" ).GET().build(),
        HttpResponse.BodyHandlers.ofString() );
    } catch ( IOException e ) {
      return new Result( Outcome.UNREACHABLE, "The license portal can't be reached (" + e.getClass().getSimpleName()
        + "). The license stays as it is.", revision, null );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      return new Result( Outcome.UNREACHABLE, "The check was interrupted.", revision, null );
    }
    switch ( response.statusCode() ) {
      case 204:
        return new Result( Outcome.UP_TO_DATE, "This server has the newest revision (" + revision + ").", revision, null );
      case 200:
        return install( response.body(), activation.get() );
      case 401:
      case 403:
        return new Result( Outcome.REFUSED, "The license portal refused the link token (revoked, expired or wrong):"
          + " link the server again with a new server link token.", revision, null );
      case 404:
        return new Result( Outcome.REFUSED, "The license portal doesn't know this server's activation (released, or"
          + " in another organization).", revision, null );
      default:
        return new Result( Outcome.UNREACHABLE, "The license portal answered HTTP " + response.statusCode()
          + ". The license stays as it is.", revision, null );
    }
  }

  private Result install( String body, Activation installed ) {
    UUID id = installed.getActivationId();
    long revision = installed.getLicense().getRevision();
    String code;
    long newRevision;
    try {
      JsonNode n = JSON.readTree( body );
      code = n.path( "code" ).asText( "" );
      newRevision = n.path( "revision" ).asLong( -1 );
      if ( !id.toString().equals( n.path( "activation" ).asText() ) || !CODE.matcher( code ).matches() ) {
        return new Result( Outcome.UNREACHABLE, "The license portal's answer isn't an update of this server's"
          + " activation.", revision, null );
      }
    } catch ( IOException e ) {
      return new Result( Outcome.UNREACHABLE, "The license portal's answer can't be read.", revision, null );
    }
    // Only an update of this server's own license: same license, same organization, a newer revision. The installer
    // then checks the signature against the key this server already trusts, as for a manual install.
    try {
      LicensePayload offered = Activation.decode( code ).getLicense();
      LicensePayload mine = installed.getLicense();
      if ( !offered.getLicenseId().equals( mine.getLicenseId() )
        || !java.util.Objects.equals( offered.getOrganizationId(), mine.getOrganizationId() ) ) {
        return new Result( Outcome.INSTALL_REFUSED, "The portal's code is for another license or organization; it"
          + " wasn't installed.", revision, null );
      }
      if ( offered.getRevision() <= revision ) {
        return new Result( Outcome.INSTALL_REFUSED, "The portal's code isn't newer than the installed revision "
          + revision + "; it wasn't installed.", revision, offered.getRevision() );
      }
      newRevision = offered.getRevision();
    } catch ( com.crosswalkdata.license.LicenseException e ) {
      return new Result( Outcome.UNREACHABLE, "The license portal's code can't be read.", revision, null );
    }
    try {
      LicenseInstaller i = installer.get();
      if ( i == null ) {
        return new Result( Outcome.INSTALL_REFUSED, "This server has no license library.", revision, newRevision );
      }
      i.activate( code );
    } catch ( LicenseInstallException e ) {
      return new Result( Outcome.INSTALL_REFUSED, "The portal's revision " + newRevision + " was refused: "
        + e.getMessage(), revision, newRevision );
    }
    return new Result( Outcome.INSTALLED, "Installed revision " + newRevision + " from the license portal (was "
      + revision + ").", revision, newRevision );
  }

  /** The installed activation, whatever its state (an ended license can still receive a renewal). */
  private Optional<Activation> activation() {
    try {
      return Optional.ofNullable( status.get() ).flatMap( LicenseStatus::getResult )
        .map( LicenseValidationResult::getActivation );
    } catch ( RuntimeException e ) {
      return Optional.empty();
    }
  }
}
