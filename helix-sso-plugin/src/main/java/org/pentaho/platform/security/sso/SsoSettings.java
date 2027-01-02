/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.util.PasswordHelper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

/**
 * The plugin's configuration, read at start-up from {@code system/helix-sso/sso.properties} and
 * checked then, so a mistake stops the plugin with a message instead of failing at sign-in. Saving
 * from the console's Single sign-on screen checks the new file the same way, then
 * {@linkplain #replaceWith replaces} the values without a restart.
 * <pre>
 * sso.registrations=keycloak
 * sso.registration.keycloak.display-name=Company sign-in     (the id when empty)
 * sso.registration.keycloak.show-on-sign-in=true      (false: no button on the sign-in page; its own sign-in
 *                                                    address and bearer tokens still work)
 * sso.registration.keycloak.issuer-uri=https://idp.example.com/realms/helix
 * sso.registration.keycloak.client-id=helix-server
 * sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
 * sso.registration.keycloak.scopes=openid,profile,email
 * sso.registration.keycloak.bearer-audience=helix-server
 * sso.registration.keycloak.service-account.&lt;client id&gt;=&lt;Helix user&gt;
 * sso.registration.entra.provider=entra             (a preset: entra, google, okta, auth0, cognito, keycloak, oidc)
 * sso.registration.entra.tenant=organizations       (preset settings: tenant, authority-host, domain,
 *                                                    authorization-server, user-pool-id, region, base-url, realm)
 * sso.registration.entra.allowed-tenants=&lt;tid&gt;,...  (required for multi-tenant Entra; * = any)
 * sso.registration.google.allowed-domains=example.com
 * sso.registration.&lt;id&gt;.user-name-claim=email      (per provider; else the preset's, else sso.user-name-claim)
 * sso.registration.&lt;id&gt;.groups-claim=cognito:groups
 * sso.registration.&lt;id&gt;.trust-unverified-email=false
 * sso.registration.&lt;id&gt;.require-mapped-group=false  (CWBA-1389: refuse users whose groups give no role)
 * sso.user-name-claim=preferred_username
 * sso.groups-claim=groups
 * sso.default-role=Authenticated
 * sso.role-map.&lt;group&gt;=&lt;Pentaho role&gt;[,&lt;role&gt;...]
 * sso.reserved-user-names=admin,breakglass
 * sso.link.&lt;id&gt;=&lt;local user&gt;[,&lt;local user&gt;...] or *
 * sso.user-store=repository
 * sso.auto-redirect=false                           (true needs exactly one provider shown on sign-in)
 * sso.tokens.enabled=true
 * sso.tokens.default-days=90
 * sso.tokens.max-days=365
 * sso.tokens.max-per-user=10
 * sso.post-login-url=/console/home
 * </pre>
 * A client secret written {@code env:NAME} is read from the environment variable {@code NAME}; one
 * written {@code ENC:...} (as the console stores it) is decrypted with the platform's password service.
 */
public class SsoSettings {

  /** A private key file to sign in to the identity provider with ({@link ClientKeys}). Never prints its password. */
  static final class ClientKey {
    final String path;
    final String password;
    /** The provider's name for the key ({@code kid}), or null. */
    final String id;

    ClientKey( String path, String password, String id ) {
      this.path = path;
      this.password = password;
      this.id = id;
    }

    @Override
    public boolean equals( Object o ) {
      return o instanceof ClientKey k && path.equals( k.path ) && password.equals( k.password ) && Objects.equals( id, k.id );
    }

    @Override
    public int hashCode() {
      return Objects.hash( path, id );
    }

    @Override
    public String toString() {
      return "ClientKey{" + path + "}";
    }
  }

