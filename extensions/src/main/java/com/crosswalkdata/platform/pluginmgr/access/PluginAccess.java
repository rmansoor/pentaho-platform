/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.platform.pluginmgr.access;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissionRegistrar;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.Manifest.Action;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The one answer to "may this user do this with a plugin's item" on the server (CWBA-1130, design 9043970 section 5),
 * from the guards in the loaded plugins' manifests. {@link PluginAccessFilter} asks it for every request, the file
 * listings for the types to leave out, and the scheduler ({@link IPluginAccess}) for a schedule's owner.
 * <p>
 * What it never does: give anything. Repository permissions still apply on top; this only takes away.
 */
public class PluginAccess implements IPluginAccess {

  private static final Logger log = LoggerFactory.getLogger( PluginAccess.class );

  private final Supplier<List<Manifest>> loaded;
  private final PluginRoutes routes;
  private volatile List<Manifest> builtFrom;
  private volatile AccessRules rules = AccessRules.NONE;

  /** On the server: the manifests of the plugins that loaded, as the registrar has them. */
  public PluginAccess() {
    this( () -> {
      PluginPermissionRegistrar registrar = PentahoSystem.get( PluginPermissionRegistrar.class );
      return registrar == null ? List.of() : registrar.present();
    }, new PluginRoutes( PluginRoutes.onThisServer() ) );
  }

  /** With no other routes into plugins than {@code /plugin/} (tests). */
  public PluginAccess( Supplier<List<Manifest>> loaded ) {
    this( loaded, new PluginRoutes( NO_LOOKUP ) );
  }

  public PluginAccess( Supplier<List<Manifest>> loaded, PluginRoutes routes ) {
    this.loaded = loaded;
    this.routes = routes;
  }

  static final PluginRoutes.Lookup NO_LOOKUP = new PluginRoutes.Lookup() {
    @Override
    public String servicePlugin( String path ) {
      return null;
    }

    @Override
    public String beanOwner( String beanId ) {
      return null;
    }

    @Override
    public String gwtServiceOwner( String serviceId ) {
      return null;
    }

    @Override
    public boolean isPlugin( String id ) {
      return false;
    }
  };

  /** The servlets that run a solution file named in their parameters (xaction), checked by its type. */
  static final java.util.Set<String> ACTION_SERVLETS = java.util.Set.of( "/viewaction", "/serviceaction",
    "/serviceactionservice", "/solutionengineinteractivityservice" );

  /** The server's instance, or one built now when none was published (tests, early in start-up). */
  public static PluginAccess get() {
    PluginAccess access = PentahoSystem.get( PluginAccess.class );
    return access != null ? access : new PluginAccess();
  }

  /** The rules for the plugins loaded now; rebuilt when they change. */
  public AccessRules rules() {
    List<Manifest> now = loaded.get();
    if ( now != builtFrom ) {
      synchronized ( this ) {
        if ( now != builtFrom ) {
          rules = new AccessRules( now );
          builtFrom = now;
        }
      }
    }
    return rules;
  }

  /** The verdict on a request: allowed, or the permission that is missing. */
  public record Denied( String plugin, String permission, String name, Action action ) {
  }

  /**
   * What a request at this (normalised) path needs that the user lacks: a guarded REST path of a plugin, or a
   * repository file by its type and what the request does with it.
   */
  public Optional<Denied> check( String path, String method, Predicate<String> holds ) {
    return check( path, method, name -> null, holds );
  }

