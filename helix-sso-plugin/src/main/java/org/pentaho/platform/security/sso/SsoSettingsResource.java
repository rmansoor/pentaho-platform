/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.access.PlatformAccess;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.util.PasswordHelper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * The console's Single sign-on screen: {@code /plugin/helix-sso/api/settings}. Administrators only
 * (Administer Security).
 * <ul>
 *   <li>{@code GET settings}: identity providers, the group-to-role map, the default role and
 *   automatic redirect, as {@code sso.properties} holds them, with the file's version. A client
 *   secret is never returned: only whether there is one, or the environment variable it comes from.</li>
 *   <li>{@code PUT settings}: replaces those settings, keeping everything else in the file. The new
 *   file is checked first; a mistake answers {@code 200 {"saved":false,"problem":...}} (the server's
 *   error page would replace an error body) and nothing is written. {@code 409} when the file changed
 *   since it was read. Saved settings apply at once, without a restart.</li>
 *   <li>{@code POST settings/test {"issuerUri"}} or {@code {"provider","preset"}}: reads the issuer's
 *   discovery document and keys, and reports each check (never the documents themselves). A preset's
 *   issuer is worked out first and returned as {@code issuer}.</li>
 *   <li>Provider presets ({@code provider}, {@code tenant}, {@code domain}...), claims and sign-in
 *   restrictions: GET returns them as written, with the issuer and claims a preset works out. A PUT
 *   registration that names its {@code provider} owns them all (absent = removed); one without
 *   {@code provider}, from an older screen, keeps them as written.</li>
 * </ul>
 * A client secret entered on the screen is stored as {@code ENC:...}. PUT and POST are CSRF-protected
 * (system/applicationContext-spring-security-csrf.xml) and refuse requests a browser marks as started
 * by another site.
 */
@Path( "/helix-sso/api/settings" )
public class SsoSettingsResource {

  private static final Log logger = LogFactory.getLog( SsoSettingsResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ID = "[A-Za-z0-9_-]{1,64}";
  private static final String ENV_NAME = "[A-Za-z_][A-Za-z0-9_]{0,127}";
  private static final Duration TIMEOUT = Duration.ofSeconds( 5 );
  private static final int MAX_DOCUMENT = 1 << 20;
  /** The registration keys this screen owns; service accounts, sso.link and the rest stay as written. */
  static final List<String> REGISTRATION_KEYS =
    List.of( "display-name", "provider", "issuer-uri", "client-id", "client-secret", "scopes", "bearer-audience",
      "tenant", "authority-host", "domain", "authorization-server", "user-pool-id", "region", "base-url", "realm",
      "user-name-claim", "groups-claim", "allowed-domains", "allowed-tenants", "trust-unverified-email", "role-map.*",
      "tenant-domains.*", "allow-unlisted-domains" );
  /** A private key instead of the client secret: edited in the file only, dropped when the screen sets a secret. */
  private static final List<String> CLIENT_KEY_KEYS = List.of( "client-auth", "client-key", "client-key-password", "client-key-id" );
  /** A preset's own settings: the JSON field and its key in {@code sso.registration.<id>.}. */
  static final Map<String, String> PRESET_KEYS = presetKeys();
  /** The preset settings each provider uses; any other is removed when the screen saves. */
  static final Map<IdentityProviders.Kind, Set<String>> PRESET_FIELDS = Map.of(
    IdentityProviders.Kind.ENTRA, Set.of( "tenant", "authority-host" ),
    IdentityProviders.Kind.OKTA, Set.of( "domain", "authorization-server" ),
    IdentityProviders.Kind.AUTH0, Set.of( "domain" ),
    IdentityProviders.Kind.COGNITO, Set.of( "user-pool-id", "region" ),
    IdentityProviders.Kind.KEYCLOAK, Set.of( "base-url", "realm" ) );

  private static Map<String, String> presetKeys() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put( "tenant", "tenant" );
    m.put( "authorityHost", "authority-host" );
    m.put( "domain", "domain" );
    m.put( "authorizationServer", "authorization-server" );
    m.put( "userPoolId", "user-pool-id" );
    m.put( "region", "region" );
    m.put( "baseUrl", "base-url" );
    m.put( "realm", "realm" );
    return java.util.Collections.unmodifiableMap( m );
  }