  /** One configured identity provider. */
  public static final class Registration {
    public final String id;
    public final String displayName;
    public final String issuerUri;
    public final String clientId;
    public final String clientSecret;
    public final Set<String> scopes;
    /** The audience bearer tokens must carry to be accepted on the API; null = bearer tokens off. */
    public final String bearerAudience;
    /** Client id of a client-credentials token -> the Helix user it acts as. */
    public final Map<String, String> serviceAccounts;
    /** The provider preset ({@code provider}); {@link IdentityProviders.Kind#OIDC} when none is named. */
    public final IdentityProviders.Kind kind;
    /** The claim that names the user: this registration's, else the preset's, else {@code sso.user-name-claim}. */
    public final String userNameClaim;
    /** The claim holding the groups: this registration's, else the preset's, else {@code sso.groups-claim}. */
    public final String groupsClaim;
    /** Lower-case email domains (or Google Workspace {@code hd}) allowed to sign in; empty = any. */
    public final Set<String> allowedDomains;
    /** Entra tenant ids ({@code tid}) allowed to sign in; empty = any; {@code *} = any, said explicitly. */
    public final Set<String> allowedTenants;
    /** Accept an {@code email} user name that the provider does not mark {@code email_verified}. */
    public final boolean trustUnverifiedEmail;
    /**
     * This provider's own group-to-role map ({@code role-map.<group>}); empty = the global
     * {@code sso.role-map}. A provider with its own map uses only that one.
     */
    public final Map<String, List<String>> roleMap;
    /** Multi-tenant Entra: lower-case domain of a user name -> the only tenant that may claim such names. */
    public final Map<String, String> tenantDomains;
    /** Multi-tenant Entra: let any allowed tenant claim new names outside {@link #tenantDomains}. */
    public final boolean allowUnlistedDomains;
    /**
     * Entra: where to read the groups of someone in too many for the ID token ({@link GraphGroups}); null =
     * {@code graph-groups} is off.
     */
    public final String graphHost;
    /** Google: lower-case email address to the roles it gives ({@link NamedUserRoles}), besides the default role. */
    public final Map<String, List<String>> userRoles;
    /** The key that replaces {@link #clientSecret}; null = a secret, or a public client. */
    final ClientKey clientKey;
    /** Several Entra tenants: tenant id to its own group-to-role map ({@link TenantRoles}). */
    final Map<String, Map<String, List<String>>> tenantRoleMaps;
    /** Several Entra tenants: those that also get the administrator roles of the shared role map. */
    final Set<String> adminTenants;
    /** More issuers of this provider's access tokens ({@link BearerTokens}); with several Entra tenants, with {@code {tenantid}}. */
    final List<String> bearerIssuers;
    /**
     * CWBA-953: send a PKCE challenge (S256) with each sign-in ({@code pkce}, default true). Off only for a provider
     * that refuses the extra parameters; a public client gets PKCE anyway.
     */
    public final boolean pkce;
    /**
     * CWBA-1389: refuse someone whose groups (or app roles) map to no role beyond the default role, and who has no role
     * by name ({@code require-mapped-group}, default false). Otherwise they are let in with the default role only.
     */
    public final boolean requireMappedGroup;

    Registration( String id, String displayName, String issuerUri, String clientId, String clientSecret,
                  Set<String> scopes ) {
      this( id, displayName, issuerUri, clientId, clientSecret, scopes, null, Map.of() );
    }

    Registration( String id, String displayName, String issuerUri, String clientId, String clientSecret,
                  Set<String> scopes, String bearerAudience, Map<String, String> serviceAccounts ) {
      this( id, displayName, issuerUri, clientId, clientSecret, scopes, bearerAudience, serviceAccounts,
        IdentityProviders.Kind.OIDC, "preferred_username", "groups", Set.of(), Set.of(), false, Map.of(), Map.of(), false, null, Map.of(), null, Map.of(), Set.of(), List.of(), true, false );
    }

    Registration( String id, String displayName, String issuerUri, String clientId, String clientSecret,
                  Set<String> scopes, String bearerAudience, Map<String, String> serviceAccounts,
                  IdentityProviders.Kind kind, String userNameClaim, String groupsClaim, Set<String> allowedDomains,
                  Set<String> allowedTenants, boolean trustUnverifiedEmail, Map<String, List<String>> roleMap,
                  Map<String, String> tenantDomains, boolean allowUnlistedDomains, String graphHost,
                  Map<String, List<String>> userRoles, ClientKey clientKey,
                  Map<String, Map<String, List<String>>> tenantRoleMaps, Set<String> adminTenants,
                  List<String> bearerIssuers, boolean pkce, boolean requireMappedGroup ) {
      this.id = id;
      this.displayName = displayName;
      this.issuerUri = issuerUri;
      this.clientId = clientId;
      this.clientSecret = clientSecret;
      this.scopes = scopes;
      this.bearerAudience = bearerAudience;
      this.serviceAccounts = serviceAccounts;
      this.kind = kind;
      this.userNameClaim = userNameClaim;
      this.groupsClaim = groupsClaim;
      this.allowedDomains = allowedDomains;
      this.allowedTenants = allowedTenants;
      this.trustUnverifiedEmail = trustUnverifiedEmail;
      this.roleMap = roleMap;
      this.tenantDomains = tenantDomains;
      this.allowUnlistedDomains = allowUnlistedDomains;
      this.graphHost = graphHost;
      this.userRoles = userRoles;
      this.clientKey = clientKey;
      this.tenantRoleMaps = tenantRoleMaps;
      this.adminTenants = adminTenants;
      this.bearerIssuers = bearerIssuers;
      this.pkce = pkce;
      this.requireMappedGroup = requireMappedGroup;
    }

    /** Where a sign-in through this identity provider starts, relative to the web application. */
    public String startUrl() {
      return "oauth2/authorization/" + id;
    }

    /**
     * True for Microsoft Entra ID with {@code tenant=organizations} or {@code common}: ID tokens carry
     * the issuer of the user's own tenant, checked against {@link #allowedTenants}.
     */
    public boolean entraMultiTenant() {
      return IdentityProviders.isEntraMultiTenant( issuerUri );
    }

    /** True for a Google registration, by preset or by issuer. */
    boolean google() {
      return kind == IdentityProviders.Kind.GOOGLE || IdentityProviders.isGoogle( issuerUri );
    }

    /** True for an Amazon Cognito user pool, by preset or by issuer. */
    boolean cognito() {
      return kind == IdentityProviders.Kind.COGNITO || issuerUri.startsWith( "https://cognito-idp." );
    }

