/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IContentInfo;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IPluginOperation;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.engine.perspective.IPluginPerspectiveManager;
import org.pentaho.platform.api.engine.perspective.pojo.IPluginPerspective;
import org.pentaho.platform.api.usersettings.IUserSettingService;
import org.pentaho.platform.api.usersettings.pojo.IUserSetting;
import com.crosswalkdata.platform.util.Engines;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.util.VersionHelper;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.ui.xul.XulOverlay;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * [helix] {@code GET /api/helix/bootstrap}: everything the Helix console needs to start, in one call (CWBA-9, SHL-09).
 * It replaces the GWT console's ~10 start-up calls: user name, administrator check, executable types, plugin
 * settings, perspectives, overlays, user settings, authentication provider, locale and version.
 *
 * <p>Every value is worked out on the server for the session making the request. Nothing is read from request
 * parameters, so one user can't ask for another user's permissions or menus. The response is never cached
 * ({@code Cache-Control: no-store}): it is per user, and a shared cache must not hand it to someone else.
 *
 * <p>Each section is read on its own. If one source fails (a broken plugin, for example), the error is logged and
 * that section is empty, so the console still starts. Permission flags fail closed: an error reads as "not
 * allowed".
 */
@Path( "/helix/" )
@Facet( name = "Unsupported" )
public class ConsoleBootstrapResource extends AbstractJaxRSResource {

  /** Bumped when a field is removed or changes meaning; the console checks it. */
  static final int CONTRACT_VERSION = 1;

  static final String READ = "org.pentaho.repository.read";
  static final String CREATE = "org.pentaho.repository.create";
  static final String PUBLISH = "org.pentaho.security.publish";
  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";
  static final String SCHEDULE = "org.pentaho.scheduler.manage";
  static final String EXECUTE_SCHEDULES = "org.pentaho.scheduler.execute";
  static final String MANAGE_DATA_SOURCES = "org.pentaho.platform.dataaccess.datasource.security.manage";
  /** Manage Plugins (ManagePluginsAction): the Plugin Manager's pages and the connector drivers (CWBA-1231). */
  static final String MANAGE_PLUGINS = "org.pentaho.helix.plugins.manage";
  /** Manage Branding (ManageBrandingAction, CWBA-1482): Administration > Branding and the brand API's admin calls. */
  static final String MANAGE_BRANDING = "org.pentaho.helix.branding.manage";

  /** Security providers whose passwords the user can change from the console (as the GWT user menu decides). */
  static final Set<String> PASSWORD_PROVIDERS = Set.of( "jackrabbit", "super" );

  /** User settings with their own endpoints and possibly large values; the console loads them on demand. */
  static final Set<String> LAZY_SETTINGS = Set.of( "favorites", "recent" );

