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

package org.pentaho.platform.web.http.security;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.ArrayList;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * CWBA-819: service identities. A user with the Service Identity role (the system setting
 * {@code service-identity-role}, "Service Identity" when unset) exists only so a site's server can show Studio
 * Dashboards with an API key; the person or program behind it never signs in. Giving a user the role needs Administer
 * Security, like any role.
 *
 * <p>A user is a service identity when the sign-in's authorities carry the role, or when the user store says the user
 * holds it. The store is asked at most every 30 seconds per user, so a role given after someone signed in takes effect
 * within half a minute. When the store can't be asked, only the authorities count.</p>
 */
public class ServiceIdentities {

  private static final Log logger = LogFactory.getLog( ServiceIdentities.class );

  public static final String SETTING = "service-identity-role";
  public static final String DEFAULT_ROLE = "Service Identity";
  static final long TTL_MS = 30_000L;
  private static final int MAX_CACHED = 1_000;

  private final Supplier<String> role;
  private final Function<String, List<String>> roles;
  private final LongSupplier clock;
  private final Map<String, Object[]> cache = new LinkedHashMap<>();

  public ServiceIdentities() {
    this( ServiceIdentities::configuredRole, ServiceIdentities::storeRoles, System::currentTimeMillis );
  }

  /**
   * @param role  the role's name now
   * @param roles the user's roles in the user store; null when they can't be read
   */
  ServiceIdentities( Supplier<String> role, Function<String, List<String>> roles, LongSupplier clock ) {
    this.role = role;
    this.roles = roles;
    this.clock = clock;
  }

  /** The role's name: the {@code service-identity-role} system setting, or "Service Identity". */
  public static String configuredRole() {
    String r = null;
    try {
      r = PentahoSystem.getSystemSetting( SETTING, DEFAULT_ROLE );
    } catch ( RuntimeException e ) {
      // no system settings yet (start-up, tests)
    }
    return r == null || r.isBlank() ? DEFAULT_ROLE : r.trim();
  }

  public String role() {
    return role.get();
  }

  /** Whether {@code user} is a service identity, by these authorities or by the user store. */
  public boolean is( String user, Collection<? extends GrantedAuthority> authorities ) {
    if ( user == null ) {
      return false;
    }
    String name = role();
    if ( authorities != null ) {
      for ( GrantedAuthority a : authorities ) {
        if ( a != null && name.equals( a.getAuthority() ) ) {
          return true;
        }
      }
    }
    List<String> held = rolesOf( user );
    return held != null && held.contains( name );
  }

  private List<String> rolesOf( String user ) {
    long now = clock.getAsLong();
    synchronized ( cache ) {
      Object[] hit = cache.get( user );
      if ( hit != null && (long) hit[ 0 ] > now ) {
        @SuppressWarnings( "unchecked" )
        List<String> held = (List<String>) hit[ 1 ];
        return held;
      }
    }
    List<String> held = roles.apply( user );
    synchronized ( cache ) {
      if ( cache.size() >= MAX_CACHED ) {
        cache.clear();
      }
      cache.put( user, new Object[] { now + TTL_MS, held } );
    }
    return held;
  }

  private static List<String> storeRoles( String user ) {
    try {
      return SecurityHelper.getInstance().runAsSystem( () -> {
        UserDetailsService users = PentahoSystem.get( UserDetailsService.class );
        if ( users == null ) {
          return null;
        }
        List<String> out = new ArrayList<>();
        users.loadUserByUsername( user ).getAuthorities().forEach( a -> out.add( a.getAuthority() ) );
        return out;
      } );
    } catch ( UsernameNotFoundException e ) {
      return List.of();
    } catch ( Exception e ) {
      logger.debug( "The roles of a user couldn't be read: " + e.getClass().getSimpleName() );
      return null;
    }
  }
}