    /** True for a tenant this registration names, not just lets in with {@code *}. */
    boolean names( String tenant ) {
      return tenant != null && ( allowedTenants.contains( tenant ) || adminTenants.contains( tenant ) || tenantRoleMaps.containsKey( tenant ) );
    }

    /** True for any Microsoft Entra ID registration: its users are known by {@link EntraIdentity}. */
    public boolean entra() {
      return kind == IdentityProviders.Kind.ENTRA || IdentityProviders.entraTenant( issuerUri ) != null;
    }

    /** True when people of more than one Entra tenant may sign in: two or more ids, or {@code *}. */
    boolean severalTenants() {
      return entraMultiTenant() && ( allowedTenants.size() != 1 || allowedTenants.contains( "*" ) );
    }

    /** True when {@link #allowedTenants} lets this tenant in and no other. */
    boolean onlyTenantAllowed( String tenant ) {
      return allowedTenants.equals( Set.of( tenant ) );
    }

    /** The tenant that {@link #tenantDomains} gives this user name's domain to, or null. */
    String tenantOwning( String userName ) {
      int at = userName.lastIndexOf( '@' );
      return at < 0 ? null : tenantDomains.get( userName.substring( at + 1 ).toLowerCase( Locale.ROOT ) );
    }
  }

  private static final String ID = "[A-Za-z0-9_-]{1,64}";

  /** One reading of the file; replaced as a whole when the settings are saved from the console. */
  private static final class Values {
    private final List<Registration> registrations;
    /** Registrations left out because they are exactly the example provider earlier versions shipped. */
    private final List<String> skippedShippedDefaults;
    private final String userNameClaim;
    private final String groupsClaim;
    private final String defaultRole;
    private final String postLoginUrl;
    private final Map<String, List<String>> roleMap;
    private final Set<String> reservedUserNames;
    private final Map<String, Set<String>> links;
    private final boolean userStoreEnabled;
    private final boolean autoRedirect;
    /** Providers with {@code show-on-sign-in=false}: they get no button, nothing else changes. */
    private final Set<String> hiddenOnSignIn;
    private final boolean tokensEnabled;
    private final int tokenDefaultDays;
    private final int tokenMaxDays;
    private final int tokenMaxPerUser;

    Values( Properties properties, UnaryOperator<String> environment, UnaryOperator<String> decrypt ) {
      Props reader = new Props( properties );
      this.userNameClaim = reader.get( "sso.user-name-claim", "preferred_username" );
      this.groupsClaim = reader.get( "sso.groups-claim", "groups" );
      this.defaultRole = reader.get( "sso.default-role", "Authenticated" );
      this.postLoginUrl = reader.get( "sso.post-login-url", "/console/home" );
      if ( !postLoginUrl.startsWith( "/" ) || postLoginUrl.startsWith( "//" ) || postLoginUrl.contains( ".." ) ) {
        throw invalid( "sso.post-login-url must be a path in the server, starting with one '/'" );
      }
      this.roleMap = reader.roleMap();
      Set<String> reserved = new LinkedHashSet<>();
      for ( String name : reader.listOr( "sso.reserved-user-names", List.of( "admin" ) ) ) {
        reserved.add( name.toLowerCase( Locale.ROOT ) );
      }
      this.reservedUserNames = Collections.unmodifiableSet( reserved );
      String store = reader.get( "sso.user-store", "repository" ).toLowerCase( Locale.ROOT );
      if ( !store.equals( "repository" ) && !store.equals( "none" ) ) {
        throw invalid( "sso.user-store must be 'repository' or 'none', not '" + store + "'" );
      }
      this.userStoreEnabled = store.equals( "repository" );
      this.registrations = Collections.unmodifiableList( reader.registrations( environment, decrypt, userNameClaim, groupsClaim ) );
      this.skippedShippedDefaults = Collections.unmodifiableList( reader.skipped );
      this.links = Collections.unmodifiableMap( reader.links( registrations ) );
      for ( Registration r : registrations ) {
        if ( !userStoreEnabled && !r.userRoles.isEmpty() ) {
          // without it, nobody would notice that an address has a new owner
          throw invalid( "sso.registration." + r.id + ".user-roles needs sso.user-store=repository" );
        }
      }
      Set<String> hidden = new LinkedHashSet<>();
      for ( Registration r : registrations ) {
        // no key means shown, so servers set up before this setting keep their buttons
        String show = reader.get( "sso.registration." + r.id + ".show-on-sign-in", "true" ).toLowerCase( Locale.ROOT );
        if ( !show.equals( "true" ) && !show.equals( "false" ) ) {
          throw invalid( "sso.registration." + r.id + ".show-on-sign-in must be true or false" );
        }
        if ( show.equals( "false" ) ) {
          hidden.add( r.id );
        }
      }
      this.hiddenOnSignIn = Collections.unmodifiableSet( hidden );
      long shown = registrations.size() - hidden.size();
      boolean redirect = Boolean.parseBoolean( reader.get( "sso.auto-redirect", "false" ) );
      if ( redirect && shown > 1 ) {
        if ( skippedShippedDefaults.isEmpty() ) {
          throw invalid( "sso.auto-redirect=true needs exactly one identity provider shown on the sign-in page" );
        }
        // the providers left after skipping the old example: show the sign-in page rather than stop the plugin
        redirect = false;
      }
      // none shown: nothing to go to, so the sign-in page shows the password form
      this.autoRedirect = redirect && shown == 1;
      this.tokensEnabled = Boolean.parseBoolean( reader.get( "sso.tokens.enabled", "true" ) );
      this.tokenMaxDays = reader.number( "sso.tokens.max-days", 365, 1, 3650 );
      this.tokenDefaultDays = reader.number( "sso.tokens.default-days", Math.min( 90, tokenMaxDays ), 1, tokenMaxDays );
      this.tokenMaxPerUser = reader.number( "sso.tokens.max-per-user", 10, 1, 1000 );
    }
  }

