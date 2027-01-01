/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Roles for people named by their email address, {@code sso.registration.<id>.user-roles.<email>}:
 * Google sends no groups to map (CWBA-355).
 * <p>
 * An address can get a new owner, so a match is not enough:
 * <ul>
 *   <li>the ID token itself must carry the address as verified, and Google must be the one who runs it
 *   (Gmail, or a Workspace account: {@code hd}). For any other address Google checked the mailbox once,
 *   and it may have changed hands since;</li>
 *   <li>the user name is the address ({@link SsoSettings} insists), and {@link HelixOidcUserService} binds
 *   it to the first person's {@code sub}; the same address in other letter case is another user name, so
 *   it is checked here;</li>
 *   <li>the administrator role is never given: an entry outlives the person it was written for.</li>
 * </ul>
 */
public class NamedUserRoles {

  static final String ADMINISTRATOR = "Administrator";

  private static final Log logger = LogFactory.getLog( NamedUserRoles.class );

  private final SsoSettings settings;
  private final Supplier<String> administratorRole;
  private final Callable<Collection<String>> platformRoles;

  /** The running plugin's, for {@link SsoReadyListener}, which the platform makes itself. */
  private static volatile NamedUserRoles live;

  /** The plugin's bean. */
  public static NamedUserRoles forPlatform( SsoSettings settings ) {
    NamedUserRoles roles = new NamedUserRoles( settings );
    // settings saved from the console; at start-up SsoReadyListener does this, when the roles can be read
    settings.onChange( roles::report );
    live = roles;
    return roles;
  }

  static NamedUserRoles live() {
    return live;
  }

  NamedUserRoles( SsoSettings settings ) {
    this( settings, () -> PentahoSystem.get( String.class, "singleTenantAdminAuthorityName", null ), NamedUserRoles::askPlatform );
  }

  NamedUserRoles( SsoSettings settings, Supplier<String> administratorRole, Callable<Collection<String>> platformRoles ) {
    this.settings = settings;
    this.administratorRole = administratorRole;
    this.platformRoles = platformRoles;
  }

  /** The roles the platform knows, without those that only SSO users' records mention (a misspelt one, say). */
  private static Collection<String> askPlatform() throws Exception {
    return SecurityHelper.getInstance().runAsSystem( () ->
      FederatedUserRoleListService.without( () -> PentahoSystem.get( IUserRoleListService.class ).getAllRoles() ) );
  }

  /**
   * The roles written for this person; call after their user name is known to be theirs.
   *
   * @param name the Helix user name they sign in as
   */
  /**
   * CWBA-1389: the roles by name a bearer token's user holds through {@code r}: those their last browser sign-in through
   * {@code r} was given (its address checks passed then) that {@code user-roles} still gives that address. A token has
   * no ID token to check the address on, so the sign-in's answer is used.
   */
  static Set<String> keptFor( SsoSettings.Registration r, String user, FederatedUserStore store ) {
    if ( r.userRoles.isEmpty() || store == null ) {
      return Set.of();
    }
    FederatedUser u = store.user( user );
    if ( u == null || !r.id.equals( u.getIdp() ) || u.getEmail() == null ) {
      return Set.of();
    }
    List<String> named = r.userRoles.get( u.getEmail().toLowerCase( Locale.ROOT ) );
    if ( named == null ) {
      return Set.of();
    }
    Set<String> kept = new LinkedHashSet<>( named );
    kept.retainAll( u.getRoles() );
    return kept;
  }

