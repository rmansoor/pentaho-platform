/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Which roles people get from their groups where several Microsoft Entra tenants may sign in (CWBA-402).
 * Each tenant's own administrators hand out groups and app roles there, so what a name in the role map
 * gives depends on who sent it:
 * <ul>
 *   <li>a tenant with a map of its own ({@code tenant-role-map.<tenant id>}) gets that one only;</li>
 *   <li>any other tenant that is named in the settings gets the shared map without administrator roles,
 *   unless it is in {@code admin-tenants};</li>
 *   <li>a tenant nobody named, let in by {@code allowed-tenants=*}, gets only the default role.</li>
 * </ul>
 * The same goes for roles kept from an earlier sign-in, which schedules and access tokens use. Every other
 * registration is left to {@link RoleMapper} alone. Roles given to a local account in Helix never pass
 * through here.
 */
public class TenantRoles implements Function<FederatedUser, List<String>> {

  /** Whether a role can administer security on this server; throws when that cannot be told. */
  interface Permissions {
    boolean administersSecurity( String role ) throws Exception;
  }

  static final String ADMINISTER_SECURITY = FederatedUsersResource.ADMINISTER_SECURITY;
  private static final Duration REMEMBER = Duration.ofMinutes( 1 );

  private record Answer( boolean administrator, Instant until ) {
  }

  private final Log log;
  private final SsoSettings settings;
  private final RoleMapper roleMapper;
  private final Permissions permissions;
  private final Clock clock;
  private final Map<String, Answer> answers = new ConcurrentHashMap<>();
  /** What was said about kept roles already: they are read far more often than anyone signs in. */
  private final Set<String> told = ConcurrentHashMap.newKeySet();

  /** The running plugin's, for {@link SsoReadyListener}, which the platform makes itself. */
  private static volatile TenantRoles live;

  /** The plugin's bean. */
  public static TenantRoles forPlatform( SsoSettings settings, RoleMapper roleMapper ) {
    TenantRoles roles = new TenantRoles( settings, roleMapper );
    // what the role's name tells already; its permissions can be read only once the server is ready
    roles.report( false );
    settings.onChange( () -> {
      roles.told.clear();
      roles.report( true );
    } );
    live = roles;
    return roles;
  }

  static TenantRoles live() {
    return live;
  }

  TenantRoles( SsoSettings settings, RoleMapper roleMapper ) {
    this( settings, roleMapper, TenantRoles::askPlatform, Clock.systemUTC(), LogFactory.getLog( TenantRoles.class ) );
  }

  TenantRoles( SsoSettings settings, RoleMapper roleMapper, Permissions permissions, Clock clock, Log log ) {
    this.settings = settings;
    this.roleMapper = roleMapper;
    this.permissions = permissions;
    this.clock = clock;
    this.log = log;
  }

  private static boolean askPlatform( String role ) throws Exception {
    String administrator = PentahoSystem.get( String.class, "singleTenantAdminAuthorityName", null );
    IRoleAuthorizationPolicyRoleBindingDao bindings = PentahoSystem.get( IRoleAuthorizationPolicyRoleBindingDao.class );
    if ( administrator == null || bindings == null ) {
      throw new IllegalStateException( "the server's roles are not available" );
    }
    return role.equalsIgnoreCase( administrator ) || SecurityHelper.getInstance().runAsSystem( () ->
      bindings.getBoundLogicalRoleNames( List.of( role ) ).contains( ADMINISTER_SECURITY ) );
  }

  private boolean isAdministrator( String role ) throws Exception {
    if ( role.equalsIgnoreCase( NamedUserRoles.ADMINISTRATOR ) ) {
      return true;
    }
    Instant now = clock.instant();
    Answer known = answers.get( role );
    if ( known == null || !now.isBefore( known.until ) ) {
      known = new Answer( permissions.administersSecurity( role ), now.plus( REMEMBER ) );
      answers.put( role, known );
    }
    return known.administrator;
  }

  /**
   * CWBA-1389: whether {@code roles} are no more than what everyone gets (the default role), so the user's groups
   * gave them nothing.
   */
  boolean onlyDefault( Collection<String> roles ) {
    return roleMapper.mapBy( Map.of(), List.of() ).containsAll( roles );
  }

  /**
   * The roles for someone signing in.
   *
   * @param tenant the signed ID token's {@code tid}, lower case, or null
   * @param groups the groups or app roles their tenant sent
   */
  Set<String> rolesFor( SsoSettings.Registration r, String tenant, Collection<String> groups, String name ) {
    if ( !r.severalTenants() ) {
      return roleMapper.map( r.id, groups );
    }
    Map<String, List<String>> own = tenant == null ? null : r.tenantRoleMaps.get( tenant );
    if ( own != null ) {
      return roleMapper.mapBy( own, groups );
    }
    Set<String> given = roleMapper.map( r.id, groups );
    return allowed( r, tenant, given, "SSO sign-in as '" + name + "' through '" + r.id + "' from tenant " + tenant, true );
  }