  private static final Log logger = LogFactory.getLog( SsoSettings.class );

  /** The example provider earlier versions shipped in sso.properties, active, pointing at a local test Keycloak. */
  static final String OLD_DEFAULT_ID = "keycloak";
  static final String OLD_DEFAULT_ISSUER = "http://localhost:8180/realms/helix";
  static final String OLD_DEFAULT_CLIENT_ID = "helix-server";
  static final String OLD_DEFAULT_SECRET = "change-me";

  private volatile Values v;
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

  /** Decrypts an {@code ENC:} value with the platform's password service (as tray.properties and Carte do). */
  // TODO CWBA-1290: PasswordHelper is a core class; look up IPasswordService instead.
  static final UnaryOperator<String> PLATFORM_DECRYPT = value -> new PasswordHelper().getPassword( value );

  public SsoSettings( Properties properties ) {
    this( properties, System::getenv );
  }

  SsoSettings( Properties properties, UnaryOperator<String> environment ) {
    this( properties, environment, PLATFORM_DECRYPT );
  }

  SsoSettings( Properties properties, UnaryOperator<String> environment, UnaryOperator<String> decrypt ) {
    this.v = new Values( properties, environment, decrypt );
  }

  public static SsoSettings load( String path ) throws IOException {
    SsoSettings settings = new SsoSettings( read( Path.of( path ) ) );
    for ( Registration r : settings.registrations() ) {
      if ( !r.pkce ) {
        logger.info( "SSO: identity provider " + r.id + " signs in without PKCE (sso.registration." + r.id
          + ".pkce=false in " + path + "). Turn it back on unless the provider refuses it." );
      }
    }
    if ( !settings.v.skippedShippedDefaults.isEmpty() ) {
      logger.error( "SSO: identity provider " + settings.v.skippedShippedDefaults + " in " + path + " is the example that"
        + " earlier versions of the plugin shipped (a local test Keycloak), so it is not offered for sign-in and its"
        + " groups get no roles. Configure your own identity provider in Administration > Single sign-on, and remove"
        + " this one there." );
    }
    return settings;
  }

  /**
   * The registrations left out of {@link #registrations()} because they are exactly the example provider that
   * earlier versions shipped in sso.properties; empty normally.
   */
  public List<String> skippedShippedDefaults() {
    return v.skippedShippedDefaults;
  }

  static Properties read( Path path ) throws IOException {
    Properties properties = new Properties();
    try ( InputStream in = Files.newInputStream( path );
          InputStreamReader text = new InputStreamReader( in, StandardCharsets.UTF_8 ) ) {
      properties.load( text );
    }
    return properties;
  }

  /**
   * Takes over another reading of the file (already checked: it was constructed), then tells the
   * listeners. Everything that reads the settings at each use sees the new values at once.
   * The user store ({@code sso.user-store}) and the post-sign-in address are fixed at start-up.
   */
  public void replaceWith( SsoSettings other ) {
    this.v = other.v;
    for ( Runnable listener : listeners ) {
      listener.run();
    }
  }

  /** Runs after each {@link #replaceWith}. */
  public void onChange( Runnable listener ) {
    listeners.add( listener );
  }

  public List<Registration> registrations() {
    return v.registrations;
  }

  public Registration registration( String id ) {
    for ( Registration r : v.registrations ) {
      if ( r.id.equals( id ) ) {
        return r;
      }
    }
    return null;
  }

  public String userNameClaim() {
    return v.userNameClaim;
  }

  public String groupsClaim() {
    return v.groupsClaim;
  }

  public String defaultRole() {
    return v.defaultRole;
  }

  public String postLoginUrl() {
    return v.postLoginUrl;
  }

  /** Group (as the IdP names it) to Pentaho roles: the global map, for providers without their own. */
  public Map<String, List<String>> roleMap() {
    return v.roleMap;
  }

  /** The map that applies to a provider: its own when it has one, else the global map. */
  public Map<String, List<String>> roleMapFor( String registrationId ) {
    Registration r = registrationId == null ? null : registration( registrationId );
    return r != null && !r.roleMap.isEmpty() ? r.roleMap : v.roleMap;
  }

  /**
   * The providers that share the global map: two or more without a map of their own, so any of them
   * can grant the mapped roles by sending a group of that name. Empty without a global map, or when at
   * most one provider uses it.
   */
  public List<String> sharingTheGlobalRoleMap() {
    if ( v.roleMap.isEmpty() ) {
      return List.of();
    }
    List<String> sharing = v.registrations.stream().filter( r -> r.roleMap.isEmpty() ).map( r -> r.id ).toList();
    return sharing.size() < 2 ? List.of() : sharing;
  }

