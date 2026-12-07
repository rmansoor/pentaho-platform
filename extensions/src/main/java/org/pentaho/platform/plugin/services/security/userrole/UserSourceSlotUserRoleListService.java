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

package org.pentaho.platform.plugin.services.security.userrole;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The "user-source" slot of the {@link CompositeUserRoleListService}: answers with the union of every
 * {@link IUserRoleListService} a plugin publishes with attribute {@code helix.user-source=true}, e.g. the
 * Helix SSO plugin's federated user store. Empty (never null) when no plugin publishes one, so the
 * composite's FIRST_MATCH strategy moves on.
 * <p>
 * Looked up per call: plugins register after the system context is built. A source that fails is
 * logged and skipped, so one broken plugin cannot break user and role lookups for everyone.
 */
public class UserSourceSlotUserRoleListService implements IUserRoleListService {

  public static final String USER_SOURCE_ATTRIBUTE = "helix.user-source";

  private static final Log logger = LogFactory.getLog( UserSourceSlotUserRoleListService.class );

  private final Supplier<List<IUserRoleListService>> lookup;

  public UserSourceSlotUserRoleListService() {
    this( () -> PentahoSystem.getAll( IUserRoleListService.class, null, Map.of( USER_SOURCE_ATTRIBUTE, "true" ) ) );
  }

  UserSourceSlotUserRoleListService( Supplier<List<IUserRoleListService>> lookup ) {
    this.lookup = lookup;
  }

  private List<String> union( Function<IUserRoleListService, List<String>> call ) {
    List<IUserRoleListService> sources;
    try {
      sources = lookup.get();
    } catch ( RuntimeException e ) {
      logger.warn( "Could not look up plugin user sources; answering empty", e );
      return Collections.emptyList();
    }
    if ( sources == null || sources.isEmpty() ) {
      return Collections.emptyList();
    }
    Set<String> out = new LinkedHashSet<>();
    for ( IUserRoleListService source : sources ) {
      if ( source == this ) {
        continue;
      }
      try {
        List<String> part = call.apply( source );
        if ( part != null ) {
          out.addAll( part );
        }
      } catch ( RuntimeException e ) {
        logger.warn( "User source " + source.getClass().getName() + " failed; skipped", e );
      }
    }
    return new ArrayList<>( out );
  }

  @Override public List<String> getAllRoles() {
    return union( IUserRoleListService::getAllRoles );
  }

  @Override public List<String> getSystemRoles() {
    return Collections.emptyList();
  }

  @Override public List<String> getAllRoles( ITenant tenant ) {
    return union( s -> s.getAllRoles( tenant ) );
  }

  @Override public List<String> getAllUsers() {
    return union( IUserRoleListService::getAllUsers );
  }

  @Override public List<String> getAllUsers( ITenant tenant ) {
    return union( s -> s.getAllUsers( tenant ) );
  }

  @Override public List<String> getUsersInRole( ITenant tenant, String role ) {
    return union( s -> s.getUsersInRole( tenant, role ) );
  }

  @Override public List<String> getRolesForUser( ITenant tenant, String username ) {
    return union( s -> s.getRolesForUser( tenant, username ) );
  }
}