  private static final Log logger = LogFactory.getLog( ConsoleBootstrapResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Where the bootstrap reads from: the platform in production, stubs in tests. */
  interface Sources {
    String userName();

    List<String> roles();

    boolean isAllowed( String action );

    List<IContentInfo> contentTypes();

    List<IPluginPerspective> perspectives();

    List<XulOverlay> overlays();

    List<IUserSetting> userSettings();

    String securityProvider();

    String locale();

    String version();

    String systemSetting( String name );

    /** The ids of the plugins the server loaded (CWBA-1032: which engines are installed). */
    default List<String> registeredPlugins() {
      return Collections.emptyList();
    }

    /** A system.properties setting ({@code system.<name>}), or "" when unset. */
    default String systemProperty( String name ) {
      return "";
    }

    /** What the console hides for this user (CWBA-1131); empty when nothing is. */
    default Map<String, Object> hidden() {
      return Collections.emptyMap();
    }

    /**
     * The brand block (CWBA-1483): the published brand's public fields plus e-mail, reports and layout, and the problem
     * flag when {@code canManageBranding}; null when there is no brand service.
     */
    default Map<String, Object> brand( String contextPath, String language, boolean canManageBranding ) {
      return null;
    }

    /**
     * The brand block with the navigation worked out for the user's roles (CWBA-1498: {@code layout.nav}); without an
     * override, the block without roles.
     */
    default Map<String, Object> brand( String contextPath, String language, boolean canManageBranding,
                                       List<String> roles ) {
      return brand( contextPath, language, canManageBranding );
    }
  }

  private final Sources sources;

  public ConsoleBootstrapResource() {
    this( new PlatformSources() );
  }

  ConsoleBootstrapResource( Sources sources ) {
    this.sources = sources;
  }

  @GET
  @Path( "/bootstrap" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getBootstrap() throws JsonProcessingException {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    noStore.setPrivate( true );
    return Response.ok( JSON.writeValueAsString( bootstrap() ), MediaType.APPLICATION_JSON )
      .cacheControl( noStore )
      .build();
  }

  /**
   * What the console hides for the signed-in user (CWBA-1131), as in the bootstrap's {@code hidden}: to refresh after a
   * role or plugin change without reloading the console.
   */
  @GET
  @Path( "/hidden" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getHidden() throws JsonProcessingException {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    noStore.setPrivate( true );
    return Response.ok( JSON.writeValueAsString( hidden() ), MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }

  /**
   * The hidden block. When it can't be read the console hides nothing: its hiding is only for comfort, the server
   * still refuses what the user may not do.
   */
  Map<String, Object> hidden() {
    Map<String, Object> h = read( "hidden items", sources::hidden, Collections.<String, Object>emptyMap() );
    if ( h.isEmpty() ) {
      Map<String, Object> none = new LinkedHashMap<>();
      none.put( "menus", Collections.emptyList() );
      none.put( "newItems", Collections.emptyList() );
      none.put( "adminTabs", Collections.emptyList() );
      none.put( "contentTypes", Collections.emptyMap() );
      return none;
    }
    return h;
  }

  Map<String, Object> bootstrap() {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "contract", CONTRACT_VERSION );

    String name = read( "user name", sources::userName, "" );
    Map<String, Object> user = new LinkedHashMap<>();
    user.put( "name", name );
    user.put( "home", name.isEmpty() ? "/public" : "/home/" + name );
    user.put( "roles", read( "roles", sources::roles, Collections.emptyList() ) );
    out.put( "user", user );

    out.put( "permissions", permissions() );

    String provider = read( "security provider", sources::securityProvider, "" );
    Map<String, Object> authentication = new LinkedHashMap<>();
    authentication.put( "provider", provider );
    authentication.put( "canChangePassword", PASSWORD_PROVIDERS.contains( provider ) );
    out.put( "authentication", authentication );

    out.put( "locale", read( "locale", sources::locale, "" ) );
    out.put( "productVersion", read( "version", sources::version, "" ) );
    out.put( "executableTypes", executableTypes() );
    out.put( "perspectives", perspectives() );
    out.put( "engines", engines() );
    out.put( "hidden", hidden() );
    out.put( "overlays", overlays() );
    out.put( "userSettings", userSettings() );
    out.put( "system", system() );
    // CWBA-1483: added within contract 1; the console shows Helix's own brand when it is missing or null
    boolean manageBranding = allowed( MANAGE_BRANDING );
    String contextPath = httpServletRequest == null ? "/pentaho" : httpServletRequest.getContextPath();
    List<String> roles = read( "roles", sources::roles, Collections.<String>emptyList() );
    out.put( "brand", read( "brand", () -> sources.brand( contextPath, (String) out.get( "locale" ), manageBranding,
      roles ), null ) );
    return out;
  }

  private Map<String, Boolean> permissions() {
    Map<String, Boolean> out = new LinkedHashMap<>();
    out.put( "canRead", allowed( READ ) );
    boolean create = allowed( CREATE );
    out.put( "canCreate", create );
    // The GWT console gates editing content on the same create permission.
    out.put( "canEdit", create );
    out.put( "canPublish", allowed( PUBLISH ) );
    out.put( "canAdminister", allowed( ADMINISTER_SECURITY ) );
    out.put( "canSchedule", allowed( SCHEDULE ) );
    out.put( "canExecuteSchedules", allowed( EXECUTE_SCHEDULES ) );
    out.put( "hasDataAccess", allowed( MANAGE_DATA_SOURCES ) );
    // CWBA-1231: added within contract 1; a console that doesn't know it ignores it
    out.put( "canManagePlugins", allowed( MANAGE_PLUGINS ) );
    // CWBA-1482: added within contract 1, like canManagePlugins
    out.put( "canManageBranding", allowed( MANAGE_BRANDING ) );
    return out;
  }

  private boolean allowed( String action ) {
    return read( "permission " + action, () -> sources.isAllowed( action ), false );
  }

  private List<Map<String, Object>> executableTypes() {
    List<Map<String, Object>> out = new ArrayList<>();
    for ( IContentInfo info : read( "content types", sources::contentTypes, Collections.<IContentInfo>emptyList() ) ) {
      if ( info == null ) {
        continue;
      }
      Map<String, Object> type = new LinkedHashMap<>();
      type.put( "extension", info.getExtension() );
      type.put( "title", info.getTitle() );
      type.put( "description", info.getDescription() );
      type.put( "iconUrl", info.getIconUrl() );
      List<Map<String, String>> operations = new ArrayList<>();
      boolean canSchedule = false;
      boolean canEdit = false;
      if ( info.getOperations() != null ) {
        for ( IPluginOperation operation : info.getOperations() ) {
          Map<String, String> op = new LinkedHashMap<>();
          op.put( "id", operation.getId() );
          op.put( "perspective", operation.getPerspective() );
          operations.add( op );
          canSchedule |= "SCHEDULE_NEW".equals( operation.getId() );
          canEdit |= "EDIT".equals( operation.getId() );
        }
      }
      type.put( "canSchedule", canSchedule );
      type.put( "canEdit", canEdit );
      type.put( "operations", operations );
      out.add( type );
    }
    return out;
  }

  /**
   * CWBA-1032: which optional engines are installed, and the file types each needs. Only for a signed-in user: the
   * bootstrap is behind sign-in, and the login page doesn't ask for it.
   */
  private List<Map<String, Object>> engines() {
    List<Map<String, Object>> out = new ArrayList<>();
    for ( Engines.State state : Engines.states( read( "plugins", sources::registeredPlugins, Collections.<String>emptyList() ) ) ) {
      Map<String, Object> engine = new LinkedHashMap<>();
      engine.put( "id", state.engine().id() );
      engine.put( "runtime", state.runtime() );
      engine.put( "designer", state.designer() );
      engine.put( "fileTypes", state.engine().fileTypes() );
      out.add( engine );
    }
    return out;
  }

  private List<Map<String, Object>> perspectives() {
    List<Map<String, Object>> out = new ArrayList<>();
    // The perspective manager already drops perspectives whose required security actions the user lacks.
    for ( IPluginPerspective p : read( "perspectives", sources::perspectives,
      Collections.<IPluginPerspective>emptyList() ) ) {
      if ( p == null ) {
        continue;
      }
      Map<String, Object> perspective = new LinkedHashMap<>();
      perspective.put( "id", p.getId() );
      perspective.put( "title", p.getTitle() );
      perspective.put( "contentUrl", p.getContentUrl() );
      perspective.put( "layoutPriority", p.getLayoutPriority() );
      perspective.put( "resourceBundleUri", p.getResourceBundleUri() );
      out.add( perspective );
    }
    return out;
  }

  private List<Map<String, Object>> overlays() {
    List<Map<String, Object>> out = new ArrayList<>();
    for ( XulOverlay o : read( "overlays", sources::overlays, Collections.<XulOverlay>emptyList() ) ) {
      if ( o == null ) {
        continue;
      }
      Map<String, Object> overlay = new LinkedHashMap<>();
      overlay.put( "id", o.getId() );
      overlay.put( "overlayUri", o.getOverlayUri() );
      overlay.put( "source", o.getSource() );
      overlay.put( "resourceBundleUri", o.getResourceBundleUri() );
      overlay.put( "priority", o.getPriority() );
      out.add( overlay );
    }
    return out;
  }

  private Map<String, String> userSettings() {
    Map<String, String> out = new LinkedHashMap<>();
    for ( IUserSetting s : read( "user settings", sources::userSettings, Collections.<IUserSetting>emptyList() ) ) {
      if ( s != null && s.getSettingName() != null && !LAZY_SETTINGS.contains( s.getSettingName() ) ) {
        out.put( s.getSettingName(), s.getSettingValue() );
      }
    }
    return out;
  }

  private Map<String, String> system() {
    Map<String, String> out = new LinkedHashMap<>();
    for ( String name : List.of( "documentation-url", "startup-perspective", "show-only-perspective" ) ) {
      out.put( name, read( "system setting " + name, () -> sources.systemSetting( name ), "" ) );
    }
    // Cross-site request protection (CWBA-746): the console hides editors that can't send the token while it is on.
    String enforce = read( "system property csrf-enforce", () -> sources.systemProperty( "csrf-enforce" ), "" );
    out.put( "csrf-enforce", "false".equalsIgnoreCase( enforce == null ? "" : enforce.trim() ) ? "false" : "true" );
    return out;
  }

  private static <T> T read( String what, Supplier<T> supplier, T fallback ) {
    try {
      T value = supplier.get();
      return value == null ? fallback : value;
    } catch ( RuntimeException e ) {
      logger.error( "Console bootstrap: could not read " + what + "; using the default", e );
      return fallback;
    }
  }

  /** Reads from the platform, always for the session on the current request thread. */
  static class PlatformSources implements Sources {

    private static IPentahoSession session() {
      return PentahoSessionHolder.getSession();
    }

    @Override
    public String userName() {
      IPentahoSession session = session();
      return session == null ? null : session.getName();
    }

    @Override
    public List<String> roles() {
      Authentication auth = SecurityContextHolder.getContext().getAuthentication();
      if ( auth == null || auth.getAuthorities() == null ) {
        return Collections.emptyList();
      }
      Set<String> roles = new TreeSet<>();
      for ( GrantedAuthority authority : auth.getAuthorities() ) {
        if ( authority != null && authority.getAuthority() != null ) {
          roles.add( authority.getAuthority() );
        }
      }
      return new ArrayList<>( roles );
    }

    @Override
    public boolean isAllowed( String action ) {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( action );
    }

    @Override
    public List<IContentInfo> contentTypes() {
      IPluginManager manager = PentahoSystem.get( IPluginManager.class, session() );
      if ( manager == null ) {
        return Collections.emptyList();
      }
      List<IContentInfo> out = new ArrayList<>();
      for ( String type : manager.getContentTypes() ) {
        out.add( manager.getContentTypeInfo( type ) );
      }
      return out;
    }

    @Override
    public List<String> registeredPlugins() {
      IPluginManager manager = PentahoSystem.get( IPluginManager.class, session() );
      return manager == null ? Collections.emptyList() : manager.getRegisteredPlugins();
    }

    @Override
    public List<IPluginPerspective> perspectives() {
      IPluginPerspectiveManager manager = PentahoSystem.get( IPluginPerspectiveManager.class, session() );
      return manager == null ? Collections.emptyList() : manager.getPluginPerspectives();
    }

    @Override
    public List<XulOverlay> overlays() {
      IPluginManager manager = PentahoSystem.get( IPluginManager.class, session() );
      return manager == null ? Collections.emptyList() : manager.getOverlays();
    }

    @Override
    public List<IUserSetting> userSettings() {
      IUserSettingService service = PentahoSystem.get( IUserSettingService.class, session() );
      return service == null ? Collections.emptyList() : service.getUserSettings();
    }

    @Override
    public String securityProvider() {
      ISystemConfig config = PentahoSystem.get( ISystemConfig.class );
      if ( config == null || config.getConfiguration( "security" ) == null ) {
        return null;
      }
      try {
        return config.getConfiguration( "security" ).getProperties().getProperty( "provider" );
      } catch ( java.io.IOException e ) {
        throw new IllegalStateException( e );
      }
    }

    @Override
    public String locale() {
      return LocaleHelper.getLocale().toString();
    }

    @Override
    public Map<String, Object> brand( String contextPath, String language, boolean canManageBranding ) {
      return brand( contextPath, language, canManageBranding, Collections.emptyList() );
    }

    @Override
    public Map<String, Object> brand( String contextPath, String language, boolean canManageBranding,
                                      List<String> roles ) {
      com.crosswalkdata.helix.brand.BrandService brand = com.crosswalkdata.helix.brand.BrandService.forServer();
      return com.crosswalkdata.helix.brand.BrandView.bootstrapView( brand.published(), brand.tokenMap(), contextPath,
        language == null || language.isEmpty() ? null : language, canManageBranding, roles );
    }

    @Override
    public Map<String, Object> hidden() {
      com.crosswalkdata.platform.pluginmgr.access.PluginAccess access =
        com.crosswalkdata.platform.pluginmgr.access.PluginAccess.get();
      return access.hidden( com.crosswalkdata.platform.pluginmgr.access.PluginAccess.currentUser(),
        LocaleHelper.getLocale() );
    }

    @Override
    public String version() {
      return VersionHelper.getVersionInfo( PentahoSystem.class ).getVersionNumber();
    }

    @Override
    public String systemSetting( String name ) {
      return PentahoSystem.getSystemSetting( name, "" );
    }

    @Override
    public String systemProperty( String name ) {
      ISystemConfig config = PentahoSystem.get( ISystemConfig.class );
      String value = config == null ? null : config.getProperty( "system." + name );
      return value == null ? "" : value;
    }
  }
}