  /**
   * Multi-tenant Entra registrations nobody can sign in through: several tenants, no user store to
   * remember anyone, no {@code tenant-domains} and no {@code allow-unlisted-domains}.
   */
  List<String> refusingEveryoneWithoutTenantDomains() {
    if ( v.userStoreEnabled ) {
      return List.of();
    }
    return v.registrations.stream().filter( r -> r.entraMultiTenant() && r.tenantDomains.isEmpty() && !r.allowUnlistedDomains
      && ( r.allowedTenants.size() > 1 || r.allowedTenants.contains( "*" ) ) ).map( r -> r.id ).toList();
  }

  /**
   * True for a user name SSO may never sign in as: a local account such as the break-glass
   * administrator. Compared without case.
   */
  public boolean isReservedUserName( String name ) {
    return name != null && v.reservedUserNames.contains( name.toLowerCase( Locale.ROOT ) );
  }

  /**
   * True when an administrator has linked this existing local account to the identity provider
   * ({@code sso.link.<id>=name,...}), or linked every local account ({@code sso.link.<id>=*}, a
   * temporary migration switch). Without a link, SSO may not sign in as an existing local user.
   */
  public boolean isLinked( String registrationId, String name ) {
    Set<String> linked = v.links.get( registrationId );
    return linked != null && name != null && ( linked.contains( "*" ) || linked.contains( name ) );
  }

  /** Identity providers for which every local account is linked ({@code sso.link.<id>=*}). */
  public List<String> linkingAllLocalUsers() {
    List<String> out = new ArrayList<>();
    for ( Map.Entry<String, Set<String>> e : v.links.entrySet() ) {
      if ( e.getValue().contains( "*" ) ) {
        out.add( e.getKey() );
      }
    }
    return out;
  }

  /** Personal access tokens for desktop and command-line tools ({@code sso.tokens.enabled}). */
  public boolean tokensEnabled() {
    return v.tokensEnabled;
  }

  public int tokenDefaultDays() {
    return v.tokenDefaultDays;
  }

  public int tokenMaxDays() {
    return v.tokenMaxDays;
  }

  public int tokenMaxPerUser() {
    return v.tokenMaxPerUser;
  }

  /**
   * False when the provider has {@code show-on-sign-in=false}: the sign-in page has no button for it. Only the page
   * changes: its own sign-in address and its bearer tokens work as before.
   */
  public boolean showOnSignIn( String id ) {
    return !v.hiddenOnSignIn.contains( id );
  }

  /**
   * True when the sign-in page should go straight to the only identity provider shown on it
   * ({@code /Login?local=1} still shows the password form).
   */
  public boolean autoRedirect() {
    return v.autoRedirect;
  }

  /**
   * False when {@code sso.user-store=none}: SSO users are not remembered, for sites whose configured
   * provider (e.g. LDAP) already knows them and their roles.
   */
  public boolean userStoreEnabled() {
    return v.userStoreEnabled;
  }

  static IllegalStateException invalid( String message ) {
    return new IllegalStateException( "sso.properties: " + message );
  }

  /** Reads and checks the raw properties. */
  private static final class Props {
    private final Properties properties;
    /** Filled by {@link #registrations}: the ids it left out as the old shipped example. */
    final List<String> skipped = new ArrayList<>();

    Props( Properties properties ) {
      this.properties = properties;
    }

    /**
     * True for exactly the provider that earlier versions shipped active: id, issuer, client and the literal
     * placeholder secret all as shipped. One changed value makes it the administrator's own.
     */
    boolean isOldShippedDefault( String id ) {
      String prefix = "sso.registration." + id + ".";
      return OLD_DEFAULT_ID.equals( id )
        && "oidc".equals( get( prefix + "provider", "oidc" ) )
        && OLD_DEFAULT_ISSUER.equals( get( prefix + "issuer-uri", null ) )
        && OLD_DEFAULT_CLIENT_ID.equals( get( prefix + "client-id", null ) )
        && OLD_DEFAULT_SECRET.equals( get( prefix + "client-secret", null ) )
        && get( prefix + "client-auth", null ) == null;
    }