  Set<String> rolesFor( SsoSettings.Registration r, OidcUser user, String name, FederatedUserStore store ) {
    if ( r.userRoles.isEmpty() ) {
      return Set.of();
    }
    // from the ID token itself: the user's claims also have what the userinfo answer adds, unsigned
    Map<String, Object> token = user.getIdToken().getClaims();
    String email = Claims.string( token, "email" );
    List<String> roles = email == null ? null : r.userRoles.get( email.toLowerCase( Locale.ROOT ) );
    if ( roles == null ) {
      return Set.of();
    }
    String refusal = refusal( r, token, email, user.getSubject(), name, store );
    if ( refusal != null ) {
      logger.warn( "SSO sign-in as '" + name + "' through '" + r.id + "': the roles in sso.registration." + r.id
        + ".user-roles for this address are not given, because " + refusal );
      return Set.of();
    }
    String administrator = administrator();
    if ( administrator == null ) {
      logger.error( "SSO sign-in as '" + name + "' through '" + r.id + "': the roles in sso.registration." + r.id
        + ".user-roles are not given, because the name of the platform's administrator role could not be read" );
      return Set.of();
    }
    Set<String> given = new LinkedHashSet<>();
    for ( String role : roles ) {
      if ( isAdministrator( role, administrator ) ) {
        logger.error( "SSO sign-in as '" + name + "' through '" + r.id + "': " + notGiven( role ) );
      } else {
        given.add( role );
      }
    }
    return given;
  }

  private static String refusal( SsoSettings.Registration r, Map<String, Object> token, String email, String sub,
                                 String name, FederatedUserStore store ) {
    if ( !Claims.isTrue( token, "email_verified" ) ) {
      return "the ID token does not say that the address is verified";
    }
    String workspace = Claims.string( token, "hd" );
    if ( ( workspace == null || workspace.isBlank() ) && !email.toLowerCase( Locale.ROOT ).endsWith( "@gmail.com" ) ) {
      return "it is neither a Gmail address nor a Google Workspace account, so it may have a new owner that Google doesn't know of";
    }
    if ( !email.equalsIgnoreCase( name ) ) {
      return "they sign in under another name";
    }
    if ( sub == null || !store.matching( u -> r.id.equals( u.getIdp() ) && name.equalsIgnoreCase( u.getName() )
      && u.getSub() != null && !sub.equals( u.getSub() ) ).isEmpty() ) {
      return "another Google account already uses this address in other upper or lower case; remove the SSO user that is out of date";
    }
    return null;
  }

  private String administrator() {
    try {
      String role = administratorRole.get();
      return role == null || role.isBlank() ? null : role;
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  private static boolean isAdministrator( String role, String administrator ) {
    return role.equalsIgnoreCase( ADMINISTRATOR ) || role.equalsIgnoreCase( administrator );
  }

  private static String notGiven( String role ) {
    return "the role '" + role + "' is never given by user-roles. Use a local administrator account, or a group from an"
      + " identity provider that sends groups.";
  }

  /** Logs what is wrong with the entries: at start-up, and when the settings are saved. */
  void report() {
    if ( settings.registrations().stream().allMatch( r -> r.userRoles.isEmpty() ) ) {
      return;
    }
    Set<String> known;
    try {
      known = new LinkedHashSet<>( platformRoles.call() );
    } catch ( Exception e ) {
      logger.warn( "SSO: could not read the server's roles to check the names in user-roles", e );
      known = Set.of();
    }
    for ( String problem : problems( known ) ) {
      logger.warn( problem );
    }
  }

  /** @param known the platform's roles; empty when they could not be read, and then names are not checked */
  List<String> problems( Set<String> known ) {
    List<String> out = new ArrayList<>();
    String administrator = administrator();
    for ( SsoSettings.Registration r : settings.registrations() ) {
      Set<String> seen = new LinkedHashSet<>();
      r.userRoles.values().forEach( seen::addAll );
      for ( String role : seen ) {
        if ( isAdministrator( role, administrator == null ? ADMINISTRATOR : administrator ) ) {
          out.add( "SSO: sso.registration." + r.id + ".user-roles: " + notGiven( role ) );
        } else if ( !known.isEmpty() && !known.contains( role ) ) {
          out.add( "SSO: sso.registration." + r.id + ".user-roles names the role '" + role + "', which this server does not"
            + " have. Role names must match exactly, upper and lower case included." );
        }
      }
    }
    return out;
  }
}