  private final SsoSettings live;
  private final SsoSettingsFile file;
  private final BooleanSupplier isAdministrator;
  private final Function<URI, Fetched> fetch;
  private final UnaryOperator<String> encrypt;

  public SsoSettingsResource( SsoSettings live, String path ) {
    // TODO CWBA-1290: the encrypt step below uses PasswordHelper, a core class; look up IPasswordService instead.
    this( live, new SsoSettingsFile( path ), () -> {
      IAuthorizationPolicy policy = PlatformAccess.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( FederatedUsersResource.ADMINISTER_SECURITY );
    }, SsoSettingsResource::httpGet, value -> new PasswordHelper().encrypt( value ) );
  }

  SsoSettingsResource( SsoSettings live, SsoSettingsFile file, BooleanSupplier isAdministrator,
                       Function<URI, Fetched> fetch, UnaryOperator<String> encrypt ) {
    this.live = live;
    this.file = file;
    this.isAdministrator = isAdministrator;
    this.fetch = fetch;
    this.encrypt = encrypt;
  }

  /**
   * A browser marks a request another site started ({@code Sec-Fetch-Site: cross-site} or
   * {@code same-site}). The console's own calls are {@code same-origin}; scripts and tools send no
   * such header. Refused besides the platform's CSRF token check, which is only on where the Helix
   * Security Web plugin enables it.
   */
  static boolean fromAnotherSite( String fetchSite ) {
    return fetchSite != null && ( fetchSite.equalsIgnoreCase( "cross-site" ) || fetchSite.equalsIgnoreCase( "same-site" ) );
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response get() throws IOException {
    if ( !isAdministrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    return json( describe( file.read() ) );
  }

  @PUT
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response put( @HeaderParam( "Sec-Fetch-Site" ) String fetchSite, String body ) throws IOException {
    if ( !isAdministrator.getAsBoolean() || fromAnotherSite( fetchSite ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    JsonNode in;
    try {
      in = JSON.readTree( body == null ? "" : body );
    } catch ( IOException e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    if ( in == null || !in.isObject() || !in.path( "version" ).isTextual() || !in.path( "registrations" ).isArray() ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    SsoSettingsFile.Snapshot current = file.read();
    Map<String, String> changes = new LinkedHashMap<>();
    Set<String> keep = new LinkedHashSet<>();
    try {
      collect( in, current.properties(), changes, keep, encrypt );
    } catch ( IllegalArgumentException e ) {
      return problem( e.getMessage() );
    }
    SsoSettingsFile.Saved saved;
    try {
      saved = file.write( in.path( "version" ).asText(), changes, key -> removed( key, keep ) );
    } catch ( SsoSettingsFile.StaleException e ) {
      return Response.status( Response.Status.CONFLICT ).build();
    } catch ( IllegalStateException e ) {
      return problem( e.getMessage() );
    }
    live.replaceWith( saved.settings() );
    auditRequireMappedGroup( current.properties(), changes );
    logger.info( "SSO settings saved by " + currentUser() + ": identity providers " + keep
      + ", " + countRoleMap( changes ) + " group(s) mapped to roles, automatic redirect "
      + saved.settings().autoRedirect() );
    ObjectNode out = describe( file.read() );
    out.put( "saved", true );
    return json( out );
  }

  @POST
  @Path( "test" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response test( @HeaderParam( "Sec-Fetch-Site" ) String fetchSite, String body ) {
    if ( !isAdministrator.getAsBoolean() || fromAnotherSite( fetchSite ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String issuer;
    URI discovery;
    try {
      JsonNode in = JSON.readTree( body == null ? "" : body );
      if ( in == null ) {
        return Response.status( Response.Status.BAD_REQUEST ).build();
      }
      issuer = in.path( "issuerUri" ).asText( "" ).trim();
      IdentityProviders.Kind kind = IdentityProviders.Kind.of( text( in, "provider" ) );
      if ( issuer.isEmpty() && kind != null && kind != IdentityProviders.Kind.OIDC ) {
        // a preset: work its issuer out from the same fields the file would hold
        JsonNode preset = in.path( "preset" );
        try {
          issuer = IdentityProviders.issuer( kind, "", name -> text( preset, presetField( name ) ) );
        } catch ( IllegalStateException e ) {
          ObjectNode out = JSON.createObjectNode();
          check( out.putArray( "checks" ), "issuer", false, e.getMessage() );
          out.put( "ok", false );
          return json( out );
        }
      }
      discovery = URI.create( issuer.endsWith( "/" ) ? issuer + ".well-known/openid-configuration"
        : issuer + "/.well-known/openid-configuration" );
    } catch ( IOException | IllegalArgumentException e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    String scheme = discovery.getScheme() == null ? "" : discovery.getScheme().toLowerCase();
    if ( discovery.getHost() == null || !( scheme.equals( "https" ) || scheme.equals( "http" ) ) ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    ObjectNode out = JSON.createObjectNode();
    out.put( "issuer", issuer );
    ArrayNode checks = out.putArray( "checks" );
    out.put( "ok", runChecks( issuer, discovery, checks ) );
    return json( out );
  }

  /** The JSON field holding a preset setting ({@code authority-host} -> {@code authorityHost}). */
  private static String presetField( String key ) {
    for ( Map.Entry<String, String> e : PRESET_KEYS.entrySet() ) {
      if ( e.getValue().equals( key ) ) {
        return e.getKey();
      }
    }
    return key;
  }

  /** Discovery document, issuer, endpoints, keys: stops at the first that fails. */
  private boolean runChecks( String issuer, URI discovery, ArrayNode checks ) {
    Fetched doc = fetch.apply( discovery );
    JsonNode config = doc.json();
    if ( config == null || !config.isObject() ) {
      check( checks, "discovery", false, doc.problem() != null ? doc.problem() : "the answer is not a JSON object" );
      return false;
    }
    check( checks, "discovery", true, discovery.toString() );
    String named = config.path( "issuer" ).asText( "" );
    // multi-tenant Microsoft Entra ID names a template: each token's issuer is the user's own tenant
    String expected = IdentityProviders.isEntraMultiTenant( issuer )
      ? IdentityProviders.entraIssuerFor( issuer, IdentityProviders.ENTRA_TENANT_PLACEHOLDER ) : issuer;
    if ( !named.equals( expected ) ) {
      // name it only when it is a short URL: the commonest mistake is a missing or extra '/'
      boolean url = named.length() <= 200 && named.matches( "https?://[^\\s\"'<>]+" );
      check( checks, "issuer", false, url ? "the document names " + named : "the document names another issuer" );
      return false;
    }
    check( checks, "issuer", true, issuer );
    List<String> missing = new ArrayList<>();
    for ( String endpoint : List.of( "authorization_endpoint", "token_endpoint", "jwks_uri" ) ) {
      if ( !config.path( endpoint ).isTextual() ) {
        missing.add( endpoint );
      }
    }
    if ( !missing.isEmpty() ) {
      check( checks, "endpoints", false, "missing " + String.join( ", ", missing ) );
      return false;
    }
    check( checks, "endpoints", true, "authorization, token and keys" );
    URI jwks;
    try {
      jwks = URI.create( config.path( "jwks_uri" ).asText() );
    } catch ( IllegalArgumentException e ) {
      check( checks, "keys", false, "jwks_uri is not a URL" );
      return false;
    }
    String scheme = jwks.getScheme() == null ? "" : jwks.getScheme().toLowerCase();
    if ( jwks.getHost() == null || !( scheme.equals( "https" ) || scheme.equals( "http" ) ) ) {
      check( checks, "keys", false, "jwks_uri is not an http(s) URL" );
      return false;
    }
    Fetched keys = fetch.apply( jwks );
    int count = keys.json() == null ? 0 : keys.json().path( "keys" ).size();
    if ( count == 0 ) {
      check( checks, "keys", false, keys.problem() != null ? keys.problem() : "no signing keys at jwks_uri" );
      return false;
    }
    check( checks, "keys", true, count + ( count == 1 ? " key" : " keys" ) );
    return true;
  }

  private static void check( ArrayNode checks, String id, boolean ok, String detail ) {
    ObjectNode c = checks.addObject();
    c.put( "id", id );
    c.put( "ok", ok );
    c.put( "detail", detail );
  }

  /** A fetched JSON document, or why there is none. */
  record Fetched( JsonNode json, String problem ) {
  }

  /**
   * GETs a JSON document. Redirects are followed (at most 3) only on the same scheme, host and port,
   * so the test cannot be bounced to another server. Only the parsed document or a short reason
   * comes back; the caller reports check results, never the document.
   */
  static Fetched httpGet( URI start ) {
    try {
      HttpClient client = HttpClient.newBuilder().connectTimeout( TIMEOUT ).followRedirects( HttpClient.Redirect.NEVER ).build();
      URI uri = start;
      HttpResponse<InputStream> response = null;
      for ( int hop = 0; ; hop++ ) {
        response = client.send(
          HttpRequest.newBuilder( uri ).timeout( TIMEOUT ).header( "Accept", "application/json" ).GET().build(),
          HttpResponse.BodyHandlers.ofInputStream() );
        int status = response.statusCode();
        if ( status < 300 || status >= 400 || status == 304 ) {
          break;
        }
        response.body().close();
        String location = response.headers().firstValue( "Location" ).orElse( null );
        if ( location == null || hop == 3 ) {
          return new Fetched( null, "HTTP " + status + " from " + start + ( location == null ? "" : ": too many redirects" ) );
        }
        URI next = uri.resolve( location );
        if ( !sameServer( uri, next ) ) {
          return new Fetched( null, "HTTP " + status + " from " + start + ": a redirect to another server is not followed" );
        }
        uri = next;
      }
      try ( InputStream in = response.body() ) {
        if ( response.statusCode() != 200 ) {
          return new Fetched( null, "HTTP " + response.statusCode() + " from " + start );
        }
        byte[] bytes = in.readNBytes( MAX_DOCUMENT + 1 );
        if ( bytes.length > MAX_DOCUMENT ) {
          return new Fetched( null, "the answer from " + start + " is larger than 1 MB" );
        }
        try {
          return new Fetched( JSON.readTree( bytes ), null );
        } catch ( IOException e ) {
          return new Fetched( null, "the answer from " + start + " is not JSON" );
        }
      }
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      return new Fetched( null, "interrupted" );
    } catch ( IOException | RuntimeException e ) {
      String what = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
      return new Fetched( null, "cannot reach " + start.getHost() + ": " + what );
    }
  }

  static boolean sameServer( URI a, URI b ) {
    return a.getScheme() != null && a.getScheme().equalsIgnoreCase( b.getScheme() )
      && a.getHost() != null && a.getHost().equalsIgnoreCase( b.getHost() ) && a.getPort() == b.getPort();
  }

  /** The screen's settings as the file holds them, never a secret's value. */
  private static ObjectNode describe( SsoSettingsFile.Snapshot snapshot ) {
    Properties p = snapshot.properties();
    SsoSettings effective = effective( p );
    ObjectNode out = JSON.createObjectNode();
    out.put( "version", snapshot.version() );
    ArrayNode registrations = out.putArray( "registrations" );
    for ( String id : list( p.getProperty( "sso.registrations" ) ) ) {
      String prefix = "sso.registration." + id + ".";
      ObjectNode r = registrations.addObject();
      r.put( "id", id );
      r.put( "displayName", value( p, prefix + "display-name" ) );
      // no key means shown
      r.put( "showOnSignIn", !"false".equalsIgnoreCase( value( p, prefix + "show-on-sign-in" ) ) );
      // a provider preset (provider=entra, tenant=...) works the issuer out: show it, so the screen can save
      SsoSettings.Registration resolved = effective == null ? null : effective.registration( id );
      String issuer = value( p, prefix + "issuer-uri" );
      r.put( "issuerUri", issuer == null && resolved != null ? resolved.issuerUri : issuer );
      r.put( "provider", resolved != null ? resolved.kind.id() : value( p, prefix + "provider" ) );
      // as written: the screen edits these; issuerUri above is what applies
      r.put( "issuerUriOverride", issuer );
      ObjectNode preset = r.putObject( "preset" );
      PRESET_KEYS.forEach( ( field, key ) -> preset.put( field, value( p, prefix + key ) ) );
      r.put( "userNameClaim", value( p, prefix + "user-name-claim" ) );
      r.put( "groupsClaim", value( p, prefix + "groups-claim" ) );
      r.put( "effectiveUserNameClaim", resolved != null ? resolved.userNameClaim : null );
      r.put( "effectiveGroupsClaim", resolved != null ? resolved.groupsClaim : null );
      list( value( p, prefix + "allowed-domains" ) ).forEach( r.putArray( "allowedDomains" )::add );
      list( value( p, prefix + "allowed-tenants" ) ).forEach( r.putArray( "allowedTenants" )::add );
      tenantDomainRows( p, prefix + "tenant-domains.", r.putArray( "tenantDomains" ) );
      r.put( "allowUnlistedDomains", Boolean.parseBoolean( value( p, prefix + "allow-unlisted-domains" ) ) );
      // edited in the file only; the screen says that there are some
      r.put( "tenantRoleMaps", p.stringPropertyNames().stream().filter( k -> k.startsWith( prefix + "tenant-role-map." ) )
        .map( k -> k.substring( ( prefix + "tenant-role-map." ).length() ).split( "\\.", 2 )[ 0 ].toLowerCase( Locale.ROOT ) )
        .distinct().count() );
      r.put( "trustUnverifiedEmail", Boolean.parseBoolean( value( p, prefix + "trust-unverified-email" ) ) );
      r.put( "requireMappedGroup", Boolean.parseBoolean( value( p, prefix + "require-mapped-group" ) ) );
      roleMapRows( p, prefix + "role-map.", r.putArray( "roleMap" ) );
      r.put( "clientId", value( p, prefix + "client-id" ) );
      ArrayNode scopes = r.putArray( "scopes" );
      String scopeList = value( p, prefix + "scopes" );
      ( scopeList == null ? List.of( "openid", "profile", "email" ) : list( scopeList ) ).forEach( scopes::add );
      r.put( "bearerAudience", value( p, prefix + "bearer-audience" ) );
      ObjectNode secret = r.putObject( "secret" );
      String s = value( p, prefix + "client-secret" );
      if ( "private_key_jwt".equals( value( p, prefix + "client-auth" ) ) ) {
        // where the key is, and anything about it, stays on the server
        secret.put( "kind", "key" );
      } else if ( s == null ) {
        secret.put( "kind", "none" );
      } else if ( s.startsWith( "env:" ) ) {
        secret.put( "kind", "env" );
        secret.put( "env", s.substring( "env:".length() ) );
      } else {
        secret.put( "kind", "value" );
      }
      int serviceAccounts = 0;
      for ( String key : p.stringPropertyNames() ) {
        if ( key.startsWith( prefix + "service-account." ) ) {
          serviceAccounts++;
        }
      }
      r.put( "serviceAccounts", serviceAccounts );
    }
    roleMapRows( p, "sso.role-map.", out.putArray( "roleMap" ) );
    String defaultRole = value( p, "sso.default-role" );
    out.put( "defaultRole", defaultRole == null ? "Authenticated" : defaultRole );
    out.put( "autoRedirect", Boolean.parseBoolean( value( p, "sso.auto-redirect" ) ) );
    return out;
  }

  /** The user-name domains of each tenant, by tenant. */
  private static void tenantDomainRows( Properties p, String keyPrefix, ArrayNode out ) {
    for ( String key : new TreeSet<>( p.stringPropertyNames() ) ) {
      if ( key.startsWith( keyPrefix ) ) {
        ObjectNode row = out.addObject();
        row.put( "tenant", key.substring( keyPrefix.length() ) );
        list( p.getProperty( key ) ).forEach( row.putArray( "domains" )::add );
      }
    }
  }

  /** The rows of a role map, by group. */
  private static void roleMapRows( Properties p, String keyPrefix, ArrayNode out ) {
    for ( String key : new TreeSet<>( p.stringPropertyNames() ) ) {
      if ( key.startsWith( keyPrefix ) ) {
        ObjectNode row = out.addObject();
        row.put( "group", key.substring( keyPrefix.length() ) );
        list( p.getProperty( key ) ).forEach( row.putArray( "roles" )::add );
      }
    }
  }

  /** The file's settings as they would load, to show worked-out values; null when the file has a mistake. */
  private static SsoSettings effective( Properties p ) {
    try {
      // secrets are not needed to show the settings: never read the environment or decrypt here
      return new SsoSettings( p, name -> "unused", value -> "unused" );
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  /** The registration, when the file names it by a provider preset without an issuer-uri; else null. */
  private static SsoSettings.Registration presetOnly( Properties current, String id ) {
    if ( value( current, "sso.registration." + id + ".issuer-uri" ) != null ) {
      return null;
    }
    SsoSettings settings = effective( current );
    return settings == null ? null : settings.registration( id );
  }

  /** The changes the request asks for; {@code keep} receives the identity providers that stay. */
  private static void collect( JsonNode in, Properties current, Map<String, String> changes, Set<String> keep,
                               UnaryOperator<String> encrypt ) {
    List<String> ids = new ArrayList<>();
    for ( JsonNode r : in.path( "registrations" ) ) {
      String id = r.path( "id" ).asText( "" ).trim();
      if ( !id.matches( ID ) ) {
        throw new IllegalArgumentException( "An identity provider id may only use letters, digits, '_' and '-' (1 to 64)." );
      }
      if ( !keep.add( id ) ) {
        throw new IllegalArgumentException( "The identity provider id '" + id + "' is used twice." );
      }
      ids.add( id );
      String prefix = "sso.registration." + id + ".";
      changes.put( prefix + "display-name", text( r, "displayName" ) );
      if ( r.has( "showOnSignIn" ) ) {
        // shown is the default: write only the exception
        changes.put( prefix + "show-on-sign-in", r.path( "showOnSignIn" ).asBoolean( true ) ? null : "false" );
      }
      // CWBA-1389: off is the default, so only on is written; not sent by an older console = kept as written
      if ( r.path( "requireMappedGroup" ).isBoolean() ) {
        changes.put( prefix + "require-mapped-group", r.path( "requireMappedGroup" ).asBoolean() ? "true" : null );
      }
      String issuer = text( r, "issuerUri" );
      if ( r.has( "roleMap" ) ) {
        // this provider's own map: when it has rows, the global map no longer applies to it
        roleRows( r.path( "roleMap" ), prefix + "role-map.", id, current, changes );
      }
      if ( r.has( "provider" ) ) {
        providerSettings( r, id, prefix, issuer, current, changes );
      } else {
        // an older screen: it knows no presets, so leave them as written
        SsoSettings.Registration preset = presetOnly( current, id );
        // the issuer a preset works out, sent back unchanged: keep following the preset (its tenant, domain...)
        changes.put( prefix + "issuer-uri", preset != null && preset.issuerUri.equals( issuer ) ? null : issuer );
      }
      changes.put( prefix + "client-id", text( r, "clientId" ) );
      List<String> scopes = new ArrayList<>();
      r.path( "scopes" ).forEach( s -> {
        if ( !s.asText( "" ).isBlank() ) {
          scopes.add( s.asText().trim() );
        }
      } );
      changes.put( prefix + "scopes", scopes.isEmpty() ? null : String.join( ",", scopes ) );
      changes.put( prefix + "bearer-audience", text( r, "bearerAudience" ) );
      JsonNode secret = r.path( "secret" );
      if ( !"keep".equals( secret.path( "kind" ).asText( "" ) ) ) {
        // a secret, or none, chosen on the screen replaces a key set in the file
        CLIENT_KEY_KEYS.forEach( key -> changes.put( prefix + key, null ) );
      }
      switch ( secret.path( "kind" ).asText( "" ) ) {
        case "keep" -> {
          if ( current.getProperty( prefix + "client-secret" ) == null
            && !list( current.getProperty( "sso.registrations" ) ).contains( id ) ) {
            throw new IllegalArgumentException( "Choose a client secret for the new identity provider '" + id + "'." );
          }
        }
        case "none" -> changes.put( prefix + "client-secret", null );
        case "env" -> {
          String name = secret.path( "env" ).asText( "" ).trim();
          if ( !name.matches( ENV_NAME ) ) {
            throw new IllegalArgumentException( "'" + name + "' is not an environment variable name." );
          }
          changes.put( prefix + "client-secret", "env:" + name );
        }
        case "value" -> {
          String value = secret.path( "value" ).asText( "" );
          if ( value.isBlank() ) {
            throw new IllegalArgumentException( "Enter the client secret for '" + id + "', or choose another option." );
          }
          // stored as ENC:... (the platform's password service), never as plain text
          changes.put( prefix + "client-secret", encrypt.apply( value.trim() ) );
        }
        default -> throw new IllegalArgumentException( "Choose how '" + id + "' gets its client secret." );
      }
    }
    changes.put( "sso.registrations", String.join( ",", ids ) );
    roleRows( in.path( "roleMap" ), "sso.role-map.", null, current, changes );
    String defaultRole = in.path( "defaultRole" ).asText( "" ).trim();
    if ( defaultRole.isEmpty() || defaultRole.contains( "," ) ) {
      throw new IllegalArgumentException( "Choose the role every single sign-on user gets." );
    }
    changes.put( "sso.default-role", defaultRole );
    changes.put( "sso.auto-redirect", Boolean.toString( in.path( "autoRedirect" ).asBoolean( false ) ) );
  }

  /**
   * A registration that names its provider: the preset, its fields, the claims and the sign-in
   * restrictions are all the screen's, so one left out is removed. {@code issuerUri} is the
   * provider's issuer for {@code oidc}, and an optional override for a preset.
   */
  private static void providerSettings( JsonNode r, String id, String prefix, String issuer, Properties current,
                                        Map<String, String> changes ) {
    IdentityProviders.Kind kind = IdentityProviders.Kind.of( text( r, "provider" ) );
    if ( kind == null ) {
      throw new IllegalArgumentException( "Choose a known kind of identity provider for '" + id + "'." );
    }
    boolean preset = kind != IdentityProviders.Kind.OIDC;
    changes.put( prefix + "provider", preset ? kind.id() : null );
    changes.put( prefix + "issuer-uri", issuer );
    JsonNode fields = r.path( "preset" );
    Set<String> used = PRESET_FIELDS.getOrDefault( kind, Set.of() );
    PRESET_KEYS.forEach( ( field, key ) -> changes.put( prefix + key, used.contains( key ) ? text( fields, field ) : null ) );
    changes.put( prefix + "user-name-claim", text( r, "userNameClaim" ) );
    changes.put( prefix + "groups-claim", text( r, "groupsClaim" ) );
    changes.put( prefix + "allowed-domains", joined( r.path( "allowedDomains" ), "allowed domain" ) );
    changes.put( prefix + "allowed-tenants", joined( r.path( "allowedTenants" ), "allowed tenant" ) );
    changes.put( prefix + "trust-unverified-email", r.path( "trustUnverifiedEmail" ).asBoolean( false ) ? "true" : null );
    // sent only where the screen shows them, for several Entra tenants; not sent = kept as written
    if ( r.path( "tenantDomains" ).isArray() ) {
      tenantDomains( r.path( "tenantDomains" ), prefix + "tenant-domains.", id, current, changes );
    }
    if ( r.path( "allowUnlistedDomains" ).isBoolean() ) {
      changes.put( prefix + "allow-unlisted-domains", r.path( "allowUnlistedDomains" ).asBoolean() ? "true" : null );
    }
  }

  /** Tenant rows as {@code <keyPrefix><tenant id>=<domain>,...}; a tenant that is not sent is removed. */
  private static void tenantDomains( JsonNode rows, String keyPrefix, String id, Properties current, Map<String, String> changes ) {
    Set<String> tenants = new LinkedHashSet<>();
    for ( JsonNode row : rows ) {
      String tenant = row.path( "tenant" ).asText( "" ).trim().toLowerCase( Locale.ROOT );
      if ( !EntraIdentity.isGuid( tenant ) ) {
        throw new IllegalArgumentException( "Enter each tenant's directory (tenant) ID for '" + id + "'." );
      }
      if ( !tenants.add( tenant ) ) {
        throw new IllegalArgumentException( "The tenant " + tenant + " is listed twice for '" + id + "'." );
      }
      String domains = joined( row.path( "domains" ), "domain" );
      if ( domains == null ) {
        throw new IllegalArgumentException( "Enter at least one domain for the tenant " + tenant + "." );
      }
      changes.put( keyPrefix + tenant, domains );
    }
    for ( String key : current.stringPropertyNames() ) {
      if ( key.startsWith( keyPrefix ) && !changes.containsKey( key ) ) {
        changes.put( key, null );
      }
    }
  }

  /** A JSON list as a comma-separated setting; null when empty. */
  private static String joined( JsonNode values, String what ) {
    List<String> out = new ArrayList<>();
    for ( JsonNode v : values ) {
      String s = v.asText( "" ).trim();
      if ( s.contains( "," ) ) {
        throw new IllegalArgumentException( "An " + what + " cannot contain a comma: '" + s + "'." );
      }
      if ( !s.isEmpty() ) {
        out.add( s );
      }
    }
    return out.isEmpty() ? null : String.join( ",", out );
  }

  /**
   * Group-to-role rows as {@code <keyPrefix><group>=<roles>}; a key under the prefix that is not sent is
   * removed. {@code scope} names the provider in messages (null: the global map).
   */
  private static void roleRows( JsonNode rows, String keyPrefix, String scope, Properties current, Map<String, String> changes ) {
    String where = scope == null ? "" : " for '" + scope + "'";
    Set<String> groups = new LinkedHashSet<>();
    for ( JsonNode row : rows ) {
      String group = row.path( "group" ).asText( "" ).trim();
      if ( group.isEmpty() ) {
        throw new IllegalArgumentException( "Every role mapping needs a group name." );
      }
      if ( !groups.add( group ) ) {
        throw new IllegalArgumentException( "The group '" + group + "' is mapped twice" + where + "." );
      }
      List<String> roles = new ArrayList<>();
      row.path( "roles" ).forEach( role -> {
        String name = role.asText( "" ).trim();
        if ( !name.isEmpty() ) {
          if ( name.contains( "," ) ) {
            throw new IllegalArgumentException( "A role name cannot contain a comma: '" + name + "'." );
          }
          roles.add( name );
        }
      } );
      if ( roles.isEmpty() ) {
        throw new IllegalArgumentException( "Choose at least one role for the group '" + group + "'" + where + "." );
      }
      changes.put( keyPrefix + group, String.join( ",", roles ) );
    }
    for ( String key : current.stringPropertyNames() ) {
      if ( key.startsWith( keyPrefix ) && !changes.containsKey( key ) ) {
        changes.put( key, null );
      }
    }
  }

  /** Settings of an identity provider that is no longer listed go with it. */
  private static boolean removed( String key, Set<String> keep ) {
    String id = null;
    if ( key.startsWith( "sso.registration." ) ) {
      String rest = key.substring( "sso.registration.".length() );
      int dot = rest.indexOf( '.' );
      id = dot < 0 ? rest : rest.substring( 0, dot );
    } else if ( key.startsWith( "sso.link." ) ) {
      id = key.substring( "sso.link.".length() );
    }
    return id != null && !keep.contains( id );
  }

  private static long countRoleMap( Map<String, String> changes ) {
    return changes.entrySet().stream().filter( e -> ( e.getKey().startsWith( "sso.role-map." ) || e.getKey().contains( ".role-map." ) ) && e.getValue() != null ).count();
  }

  private static String text( JsonNode node, String field ) {
    String value = node.path( field ).asText( "" ).trim();
    return value.isEmpty() ? null : value;
  }

  private static String value( Properties p, String key ) {
    String value = p.getProperty( key );
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static List<String> list( String value ) {
    if ( value == null ) {
      return List.of();
    }
    return Arrays.stream( value.split( "," ) ).map( String::trim ).filter( s -> !s.isEmpty() ).toList();
  }

  private static Response problem( String message ) {
    ObjectNode out = JSON.createObjectNode();
    out.put( "saved", false );
    out.put( "problem", message );
    return json( out );
  }

  private static Response json( ObjectNode body ) {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    return Response.ok( body.toString(), MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }

  /**
   * CWBA-1389: who turned require-mapped-group on or off, for which provider. It decides who may sign in, so each
   * change is in the audit log, besides the server log.
   */
  static void auditRequireMappedGroup( java.util.Properties before, Map<String, String> changes ) {
    for ( Map.Entry<String, String> c : changes.entrySet() ) {
      String key = c.getKey();
      if ( !key.startsWith( "sso.registration." ) || !key.endsWith( ".require-mapped-group" ) ) {
        continue;
      }
      boolean was = Boolean.parseBoolean( before.getProperty( key ) );
      boolean now = Boolean.parseBoolean( c.getValue() );
      if ( was == now ) {
        continue;
      }
      String id = key.substring( "sso.registration.".length(), key.length() - ".require-mapped-group".length() );
      String who = currentUser();
      logger.info( "SSO setting changed by " + who + ": " + key + " " + was + " -> " + now );
      com.crosswalkdata.platform.util.AuditTrail.record( com.crosswalkdata.platform.api.audit.AuditEvent
        .of( com.crosswalkdata.platform.api.audit.AuditEvent.SECURITY ).outcome( com.crosswalkdata.platform.api.audit.AuditEvent.Outcome.OK )
        .actor( who ).target( "single sign-on provider " + id )
        .detail( "only users whose groups give a role may sign in: " + ( now ? "on" : "off" ) + " (was " + ( was ? "on" : "off" )
          + ")" ) );
    }
  }

  private static String currentUser() {
    return PlatformAccess.session() == null ? "unknown" : PlatformAccess.session().getName();
  }
}