    List<Registration> registrations( UnaryOperator<String> environment, UnaryOperator<String> decrypt,
                                      String defaultUserNameClaim, String defaultGroupsClaim ) {
      List<Registration> out = new ArrayList<>();
      Set<String> seen = new LinkedHashSet<>();
      for ( String id : listOr( "sso.registrations", List.of() ) ) {
        if ( !id.matches( ID ) ) {
          throw invalid( "registration id '" + id + "' may only use letters, digits, '_' and '-'" );
        }
        if ( !seen.add( id ) ) {
          throw invalid( "registration id '" + id + "' is listed twice" );
        }
        if ( isOldShippedDefault( id ) ) {
          skipped.add( id );
          continue;
        }
        String prefix = "sso.registration." + id + ".";
        String providerName = get( prefix + "provider", "oidc" );
        IdentityProviders.Kind kind = IdentityProviders.Kind.of( providerName );
        if ( kind == null ) {
          throw invalid( prefix + "provider must be one of oidc, entra, google, okta, auth0, cognito or keycloak, not '"
            + providerName + "'" );
        }
        String issuer = get( prefix + "issuer-uri", null );
        if ( issuer == null ) {
          issuer = IdentityProviders.issuer( kind, prefix, name -> get( prefix + name, null ) );
        }
        checkIssuer( prefix + "issuer-uri", issuer );
        Set<String> scopes = new LinkedHashSet<>( listOr( prefix + "scopes", List.of( "openid", "profile", "email" ) ) );
        if ( !scopes.contains( "openid" ) ) {
          throw invalid( prefix + "scopes must include 'openid'" );
        }
        String graphHost = null;
        if ( Boolean.parseBoolean( get( prefix + "graph-groups", "false" ) )
          && ( kind == IdentityProviders.Kind.ENTRA || IdentityProviders.entraTenant( issuer ) != null ) ) {
          graphHost = IdentityProviders.graphHost( prefix, issuer, get( prefix + "graph-host", null ) );
          // the access token is for Graph only when a Graph permission is asked for
          String permission = "https://" + graphHost + "/User.Read";
          if ( scopes.stream().noneMatch( s -> s.equalsIgnoreCase( "User.Read" ) || s.equalsIgnoreCase( permission ) ) ) {
            scopes.add( permission );
          }
        }
        Map<String, String> serviceAccounts = new LinkedHashMap<>();
        for ( String key : properties.stringPropertyNames() ) {
          if ( key.startsWith( prefix + "service-account." ) ) {
            String client = key.substring( ( prefix + "service-account." ).length() );
            String user = get( key, null );
            if ( client.isEmpty() || user == null ) {
              throw invalid( key + " needs a client id in its name and a Helix user name as its value" );
            }
            serviceAccounts.put( client, user );
          }
        }
        String audience = get( prefix + "bearer-audience", null );
        if ( audience == null && !serviceAccounts.isEmpty() ) {
          throw invalid( prefix + "service-account.* needs " + prefix + "bearer-audience" );
        }
        String userNameClaim = get( prefix + "user-name-claim",
          kind.userNameClaim != null ? kind.userNameClaim : defaultUserNameClaim );
        String groupsClaim = get( prefix + "groups-claim", kind.groupsClaim != null ? kind.groupsClaim : defaultGroupsClaim );
        Set<String> domains = new LinkedHashSet<>();
        for ( String domain : listOr( prefix + "allowed-domains", List.of() ) ) {
          String d = domain.toLowerCase( Locale.ROOT );
          if ( d.startsWith( "@" ) ) {
            d = d.substring( 1 );
          }
          if ( !d.equals( "*" ) && !d.matches( "[a-z0-9.-]+\\.[a-z0-9-]+" ) ) {
            throw invalid( prefix + "allowed-domains: '" + domain + "' is not a domain name" );
          }
          domains.add( d );
        }
        Set<String> tenants = new LinkedHashSet<>();
        for ( String tenant : listOr( prefix + "allowed-tenants", List.of() ) ) {
          tenants.add( tenant.toLowerCase( Locale.ROOT ) );
        }
        // Every Google account shares one issuer: without a domain list, anyone with a Google account signs in
        if ( IdentityProviders.isGoogle( issuer ) && domains.isEmpty() ) {
          throw invalid( prefix + "allowed-domains is required for Google sign-in (" + issuer + "): list your Google"
            + " Workspace domains, or * to let any Google account sign in" );
        }
        boolean multiTenant = IdentityProviders.isEntraMultiTenant( issuer );
        if ( multiTenant && tenants.isEmpty() ) {
          throw invalid( prefix + "allowed-tenants is required with a multi-tenant Microsoft Entra issuer ("
            + issuer + "): list the directory (tenant) ids whose users may sign in, or * for any organization" );
        }
        out.add( new Registration( id,
          get( prefix + "display-name", id ),
          issuer,
          required( prefix + "client-id" ),
          secret( prefix + "client-secret", environment, decrypt ),
          Collections.unmodifiableSet( scopes ), audience, Collections.unmodifiableMap( serviceAccounts ),
          kind, userNameClaim, groupsClaim, Collections.unmodifiableSet( domains ), Collections.unmodifiableSet( tenants ),
          Boolean.parseBoolean( get( prefix + "trust-unverified-email", "false" ) ),
          roleMap( prefix + "role-map." ), tenantDomains( prefix + "tenant-domains." ),
          Boolean.parseBoolean( get( prefix + "allow-unlisted-domains", "false" ) ), graphHost,
          userRoles( prefix + "user-roles.", issuer, userNameClaim ), clientKey( prefix, environment, decrypt ),
          tenantRoleMaps( prefix + "tenant-role-map." ), adminTenants( prefix + "admin-tenants" ),
          bearerIssuers( prefix, audience, multiTenant ), trueOrFalse( prefix + "pkce", true ),
          trueOrFalse( prefix + "require-mapped-group", false ) ) );
      }
      return out;
    }

