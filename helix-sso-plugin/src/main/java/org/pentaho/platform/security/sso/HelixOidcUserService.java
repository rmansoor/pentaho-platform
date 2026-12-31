/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Turns the identity provider's user into a Pentaho user: the name comes from the configured claim
 * (default {@code preferred_username}), the roles from the groups claim through the {@link RoleMapper},
 * and every sign-in is recorded in the {@link FederatedUserStore}.
 * <p>
 * The sign-in is refused, never silently changed, when:
 * <ul>
 *   <li>the name claim is missing, or the name cannot be a repository user name;</li>
 *   <li>the name comes from the {@code email} claim and the provider has not verified the address
 *   ({@code email_verified}), unless the registration says {@code trust-unverified-email=true};</li>
 *   <li>the user's Entra tenant ({@code tid}) is not in the registration's {@code allowed-tenants}, or
 *   their domain (Google's {@code hd}, else the verified email's domain) is not in its
 *   {@code allowed-domains};</li>
 *   <li>the name is reserved ({@link SsoSettings#isReservedUserName}), even when linked;</li>
 *   <li>the name already belongs to another identity provider or another subject ({@code sub}):
 *   each federated name is bound to the provider and subject that first signed in with it;</li>
 *   <li>with several Entra tenants allowed, the name is new and {@code tenant-domains} does not give its
 *   domain to the signing tenant: each organization chooses its own user names;</li>
 *   <li>the name belongs to an existing local user (configured provider: JCR, LDAP or JDBC) that an
 *   administrator has not linked to this provider ({@link SsoSettings#isLinked}). The first linked
 *   sign-in binds the account, so no other provider or subject can claim it afterwards.</li>
 * </ul>
 * If the local-user check itself fails, the sign-in is refused (fail closed).
 * <p>
 * Microsoft Entra ID users are known by tenant and object id ({@link EntraIdentity}), not by name: someone
 * renamed there keeps their Helix user name.
 */
public class HelixOidcUserService extends OidcUserService {

  public static final String MISSING_USER_NAME = "missing_user_name";
  public static final String RESERVED_USER_NAME = "reserved_user_name";
  public static final String INVALID_USER_NAME = "invalid_user_name";
  public static final String LOCAL_USER_NAME = "local_user_name";
  public static final String BOUND_ELSEWHERE = "user_name_bound_elsewhere";
  /** Several tenants may sign in, and nothing says that this user name belongs to the signing one. */
  public static final String NAME_NOT_OWNED = "user_name_not_owned_by_tenant";
  /** Microsoft Entra ID: {@code tid} or {@code oid} is missing where it is needed, or is not a GUID. */
  public static final String INVALID_ENTRA_IDENTITY = "invalid_entra_identity";
  public static final String CHECK_FAILED = "local_user_check_failed";
  public static final String UNKNOWN_PROVIDER = "unknown_identity_provider";
  public static final String UNVERIFIED_EMAIL = "unverified_email";
  public static final String TENANT_NOT_ALLOWED = "tenant_not_allowed";
  /** Google, with {@code allowed-domains}: a personal account, or one of another company. The sign-in page says so. */
  public static final String COMPANY_ACCOUNT_NEEDED = "company_account_needed";
  public static final String DOMAIN_NOT_ALLOWED = "domain_not_allowed";
  /** CWBA-1389: require-mapped-group is on and the user's groups give them no role. */
  public static final String NO_MAPPED_GROUP = "no_mapped_group";

  /**
   * CWBA-1389: the refusal of someone whose groups give them no role. Their name and the provider passed every other
   * check, so the audit can say who it was; the groups themselves go to the log only.
   */
  public static final class NoMappedGroup extends OAuth2AuthenticationException {
    private static final long serialVersionUID = 1L;
    private final String userName;
    private final String registrationId;

    NoMappedGroup( String userName, String registrationId ) {
      super( new OAuth2Error( NO_MAPPED_GROUP, "'" + userName + "' is in no group that gives a Helix role", null ) );
      this.userName = userName;
      this.registrationId = registrationId;
    }

    public String userName() {
      return userName;
    }

    public String registrationId() {
      return registrationId;
    }
  }

  /** Whether a name belongs to an existing local (non-federated) account. */
  public interface LocalUsers {
    boolean exists( String name ) throws Exception;
  }

  private static final Log logger = LogFactory.getLog( HelixOidcUserService.class );

  private final SsoSettings settings;
  private final FederatedUserStore store;
  private final LocalUsers localUsers;
  private final Consumer<String> evict;
  private final GraphGroups graph;
  private final NamedUserRoles namedRoles;
  private final TenantRoles tenantRoles;

  public HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store, NamedUserRoles namedRoles,
                               TenantRoles tenantRoles ) {
    this( settings, roleMapper, store, HelixOidcUserService::platformUserExists, PlatformUserCache::evict, new GraphGroups(),
      namedRoles, tenantRoles );
  }

  HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store, LocalUsers localUsers ) {
    this( settings, roleMapper, store, localUsers, name -> { } );
  }

  HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store, LocalUsers localUsers,
                        Consumer<String> evict ) {
    this( settings, roleMapper, store, localUsers, evict, new GraphGroups(), new NamedUserRoles( settings ),
      new TenantRoles( settings, roleMapper ) );
  }

  HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store, LocalUsers localUsers,
                        Consumer<String> evict, GraphGroups graph, NamedUserRoles namedRoles, TenantRoles tenantRoles ) {
    this.tenantRoles = tenantRoles;
    this.namedRoles = namedRoles;
    this.graph = graph;
    this.evict = evict;
    this.settings = settings;
    this.store = store;
    this.localUsers = localUsers;
    for ( String id : settings.linkingAllLocalUsers() ) {
      logger.warn( "sso.link." + id + "=* is on: an SSO sign-in through '" + id + "' may take over ANY existing local"
        + " account of the same name (reserved names excepted). Turn it off once your accounts are linked." );
    }
    warnIfSharingTheGlobalRoleMap( settings );
    settings.onChange( () -> warnIfSharingTheGlobalRoleMap( settings ) );
    reportMissingTenantDomains( settings );
    settings.onChange( () -> reportMissingTenantDomains( settings ) );
  }

  /** Several providers on one global role map: any of them can send a mapped group name and get its roles. */
  static void warnIfSharingTheGlobalRoleMap( SsoSettings settings ) {
    List<String> sharing = settings.sharingTheGlobalRoleMap();
    if ( !sharing.isEmpty() ) {
      logger.warn( "SSO: identity providers " + sharing + " use the global sso.role-map, so any of them can grant its"
        + " roles (Administrator included) by sending a group of that name. Give each provider its own map:"
        + " sso.registration.<id>.role-map.<group>=<roles>." );
    }
  }

  /** Without a user store every sign-in is a first one, so without name owners all of them are refused. */
  private static void reportMissingTenantDomains( SsoSettings settings ) {
    for ( String id : settings.refusingEveryoneWithoutTenantDomains() ) {
      logger.error( "SSO: every sign-in through '" + id + "' will be refused. It accepts several Microsoft Entra tenants and"
        + " sso.user-store=none, so nothing says which tenant a user name belongs to. Set sso.registration." + id
        + ".tenant-domains.<tenant id>=<domains>." );
    }
  }

  /**
   * Asks the platform's user-details chain (the configured provider, the system users and the
   * user-source slot). Federated names are answered by the store before this is asked, so a hit
   * here is a local account.
   */
  static boolean platformUserExists( String name ) {
    UserDetailsService users = PentahoSystem.get( UserDetailsService.class );
    if ( users == null || users instanceof FederatedUserDetailsService ) {
      throw new IllegalStateException( "The platform's user-details service is not available" );
    }
    try {
      return users.loadUserByUsername( name ) != null;
    } catch ( UsernameNotFoundException e ) {
      return false;
    }
  }

  @Override
  public OidcUser loadUser( OidcUserRequest request ) throws OAuth2AuthenticationException {
    return toPentahoUser( super.loadUser( request ), request.getClientRegistration().getRegistrationId(),
      request.getAccessToken().getTokenValue() );
  }

  OidcUser toPentahoUser( OidcUser user, String registrationId ) {
    return toPentahoUser( user, registrationId, null );
  }

  /** @param accessToken this sign-in's access token: used here at most, never kept */
  OidcUser toPentahoUser( OidcUser user, String registrationId, String accessToken ) {
    SsoSettings.Registration registration = settings.registration( registrationId );
    if ( registration == null ) {
      throw refuse( UNKNOWN_PROVIDER, "'" + registrationId + "' is no longer a configured identity provider", registrationId, null );
    }
    Map<String, Object> claims = user.getClaims();
    String nameClaim = registration.userNameClaim;
    String claimed = Claims.string( claims, nameClaim );
    if ( claimed == null || claimed.isBlank() ) {
      throw refuse( MISSING_USER_NAME, "The identity provider sent no '" + nameClaim + "' claim", registrationId, null );
    }
    String name = claimed;
    EntraIdentity who = null;
    FederatedUser known = null;
    try {
      SignInRules.check( registration, claims, user.getIdToken().getClaims(), claimed );
      if ( registration.entra() ) {
        // from the ID token itself: the user's claims also have what the userinfo answer adds, unsigned
        who = EntraIdentity.of( user.getIdToken().getClaims() );
        known = knownEntraUser( registration, who, user, claimed );
        if ( known != null ) {
          name = known.getName(); // renamed in Entra: still the same Helix user
        }
      }
    } catch ( SignInRules.Refused e ) {
      throw refuse( e.code, e.getMessage(), registrationId, claimed );
    }
    if ( settings.isReservedUserName( name ) ) {
      throw refuse( RESERVED_USER_NAME, "'" + name + "' is reserved for a local account", registrationId, name );
    }
    if ( !isUsableUserName( name ) ) {
      throw refuse( INVALID_USER_NAME, "'" + name + "' cannot be used as a user name", registrationId, name );
    }

    if ( known != null ) {
      logKnownEntraUser( known, registrationId, claimed, who );
    } else if ( registration.entraMultiTenant() ) {
      checkFirstClaim( name, registration, who, user );
    } else {
      FederatedUser holder = registration.entra() ? store.user( name ) : null;
      if ( holder != null && holder.getOid() != null ) {
        throw refuse( BOUND_ELSEWHERE, "'" + name + "' belongs to another account at the identity provider", registrationId, name );
      }
      if ( !registration.userRoles.isEmpty() && store.user( name ) == null && !store.refresh() ) {
        // the name may be someone's, and may carry roles: the users must be readable to say whose it is
        throw refuse( CHECK_FAILED, "could not read the SSO users to check who '" + name + "' belongs to", registrationId, name );
      }
      checkOwnership( name, registrationId, user.getSubject() );
    }

    Collection<String> groups = Claims.strings( claims, registration.groupsClaim );
    if ( groups.isEmpty() && leftOutGroups( user ) ) {
      groups = groupsLeftOut( registration, name, who, accessToken );
    }
    Set<String> roles = new LinkedHashSet<>( tenantRoles.rolesFor( registration, tenantOf( user ), groups, name ) );
    roles.addAll( namedRoles.rolesFor( registration, user, name, store ) );
    if ( registration.requireMappedGroup && tenantRoles.onlyDefault( roles ) ) {
      // before anything is recorded: the person never becomes a Helix user
      logger.warn( "SSO sign-in as '" + name + "' through '" + registrationId + "' refused: the groups " + groups
        + " give no role, and sso.registration." + registrationId + ".require-mapped-group is on" );
      throw new NoMappedGroup( name, registrationId );
    }
    List<GrantedAuthority> authorities = new ArrayList<>();
    for ( String role : roles ) {
      authorities.add( new SimpleGrantedAuthority( role ) );
    }

    // a token without tid and oid never takes them away from a user who has them
    String tid = who != null ? who.tid() : known != null ? known.getTid() : null;
    String oid = who != null ? who.oid() : known != null ? known.getOid() : null;
    // the address counts as the user's only when the provider says so; mail goes only to verified addresses (CWBA-810)
    store.record( name, roles, registrationId, user.getSubject(), tid, oid, user.getEmail(), Claims.isTrue( claims, "email_verified" ) );
    // The local-account check above may have cached "not found"; cached roles may be stale.
    evict.accept( name );
    return new NamedOidcUser( authorities, user, name );
  }

  /** Entra sends no groups when a user is in too many (over 200 in an ID token): it points at Graph instead. */
  private static boolean leftOutGroups( OidcUser user ) {
    return user.getIdToken().getClaims().get( "_claim_names" ) instanceof Map<?, ?> names && names.containsKey( "groups" );
  }

  /** The groups from Microsoft Graph where that is turned on; none, so only the default role, otherwise or when it fails. */
  private Collection<String> groupsLeftOut( SsoSettings.Registration r, String name, EntraIdentity who, String accessToken ) {
    String start = "SSO sign-in as '" + name + "' through '" + r.id + "': ";
    if ( r.graphHost == null || !"groups".equals( r.groupsClaim ) ) {
      logger.warn( start + "the identity provider left out the user's groups because there are too many (Entra group"
        + " overage); only the default role is given. Send app roles or only the groups assigned to the application"
        + " instead, or set sso.registration." + r.id + ".graph-groups=true." );
      return List.of();
    }
    try {
      Set<String> groups = graph.groupsOf( r, accessToken, who );
      logger.info( start + "read " + groups.size() + " groups from Microsoft Graph (Entra group overage)" );
      return groups;
    } catch ( GraphGroups.Unavailable e ) {
      logger.warn( start + "could not read the user's groups from Microsoft Graph (Entra group overage), so only the"
        + " default role is given: " + e.getMessage() );
      return List.of();
    }
  }

  /**
   * The signed-in user under the name checked above. The name is not looked up in the claims again: it can
   * come from a nested claim, or from the user's earlier sign-in when they were renamed in Entra, and a
   * claim of any name in the ID token could otherwise stand in for it.
   */
  private static final class NamedOidcUser extends DefaultOidcUser {
    private static final long serialVersionUID = 1L;
    private final String name;

    NamedOidcUser( List<GrantedAuthority> authorities, OidcUser user, String name ) {
      super( authorities, user.getIdToken(), user.getUserInfo() );
      this.name = name;
    }

    @Override
    public String getName() {
      return name;
    }
  }

  /**
   * The SSO user this Entra person already is, or null. Before answering "nobody", the store is read
   * again: another server may have bound them, or their name, a moment ago.
   */
  private FederatedUser knownEntraUser( SsoSettings.Registration r, EntraIdentity who, OidcUser user, String claimed ) {
    FederatedUser known = EntraIdentity.find( store, r, who, user.getSubject(), claimed );
    if ( known == null ) {
      if ( !store.refresh() ) {
        throw new SignInRules.Refused( CHECK_FAILED, "could not read the SSO users to check who '" + claimed + "' belongs to" );
      }
      known = EntraIdentity.find( store, r, who, user.getSubject(), claimed );
    }
    if ( known != null && known.getOid() == null && r.entraMultiTenant() ) {
      // bound by sub only: the name may have been claimed by the wrong tenant before names had owners
      String owner = r.tenantOwning( known.getName() );
      String tid = tenantOf( user );
      if ( owner != null && !owner.equals( tid ) ) {
        throw new SignInRules.Refused( NAME_NOT_OWNED, "'" + known.getName() + "' is bound to an account of tenant " + tid
          + ", but sso.registration." + r.id + ".tenant-domains gives its domain to tenant " + owner
          + "; remove the SSO user to release the name" );
      }
    }
    return known;
  }

  private static String tenantOf( OidcUser user ) {
    String tid = Claims.string( user.getIdToken().getClaims(), "tid" );
    return tid == null ? null : tid.toLowerCase( Locale.ROOT );
  }

  private static void logKnownEntraUser( FederatedUser known, String registrationId, String claimed, EntraIdentity who ) {
    if ( who == null ) {
      logger.warn( "SSO sign-in as '" + known.getName() + "' through '" + registrationId + "': the ID token has no tid or"
        + " oid, so the user is recognized by sub only. Add 'profile' to sso.registration." + registrationId + ".scopes." );
    } else if ( known.getOid() == null ) {
      logger.info( "SSO user '" + known.getName() + "' of '" + registrationId + "' is now bound to Entra tenant " + who.tid()
        + ", object " + who.oid() );
    }
    if ( !known.getName().equals( claimed ) ) {
      logger.info( "SSO: '" + claimed + "' at '" + registrationId + "' signs in as '" + known.getName()
        + "', the Helix user of the same Entra account" );
    }
  }

  /**
   * A person without a Helix user, through a registration that accepts several organizations: each
   * organization chooses its own user names, so a name goes only to the tenant it belongs to.
   */
  private void checkFirstClaim( String name, SsoSettings.Registration r, EntraIdentity who, OidcUser user ) {
    FederatedUser holder = store.user( name );
    boolean legacy = holder != null && holder.getOid() == null
      && ( holder.getIdp() == null || holder.getIdp().equals( r.id ) )
      && ( holder.getSub() == null || holder.getSub().equals( user.getSubject() ) );
    if ( holder != null && !legacy ) {
      throw refuse( BOUND_ELSEWHERE, "'" + name + "' belongs to another account"
        + ( r.id.equals( holder.getIdp() ) ? " at the identity provider" : ", of '" + holder.getIdp() + "'" )
        + " (this one is of tenant " + tenantOf( user ) + ")", r.id, name );
    }
    // an old record without a subject proves nothing about who this is: treated like a local account
    boolean existing = holder != null || localAccountToLink( name, r.id );

    if ( who == null ) {
      throw refuse( INVALID_ENTRA_IDENTITY, "the ID token has no tid or oid, which a new user needs; add 'profile' to"
        + " sso.registration." + r.id + ".scopes", r.id, name );
    }
    // with sso.user-store=none nobody is remembered, so this applies to every sign-in
    String owner = r.tenantOwning( name );
    boolean owned = owner != null ? owner.equals( who.tid() )
      : r.onlyTenantAllowed( who.tid() ) || r.allowUnlistedDomains && !existing;
    if ( !owned ) {
      throw refuse( NAME_NOT_OWNED, "'" + name + "' "
        + ( owner != null ? "belongs to tenant " + owner : existing ? "is an existing account" : "has not signed in before" )
        + ", and nothing gives it to tenant " + who.tid() + " (see sso.registration." + r.id
        + ".tenant-domains.<tenant id>)", r.id, name );
    }
    if ( existing ) {
      logger.info( "SSO: existing account '" + name + "' linked to '" + r.id + "' (tenant " + tenantOf( user ) + ", subject "
        + user.getSubject() + ")" );
    }
  }

  /** Refuses a name that belongs to another provider or subject, or to an unlinked local account. */
  private void checkOwnership( String name, String registrationId, String sub ) {
    FederatedUserStore.Binding bound = store.binding( name );
    if ( bound != null ) {
      if ( bound.idp != null && !bound.idp.equals( registrationId ) ) {
        throw refuse( BOUND_ELSEWHERE, "'" + name + "' belongs to SSO users of '" + bound.idp + "'", registrationId, name );
      }
      if ( bound.sub != null && !bound.sub.equals( sub ) ) {
        throw refuse( BOUND_ELSEWHERE, "'" + name + "' belongs to another account at the identity provider", registrationId, name );
      }
      return; // the same person again (an older record without sub is bound now)
    }
    if ( localAccountToLink( name, registrationId ) ) {
      logger.info( "SSO: local account '" + name + "' linked to '" + registrationId + "' (subject " + sub + ")" );
    }
  }

  /** True for an existing local account linked to this provider; refuses one that is not linked. */
  private boolean localAccountToLink( String name, String registrationId ) {
    boolean local;
    try {
      local = localUsers.exists( name );
    } catch ( Exception e ) {
      logger.error( "SSO sign-in as '" + name + "': could not check for a local account of that name", e );
      throw refuse( CHECK_FAILED, "could not check whether '" + name + "' is a local account", registrationId, name );
    }
    if ( local && !settings.isLinked( registrationId, name ) ) {
      throw refuse( LOCAL_USER_NAME, "'" + name + "' is an existing local account not linked to '" + registrationId
        + "' (see sso.link." + registrationId + ")", registrationId, name );
    }
    return local;
  }

  /**
   * A name becomes a home folder ({@code /home/<name>}) and a key in every permission list: no path
   * separators, no control characters, no leading or trailing spaces, at most 255 characters.
   */
  static boolean isUsableUserName( String name ) {
    if ( name.length() > 255 || !name.equals( name.strip() ) ) {
      return false;
    }
    for ( int i = 0; i < name.length(); i++ ) {
      char c = name.charAt( i );
      if ( c == '/' || c == '\\' || c == ':' || Character.isISOControl( c ) ) {
        return false;
      }
    }
    return !name.equals( "." ) && !name.equals( ".." );
  }

  private OAuth2AuthenticationException refuse( String code, String message, String registrationId, String name ) {
    logger.warn( "SSO sign-in through '" + registrationId + "' refused: " + message );
    return new OAuth2AuthenticationException( new OAuth2Error( code, message, null ) );
  }

}