  /** What {@code roles}, from the shared map, comes to for a tenant without a map of its own. */
  private Set<String> allowed( SsoSettings.Registration r, String tenant, Collection<String> roles, String who, boolean signingIn ) {
    Set<String> standard = roleMapper.mapBy( Map.of(), List.of() );
    if ( standard.containsAll( roles ) || tenant != null && r.adminTenants.contains( tenant ) ) {
      return new LinkedHashSet<>( roles );
    }
    Set<String> kept = new LinkedHashSet<>();
    Set<String> left = new LinkedHashSet<>();
    if ( tenant != null && !r.allowedTenants.contains( tenant ) ) {
      for ( String role : roles ) {
        ( standard.contains( role ) ? kept : left ).add( role );
      }
      say( signingIn, who + ": only the default role is given, not " + left + ". allowed-tenants=* lets this tenant in, but nothing"
        + " says that it may use the role map: add its id to sso.registration." + r.id + ".allowed-tenants, or give it a map"
        + " of its own (tenant-role-map)." );
      return kept;
    }
    try {
      for ( String role : roles ) {
        ( !standard.contains( role ) && isAdministrator( role ) ? left : kept ).add( role );
      }
    } catch ( Exception e ) {
      log.error( who + ": only the default role is given, because the server could not say which of " + roles
        + " are administrator roles", e );
      return roles.stream().filter( standard::contains ).collect( Collectors.toCollection( LinkedHashSet::new ) );
    }
    if ( !left.isEmpty() ) {
      say( signingIn, who + ": administrator roles " + left + " are not given. " + howTo( r ) );
    }
    return kept;
  }

  private void say( boolean always, String message ) {
    if ( always || told.add( message ) ) {
      log.warn( message );
    }
  }

  private static String howTo( SsoSettings.Registration r ) {
    return "If this server's administrators belong to that tenant, set sso.registration." + r.id + ".admin-tenants.";
  }

  /** The roles kept from this user's last sign-in that still count now: never more than were kept. */
  @Override
  public List<String> apply( FederatedUser user ) {
    SsoSettings.Registration r = user.getIdp() == null ? null : settings.registration( user.getIdp() );
    if ( r == null || !r.severalTenants() ) {
      return user.getRoles();
    }
    Map<String, List<String>> own = user.getTid() == null ? null : r.tenantRoleMaps.get( user.getTid() );
    if ( own != null ) {
      Set<String> possible = new LinkedHashSet<>( roleMapper.mapBy( Map.of(), List.of() ) );
      own.values().forEach( possible::addAll );
      return user.getRoles().stream().filter( possible::contains ).toList();
    }
    return new ArrayList<>( allowed( r, user.getTid(), user.getRoles(), "SSO user '" + user.getName() + "' of '" + r.id
      + "', last signed in from " + ( user.getTid() == null ? "an unknown tenant" : "tenant " + user.getTid() ), false ) );
  }

  /** Says which administrator roles no tenant gets, before someone misses them: at start-up, and after a save. */
  void report( boolean withPermissions ) {
    for ( String problem : problems( withPermissions ) ) {
      log.error( problem );
    }
  }

  List<String> problems( boolean withPermissions ) {
    List<String> out = new ArrayList<>();
    for ( SsoSettings.Registration r : settings.registrations() ) {
      if ( !r.severalTenants() ) {
        if ( !r.tenantRoleMaps.isEmpty() || !r.adminTenants.isEmpty() ) {
          out.add( "SSO: sso.registration." + r.id + ".tenant-role-map and .admin-tenants are not used: only one tenant may sign"
            + " in through it, and its role map applies in full." );
        }
        continue;
      }
      if ( !r.adminTenants.isEmpty() ) {
        continue;
      }
      Set<String> administrators = new LinkedHashSet<>();
      Set<String> unknown = new LinkedHashSet<>();
      for ( List<String> roles : settings.roleMapFor( r.id ).values() ) {
        for ( String role : roles ) {
          try {
            if ( role.equalsIgnoreCase( NamedUserRoles.ADMINISTRATOR ) || withPermissions && isAdministrator( role ) ) {
              administrators.add( role );
            }
          } catch ( Exception e ) {
            unknown.add( role );
          }
        }
      }
      if ( !administrators.isEmpty() ) {
        out.add( "SSO: several Microsoft Entra tenants may sign in through '" + r.id + "', and the role map it uses gives the"
          + " administrator roles " + administrators + ". Nobody who signs in through it gets them, people of your own tenant"
          + " included, until you name the tenant your administrators belong to. Add this line to sso.properties:"
          + " sso.registration." + r.id + ".admin-tenants=<your directory (tenant) id>" );
      }
      if ( !unknown.isEmpty() ) {
        out.add( "SSO: could not check whether the roles " + unknown + " in the role map of '" + r.id + "' are administrator roles" );
      }
    }
    return out;
  }
}