    /** {@code user-roles.<email>=<role>,...}, for Google, whose user names are then the email addresses. */
    private Map<String, List<String>> userRoles( String prefix, String issuer, String userNameClaim ) {
      Map<String, List<String>> out = new LinkedHashMap<>();
      for ( String key : properties.stringPropertyNames() ) {
        if ( !key.startsWith( prefix ) ) {
          continue;
        }
        if ( !IdentityProviders.isGoogle( issuer ) ) {
          throw invalid( key + " works only for Google: for other providers, map groups to roles with role-map" );
        }
        if ( !"email".equals( userNameClaim ) ) {
          throw invalid( key + " needs user-name-claim=email (Google's default)" );
        }
        String email = key.substring( prefix.length() ).toLowerCase( Locale.ROOT );
        if ( !email.matches( "[^@\\s]+@[a-z0-9.-]+\\.[a-z0-9-]+" ) ) {
          throw invalid( key + " must end in an email address" );
        }
        if ( out.put( email, listOr( key, List.of() ) ) != null ) {
          throw invalid( prefix + email + " is there twice (upper and lower case make no difference)" );
        }
      }
      return Collections.unmodifiableMap( out );
    }

    /** {@code tenant-role-map.<tenant id>.<group>=<roles>}, by tenant. */
    private Map<String, Map<String, List<String>>> tenantRoleMaps( String prefix ) {
      Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();
      for ( String key : properties.stringPropertyNames() ) {
        if ( !key.startsWith( prefix ) ) {
          continue;
        }
        String rest = key.substring( prefix.length() );
        int dot = rest.indexOf( '.' );
        String tenant = ( dot < 0 ? rest : rest.substring( 0, dot ) ).toLowerCase( Locale.ROOT );
        if ( !EntraIdentity.isGuid( tenant ) || dot < 0 || dot == rest.length() - 1 ) {
          throw invalid( key + " must be " + prefix + "<directory (tenant) id>.<group or app role>" );
        }
        out.computeIfAbsent( tenant, t -> new LinkedHashMap<>() ).put( rest.substring( dot + 1 ), listOr( key, List.of() ) );
      }
      return Collections.unmodifiableMap( out );
    }

    private List<String> bearerIssuers( String prefix, String audience, boolean multiTenant ) {
      List<String> issuers = listOr( prefix + "bearer-issuers", List.of() );
      if ( !issuers.isEmpty() && audience == null ) {
        throw invalid( prefix + "bearer-issuers needs " + prefix + "bearer-audience" );
      }
      for ( String issuer : issuers ) {
        boolean perTenant = issuer.contains( IdentityProviders.ENTRA_TENANT_PLACEHOLDER );
        if ( perTenant != multiTenant ) {
          throw invalid( prefix + "bearer-issuers: " + issuer + ( multiTenant
            ? " must contain {tenantid}, so that each token is checked against its own tenant"
            : " may contain {tenantid} only with a multi-tenant Microsoft Entra issuer" ) );
        }
        checkIssuer( prefix + "bearer-issuers", issuer.replace( IdentityProviders.ENTRA_TENANT_PLACEHOLDER, "tenant" ) );
      }
      return issuers;
    }

    private Set<String> adminTenants( String key ) {
      Set<String> out = new LinkedHashSet<>();
      for ( String tenant : listOr( key, List.of() ) ) {
        if ( !EntraIdentity.isGuid( tenant ) ) {
          throw invalid( key + " must list directory (tenant) ids (GUIDs), not '" + tenant + "'" );
        }
        out.add( tenant.toLowerCase( Locale.ROOT ) );
      }
      return Collections.unmodifiableSet( out );
    }

    /** {@code tenant-domains.<tenant id>=<domain>,...} as domain to tenant; a domain has one owner. */
    private Map<String, String> tenantDomains( String prefix ) {
      Map<String, String> owners = new LinkedHashMap<>();
      for ( String key : properties.stringPropertyNames() ) {
        if ( !key.startsWith( prefix ) ) {
          continue;
        }
        String tenant = key.substring( prefix.length() ).toLowerCase( Locale.ROOT );
        if ( !EntraIdentity.isGuid( tenant ) ) {
          throw invalid( key + " must end in a directory (tenant) id, a GUID" );
        }
        for ( String domain : listOr( key, List.of() ) ) {
          String d = domain.toLowerCase( Locale.ROOT );
          if ( d.startsWith( "@" ) ) {
            d = d.substring( 1 );
          }
          if ( !d.matches( "[a-z0-9.-]+\\.[a-z0-9-]+" ) ) {
            throw invalid( key + ": '" + domain + "' is not a domain name" );
          }
          String other = owners.put( d, tenant );
          if ( other != null && !other.equals( tenant ) ) {
            throw invalid( prefix + "*: domain '" + d + "' is listed for two tenants" );
          }
        }
      }
      return Collections.unmodifiableMap( owners );
    }