  /**
   * As {@link #check(String, String, Predicate)}, for every route into a plugin (CWBA-1130 review):
   * <ul>
   *   <li>the plugin's own guarded paths, and repository files by type;</li>
   *   <li>another route to a plugin ({@link PluginRoutes}), checked as {@code /plugin/<id>/<rest>}, and when no
   *   guard of the plugin lines up with that, with every permission its guarded paths need;</li>
   *   <li>the Analysis engine's query service: it runs queries, so it needs what running Analysis content needs;</li>
   *   <li>the xaction servlets: the file in their parameters ({@code path}, or {@code solution}/{@code path}/
   *   {@code action}), by type, to run.</li>
   * </ul>
   *
   * @param parameter a request parameter by name; read only for the xaction servlets
   */
  public Optional<Denied> check( String path, String method, java.util.function.Function<String, String> parameter,
                                 Predicate<String> holds ) {
    AccessRules r = rules();
    if ( r.isEmpty() ) {
      return Optional.empty();
    }
    String lower = path.toLowerCase( Locale.ROOT );
    Optional<AccessRules.Need> need = r.forPath( path, method );
    if ( need.isEmpty() ) {
      need = forRepositoryFile( r, lower, method );
    }
    if ( need.isEmpty() ) {
      Optional<PluginRoutes.Route> route = routes.resolve( path );
      if ( route.isPresent() ) {
        need = r.forPath( route.get().asPluginPath(), method );
        if ( need.isEmpty() ) {
          need = r.forPlugin( route.get().plugin(), method );
        }
      }
    }
    if ( need.isEmpty() && lower.equals( "/xmla" ) ) {
      for ( String type : org.pentaho.platform.engine.core.system.Engines.Engine.ANALYSIS.fileTypes() ) {
        need = r.forFile( "x." + type, Action.RUN );
        if ( need.isPresent() ) {
          break;
        }
      }
      if ( need.isEmpty() ) {
        for ( String plugin : org.pentaho.platform.engine.core.system.Engines.Engine.ANALYSIS.runtimePlugins() ) {
          need = r.forPlugin( plugin, method );
          if ( need.isPresent() ) {
            break;
          }
        }
      }
    }
    if ( need.isEmpty() && ACTION_SERVLETS.contains( lower ) ) {
      String file = actionFile( parameter );
      if ( file != null ) {
        need = r.forFile( file, Action.RUN );
      }
    }
    return need.flatMap( n -> missing( r, n, holds ) );
  }

  /** The file an xaction servlet runs: {@code path} when it names a file, else {@code action} (with solution/path). */
  static String actionFile( java.util.function.Function<String, String> parameter ) {
    String action = parameter.apply( "action" );
    if ( action != null && !action.isBlank() ) {
      return action;
    }
    String path = parameter.apply( "path" );
    return path == null || path.isBlank() ? null : path;
  }

  /** The file types the user may not see: browse, search and open leave their files out. */
  public Set<String> hiddenTypes( Predicate<String> holds ) {
    AccessRules r = rules();
    Set<String> hidden = new HashSet<>();
    for ( String type : r.guardedTypes() ) {
      r.forFile( "x." + type, Action.VIEW ).flatMap( n -> missing( r, n, holds ) ).ifPresent( d -> hidden.add( type ) );
    }
    return Set.copyOf( hidden );
  }

