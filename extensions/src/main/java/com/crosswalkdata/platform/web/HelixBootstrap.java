/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import org.pentaho.platform.api.engine.perspective.pojo.IPluginPerspective;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The answer of {@code GET /api/helix/bootstrap} (CWBA-1373, CWBA-1379): who the user is and what they may do, in one
 * call, in the shape the Helix console reads (contract 1). Every value is worked out for the current session. The console
 * only uses it to decide what to show; the server still checks every request.
 *
 * <p>{@code engines}, which the console treats as optional, is left out (every engine counts as installed): helix-10.1
 * has no engine model behind it. {@code hidden} is added by {@link HelixBootstrapResource} (see {@link #hidden}).
 * {@code csrf-enforce} is left out of {@code system} because the CSRF filter is not part of the war's filter chain (the
 * console reads a missing value as off).
 */
public final class HelixBootstrap {

  /** The contract version the console expects. */
  public static final int CONTRACT = 1;

  /**
   * Bootstrap permission to the platform action that decides it (the table is the console's own). {@code canManagePlugins}
   * is left out: helix-10.1 has no server check for it, no role holds it, and the console treats a missing value as
   * granted, as the server does.
   */
  static final Map<String, String> PERMISSION_ACTIONS = permissionActions();

  /** Settings of pentaho.xml the console reads. */
  public static final List<String> SYSTEM_SETTINGS = List.of( "documentation-url", "startup-perspective", "show-only-perspective" );

  private HelixBootstrap() {
  }

  private static Map<String, String> permissionActions() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put( "canRead", "org.pentaho.repository.read" );
    m.put( "canCreate", "org.pentaho.repository.create" );
    m.put( "canPublish", "org.pentaho.security.publish" );
    m.put( "canAdminister", "org.pentaho.security.administerSecurity" );
    m.put( "canSchedule", "org.pentaho.scheduler.manage" );
    m.put( "canExecuteSchedules", "org.pentaho.scheduler.execute" );
    m.put( "hasDataAccess", "org.pentaho.platform.dataaccess.datasource.security.manage" );
    return m;
  }

  /**
   * @param userName     the signed-in user
   * @param home         the user's home folder
   * @param roles        the user's roles
   * @param allowed      whether the user may do a platform action (by its id)
   * @param locale       the session's locale, as a language tag
   * @param version      the product version, or ""
   * @param perspectives the plugins' perspectives
   * @param setting      a pentaho.xml setting by name, or null (also read: {@code edit-permission})
   * @param features     the optional features this server serves (see {@link #features})
   */
  public static Map<String, Object> build( String userName, String home, List<String> roles, Predicate<String> allowed,
                                           String locale, String version, List<? extends IPluginPerspective> perspectives,
                                           java.util.function.Function<String, String> setting, List<String> features ) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "contract", CONTRACT );

    Map<String, Object> user = new LinkedHashMap<>();
    user.put( "name", userName );
    user.put( "home", home );
    user.put( "roles", roles );
    out.put( "user", user );

    Map<String, Object> permissions = new LinkedHashMap<>();
    PERMISSION_ACTIONS.forEach( ( key, action ) -> permissions.put( key, allowed.test( action ) ) );
    // as GET /api/repo/files/canEdit: the permission named by pentaho.xml's edit-permission, none set means yes
    String editPermission = setting == null ? null : setting.apply( "edit-permission" );
    permissions.put( "canEdit", editPermission == null || editPermission.isEmpty() || allowed.test( editPermission ) );
    out.put( "permissions", permissions );

    Map<String, Object> authentication = new LinkedHashMap<>();
    authentication.put( "provider", "repository" );
    authentication.put( "canChangePassword", true );
    out.put( "authentication", authentication );

    out.put( "locale", locale );
    out.put( "productVersion", version );
    out.put( "executableTypes", List.of() );

    List<Map<String, Object>> list = new ArrayList<>();
    if ( perspectives != null ) {
      for ( IPluginPerspective p : perspectives ) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put( "id", p.getId() );
        m.put( "title", p.getTitle() );
        m.put( "contentUrl", p.getContentUrl() );
        m.put( "layoutPriority", p.getLayoutPriority() );
        m.put( "resourceBundleUri", p.getResourceBundleUri() );
        list.add( m );
      }
    }
    out.put( "perspectives", list );
    out.put( "userSettings", Map.of() );

    Map<String, Object> system = new LinkedHashMap<>();
    for ( String key : SYSTEM_SETTINGS ) {
      String value = setting == null ? null : setting.apply( key );
      if ( value != null ) {
        system.put( key, value );
      }
    }
    out.put( "system", system );
    out.put( "features", features );
    return out;
  }

  /**
   * The bootstrap's {@code hidden} block (CWBA-1131), also served alone by {@code GET /api/helix/hidden}: what the console
   * hides for the user, from the loaded plugins' permissions. When it can't be read, or is empty, the console hides
   * nothing: its hiding is only for comfort, the server still refuses what the user may not do.
   *
   * @param source the block, as {@code PluginAccess.hidden} gives it
   */
  public static Map<String, Object> hidden( Supplier<Map<String, Object>> source ) {
    Map<String, Object> h;
    try {
      h = source.get();
    } catch ( RuntimeException e ) {
      org.apache.commons.logging.LogFactory.getLog( HelixBootstrap.class ).warn( "hidden items could not be read; "
        + "the console hides nothing", e );
      h = null;
    }
    if ( h == null || h.isEmpty() ) {
      Map<String, Object> none = new LinkedHashMap<>();
      none.put( "menus", List.of() );
      none.put( "newItems", List.of() );
      none.put( "adminTabs", List.of() );
      none.put( "contentTypes", Map.of() );
      return none;
    }
    return h;
  }

  /**
   * The optional features this server serves, which the console asks about only when listed: {@code sso} when the
   * helix-sso plugin is installed. {@code connectors} (/api/connectors/v1) and {@code sign-in-locks} (/api/sign-in-locks)
   * are not served by helix-10.1 and are not listed; a build that serves them adds them here.
   *
   * @param installedPlugins the ids of the plugins the plugin manager registered
   */
  public static List<String> features( java.util.Collection<String> installedPlugins ) {
    List<String> features = new ArrayList<>();
    if ( installedPlugins != null && installedPlugins.contains( "helix-sso" ) ) {
      features.add( "sso" );
    }
    return features;
  }
}