    Map<String, Set<String>> links( List<Registration> registrations ) {
      Map<String, Set<String>> map = new LinkedHashMap<>();
      for ( String key : properties.stringPropertyNames() ) {
        if ( !key.startsWith( "sso.link." ) ) {
          continue;
        }
        String id = key.substring( "sso.link.".length() );
        if ( skipped.contains( id ) ) {
          continue;
        }
        if ( registrations.stream().noneMatch( r -> r.id.equals( id ) ) ) {
          throw invalid( key + " names no registration listed in sso.registrations" );
        }
        map.put( id, Collections.unmodifiableSet( new LinkedHashSet<>( listOr( key, List.of() ) ) ) );
      }
      return map;
    }

    Map<String, List<String>> roleMap() {
      return roleMap( "sso.role-map." );
    }

    /** Group to roles, from the keys starting with {@code prefix}. */
    Map<String, List<String>> roleMap( String prefix ) {
      Map<String, List<String>> map = new LinkedHashMap<>();
      for ( String key : properties.stringPropertyNames() ) {
        if ( key.startsWith( prefix ) ) {
          map.put( key.substring( prefix.length() ), listOr( key, List.of() ) );
        }
      }
      return Collections.unmodifiableMap( map );
    }

    /** {@code client-auth=private_key_jwt} and its key file; every half-done combination is a mistake, not a fallback. */
    private ClientKey clientKey( String prefix, UnaryOperator<String> environment, UnaryOperator<String> decrypt ) {
      String how = get( prefix + "client-auth", null );
      if ( how != null && !how.equals( "private_key_jwt" ) && !how.equals( "client_secret" ) ) {
        throw invalid( prefix + "client-auth must be client_secret (the default) or private_key_jwt, not '" + how + "'" );
      }
      if ( !"private_key_jwt".equals( how ) ) {
        for ( String name : List.of( "client-key", "client-key-password", "client-key-id" ) ) {
          if ( get( prefix + name, null ) != null ) {
            throw invalid( prefix + name + " needs " + prefix + "client-auth=private_key_jwt" );
          }
        }
        return null;
      }
      if ( get( prefix + "client-secret", null ) != null ) {
        throw invalid( prefix + "client-secret is not used with client-auth=private_key_jwt: remove one of them" );
      }
      String path = required( prefix + "client-key" );
      try {
        if ( !Path.of( path ).isAbsolute() ) {
          throw invalid( prefix + "client-key must be the full path of the key file" );
        }
      } catch ( InvalidPathException e ) {
        throw invalid( prefix + "client-key is not a file path" );
      }
      required( prefix + "client-key-password" );
      return new ClientKey( path, secret( prefix + "client-key-password", environment, decrypt ),
        get( prefix + "client-key-id", null ) );
    }

    private String secret( String key, UnaryOperator<String> environment, UnaryOperator<String> decrypt ) {
      String value = get( key, null );
      if ( value != null && value.startsWith( "ENC:" ) ) {
        String plain;
        try {
          plain = decrypt.apply( value );
        } catch ( RuntimeException e ) {
          plain = null;
        }
        if ( plain == null || plain.isBlank() || plain.startsWith( "ENC:" ) ) {
          throw invalid( key + " is encrypted (ENC:) but cannot be decrypted" );
        }
        return plain;
      }
      if ( value != null && value.startsWith( "env:" ) ) {
        String variable = value.substring( "env:".length() );
        String fromEnvironment = environment.apply( variable );
        if ( fromEnvironment == null || fromEnvironment.isBlank() ) {
          throw invalid( key + " names environment variable " + variable + ", which is not set" );
        }
        return fromEnvironment.trim();
      }
      return value;
    }

    private static void checkIssuer( String key, String issuer ) {
      URI uri;
      try {
        uri = URI.create( issuer );
      } catch ( IllegalArgumentException e ) {
        throw invalid( key + " is not a URL: " + issuer );
      }
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase( Locale.ROOT );
      if ( uri.getHost() == null || !( scheme.equals( "https" ) || scheme.equals( "http" ) ) ) {
        throw invalid( key + " must be an http(s) URL with a host: " + issuer );
      }
    }

    int number( String key, int fallback, int min, int max ) {
      String value = get( key, null );
      if ( value == null ) {
        return fallback;
      }
      int n;
      try {
        n = Integer.parseInt( value );
      } catch ( NumberFormatException e ) {
        throw invalid( key + " must be a whole number, not '" + value + "'" );
      }
      if ( n < min || n > max ) {
        throw invalid( key + " must be between " + min + " and " + max );
      }
      return n;
    }

    String get( String key, String fallback ) {
      String value = properties.getProperty( key );
      return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** A setting that must be true or false when given. */
    boolean trueOrFalse( String key, boolean fallback ) {
      String v = get( key, null );
      if ( v == null || v.isBlank() ) {
        return fallback;
      }
      switch ( v.trim().toLowerCase( Locale.ROOT ) ) {
        case "true":
          return true;
        case "false":
          return false;
        default:
          throw invalid( key + " must be true or false" );
      }
    }

    private String required( String key ) {
      String value = get( key, null );
      if ( value == null ) {
        throw invalid( key + " is required" );
      }
      return value;
    }

    List<String> listOr( String key, List<String> fallback ) {
      String value = get( key, null );
      if ( value == null ) {
        return fallback;
      }
      return Arrays.stream( value.split( "," ) ).map( String::trim ).filter( s -> !s.isEmpty() ).toList();
    }
  }
}