  /** The signed-in user's permissions, as the authorization policy has them. */
  public static Predicate<String> currentUser() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy == null ? p -> false : policy::isAllowed;
  }

  @Override
  public Optional<Missing> missingToRun( String userName, String filePath ) {
    try {
      return missingToRunOrFail( userName, filePath );
    } catch ( CannotCheck e ) {
      return Optional.empty(); // can't tell: nothing is paused on a guess
    }
  }

  @Override
  public Optional<Missing> missingToRunOrFail( String userName, String filePath ) {
    AccessRules r = rules();
    Optional<AccessRules.Need> need = r.forFile( filePath, Action.RUN );
    if ( need.isEmpty() ) {
      return Optional.empty();
    }
    Set<String> held = heldBy( userName );
    if ( held == null ) {
      throw new CannotCheck( "the roles of " + userName + " can't be read now" );
    }
    return missing( r, need.get(), held::contains ).map( d -> new Missing( d.permission(), d.name(), d.plugin() ) );
  }

  @Override
  public Set<String> guardedTypes() {
    return rules().guardedTypes();
  }

  @Override
  public Set<String> hiddenTypesForCurrentUser() {
    return rules().isEmpty() ? Set.of() : hiddenTypes( currentUser() );
  }

  @Override
  public Optional<Missing> missingForCurrentUser( String filePath, String action ) {
    AccessRules r = rules();
    if ( r.isEmpty() || filePath == null ) {
      return Optional.empty();
    }
    Action a = Action.valueOf( action.toUpperCase( Locale.ROOT ) );
    return r.forFile( filePath, a ).flatMap( n -> missing( r, n, currentUser() ) )
      .map( d -> new Missing( d.permission(), d.name(), d.plugin() ) );
  }

  /**
   * The actions a user holds through their roles: none for a user without roles; null when they can't be read (no
   * user and role services yet, or an error), so a caller can tell "lacks it" from "can't tell".
   */
  Set<String> heldBy( String userName ) {
    try {
      IUserRoleListService roles = PentahoSystem.get( IUserRoleListService.class );
      IRoleAuthorizationPolicyRoleBindingDao bindings = PentahoSystem.get( IRoleAuthorizationPolicyRoleBindingDao.class );
      if ( roles == null || bindings == null || userName == null ) {
        return null;
      }
      List<String> of = roles.getRolesForUser( null, userName );
      return of == null || of.isEmpty() ? Set.of() : Set.copyOf( bindings.getBoundLogicalRoleNames( of ) );
    } catch ( RuntimeException e ) {
      log.warn( "Plugin permissions: the roles of {} can't be read: {}", userName, e.getMessage() );
      return null;
    }
  }

  private static Optional<Denied> missing( AccessRules r, AccessRules.Need need, Predicate<String> holds ) {
    return need.permissions().stream().sorted().filter( p -> !holds.test( p ) ).findFirst()
      .map( p -> new Denied( need.plugin(), p, r.name( p ), need.action() ) );
  }

  /**
   * A repository file in the (lower-case) path, and what the request does with it:
   * <ul>
   *   <li>{@code /api/repos/<file>/<what>}: {@code content} views it, {@code edit…} edits it, anything else (viewer,
   *   generatedContent, report, parameters, default) runs it;</li>
   *   <li>{@code /api/repo/files/<file>[/<what>]}: a change (not GET, HEAD, OPTIONS) or a move or rename edits it,
   *   {@code download}, {@code download-items} and {@code generatedContent} export it (run), the rest views it.</li>
   * </ul>
   */
  static Optional<AccessRules.Need> forRepositoryFile( AccessRules r, String path, String method ) {
    String m = method == null ? "GET" : method.toUpperCase( Locale.ROOT );
    boolean safe = Manifest.SAFE_METHODS.contains( m );
    if ( path.startsWith( "/api/repos/" ) ) {
      String rest = path.substring( "/api/repos/".length() );
      int slash = rest.indexOf( '/' );
      if ( slash <= 0 ) {
        return Optional.empty();
      }
      String file = rest.substring( 0, slash );
      String what = rest.substring( slash + 1 );
      Action action = what.equals( "content" ) ? Action.VIEW
        : what.startsWith( "edit" ) ? Action.EDIT : Action.RUN;
      return r.forFile( file, action );
    }
    if ( path.startsWith( "/api/repo/files/" ) ) {
      String rest = path.substring( "/api/repo/files/".length() );
      int slash = rest.indexOf( '/' );
      String file = slash < 0 ? rest : rest.substring( 0, slash );
      String what = slash < 0 ? "" : rest.substring( slash + 1 );
      if ( !file.startsWith( ":" ) ) {
        return Optional.empty(); // not a file path: an endpoint of the resource itself
      }
      Action action;
      if ( !safe || what.equals( "move" ) || what.equals( "rename" ) ) {
        action = Action.EDIT;
      } else if ( what.startsWith( "download" ) || what.startsWith( "generatedcontent" ) ) {
        action = Action.RUN;
      } else {
        action = Action.VIEW;
      }
      return r.forFile( file, action );
    }
    return Optional.empty();
  }
}
