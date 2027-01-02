/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.pentaho.platform.security.policy.rolebased.RoleBindingStruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs {@link PermissionSeeder} once per start (CWBA-1114). It is among the last listeners in systemListeners.xml, so
 * the plugins are loaded and their permissions published, and the repository is up; it works on its own thread, with
 * system rights, like the connector removal check. Never stops the start: when it fails nothing is recorded, so the
 * next start tries again.
 */
public class PermissionSeedListener implements IPentahoSystemListener {

  private static final Logger log = LoggerFactory.getLogger( PermissionSeedListener.class );

  @Override
  public boolean startup( IPentahoSession session ) {
    Path system = Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
    Thread seed = new Thread( () -> {
      try {
        SecurityHelper.getInstance().runAsSystem( () -> {
          PluginPermissionRegistrar registrar = PentahoSystem.get( PluginPermissionRegistrar.class );
          if ( registrar == null ) {
            log.warn( "Plugin Manager: no plugin permission registrar; plugin permissions are not given to roles" );
            return null;
          }
          PermissionSeeder.Result r = PermissionSeeder.run( system, registrar.published(), registrar.present(),
            new DaoBindings(), Clock.systemUTC() );
          if ( !r.given().isEmpty() || !r.taken().isEmpty() || !r.skipped().isEmpty() || !r.moved().isEmpty() ) {
            log.info( "Plugin Manager: plugin permissions given {}, taken away {}, roles not found {}, moved {}",
              r.given(), r.taken(), r.skipped(), r.moved() );
          }
          return null;
        } );
      } catch ( Exception | LinkageError e ) {
        log.error( "Plugin Manager: the plugins' default role assignments could not be made; the next start tries again",
          e );
      }
    }, "plugin-manager-permissions" );
    seed.setDaemon( true );
    seed.start();
    return true;
  }

  @Override
  public void shutdown() {
    // nothing held
  }

  /** The default tenant's role bindings, through the platform's role-binding store. */
  static final class DaoBindings implements PermissionSeeder.Bindings {

    private final IRoleAuthorizationPolicyRoleBindingDao dao =
      PentahoSystem.get( IRoleAuthorizationPolicyRoleBindingDao.class );

    @Override
    public Set<String> roles() {
      IUserRoleListService list = PentahoSystem.get( IUserRoleListService.class );
      return list == null ? Set.of() : new HashSet<>( list.getAllRoles() );
    }

    @Override
    public Set<String> immutable() {
      Set<String> out = struct().immutableRoles;
      return out == null ? Set.of() : out;
    }

    @Override
    public Map<String, List<String>> bound() {
      Map<String, List<String>> out = struct().bindingMap;
      return out == null ? Map.of() : out;
    }

    @Override
    public void set( String role, List<String> permissions ) {
      dao.setRoleBindings( role, permissions );
    }

    private RoleBindingStruct struct() {
      if ( dao == null ) {
        throw new IllegalStateException( "no role-binding store" );
      }
      return dao.getRoleBindingStruct( null );
    }
  }
}
