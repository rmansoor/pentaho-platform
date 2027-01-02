/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Test;
import org.pentaho.platform.api.engine.IContentInfo;
import org.pentaho.platform.api.engine.IPluginOperation;
import org.pentaho.platform.api.engine.perspective.pojo.IPluginPerspective;
import org.pentaho.platform.api.usersettings.pojo.IUserSetting;
import org.pentaho.ui.xul.XulOverlay;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ConsoleBootstrapResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** A user with fixed answers; tests override what they need. */
  private static class Stub implements ConsoleBootstrapResource.Sources {
    java.util.function.BiFunction<String, Boolean, java.util.Map<String, Object>> brand = ( language, manage ) -> null;
    String brandContextPath;

    @Override
    public java.util.Map<String, Object> brand( String contextPath, String language, boolean canManageBranding ) {
      brandContextPath = contextPath;
      return brand.apply( language, canManageBranding );
    }

    List<String> brandRoles;

    @Override
    public java.util.Map<String, Object> brand( String contextPath, String language, boolean canManageBranding,
                                                List<String> roles ) {
      brandRoles = roles;
      return brand( contextPath, language, canManageBranding );
    }

    String name = "suzy";
    Set<String> allowed = Set.of( ConsoleBootstrapResource.READ, ConsoleBootstrapResource.CREATE );
    String provider = "jackrabbit";
    List<IContentInfo> types = List.of();
    List<IPluginPerspective> perspectives = List.of();
    List<XulOverlay> overlays = List.of();
    List<IUserSetting> settings = List.of();
    List<String> plugins = List.of();
    java.util.function.Supplier<java.util.Map<String, Object>> hidden = java.util.Map::of;

    @Override public java.util.Map<String, Object> hidden() { return hidden.get(); }

    @Override public String userName() { return name; }
    @Override public List<String> roles() { return List.of( "Authenticated", "Power User" ); }
    @Override public boolean isAllowed( String action ) { return allowed.contains( action ); }
    @Override public List<IContentInfo> contentTypes() { return types; }
    @Override public List<IPluginPerspective> perspectives() { return perspectives; }
    @Override public List<String> registeredPlugins() { return plugins; }
    @Override public List<XulOverlay> overlays() { return overlays; }
    @Override public List<IUserSetting> userSettings() { return settings; }
    @Override public String securityProvider() { return provider; }
    @Override public String locale() { return "en_US"; }
    @Override public String version() { return "11.1.0.0-SNAPSHOT"; }
    @Override public String systemSetting( String name ) { return "documentation-url".equals( name ) ? "docs/" : ""; }
    String csrfEnforce = "";
    @Override public String systemProperty( String name ) { return "csrf-enforce".equals( name ) ? csrfEnforce : ""; }
  }

  private static JsonNode body( ConsoleBootstrapResource.Sources sources ) throws Exception {
    Response response = new ConsoleBootstrapResource( sources ).getBootstrap();
    assertEquals( 200, response.getStatus() );
    return JSON.readTree( (String) response.getEntity() );
  }

  /**
   * The contract: these top-level fields, in this order. Removing a field or changing what one means needs a new
   * CONTRACT_VERSION; a new field (engines, CWBA-1032) doesn't, since the console ignores fields it doesn't know.
   */
  /** CWBA-1131: the hidden block as PluginAccess has it, also served alone. */
  @Test
  public void theHiddenBlockIsInTheBootstrapAndServedAlone() throws Exception {
    Stub stub = new Stub();
    stub.hidden = () -> java.util.Map.of( "menus", List.of( java.util.Map.of( "id", "admin.perspective.overlay.x",
      "reason", "permission" ) ), "newItems", List.of(), "adminTabs", List.of(), "contentTypes", java.util.Map.of() );
    JsonNode body = body( stub );
    assertEquals( "admin.perspective.overlay.x", body.get( "hidden" ).get( "menus" ).get( 0 ).get( "id" ).asText() );
    jakarta.ws.rs.core.Response r = new ConsoleBootstrapResource( stub ).getHidden();
    JsonNode alone = new com.fasterxml.jackson.databind.ObjectMapper().readTree( (String) r.getEntity() );
    assertEquals( "permission", alone.get( "menus" ).get( 0 ).get( "reason" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
  }

  /** When the hidden items can't be read the console hides nothing; the server still refuses. */
  @Test
  public void aHiddenBlockThatCantBeReadHidesNothing() throws Exception {
    Stub stub = new Stub();
    stub.hidden = () -> {
      throw new IllegalStateException( "no access rules" );
    };
    JsonNode hidden = body( stub ).get( "hidden" );
    assertEquals( 0, hidden.get( "menus" ).size() );
    assertEquals( 0, hidden.get( "newItems" ).size() );
    assertEquals( 0, hidden.get( "adminTabs" ).size() );
    assertEquals( 0, hidden.get( "contentTypes" ).size() );
  }

  @Test
  public void contractFields() throws Exception {
    JsonNode body = body( new Stub() );
    List<String> fields = new ArrayList<>();
    for ( Iterator<String> it = body.fieldNames(); it.hasNext(); ) {
      fields.add( it.next() );
    }
    assertEquals( List.of( "contract", "user", "permissions", "authentication", "locale", "productVersion",
      "executableTypes", "perspectives", "engines", "hidden", "overlays", "userSettings", "system", "brand" ), fields );
    assertEquals( ConsoleBootstrapResource.CONTRACT_VERSION, body.get( "contract" ).asInt() );
    List<String> flags = new ArrayList<>();
    body.get( "permissions" ).fieldNames().forEachRemaining( flags::add );
    assertEquals( List.of( "canRead", "canCreate", "canEdit", "canPublish", "canAdminister", "canSchedule",
      "canExecuteSchedules", "hasDataAccess", "canManagePlugins", "canManageBranding" ), flags );
  }

  /** CWBA-1032: every engine is listed, installed or not, with its file types; a designer needs its runtime. */
  @Test
  public void enginesSayWhatIsInstalled() throws Exception {
    Stub stub = new Stub();
    stub.plugins = List.of( "reporting", "studio-reporting", "studio-pipelines", "data-access" );
    JsonNode engines = body( stub ).get( "engines" );
    assertEquals( 3, engines.size() );
    assertEquals( "reporting", engines.at( "/0/id" ).asText() );
    assertTrue( engines.at( "/0/runtime" ).asBoolean() );
    assertTrue( engines.at( "/0/designer" ).asBoolean() );
    assertEquals( "prpt", engines.at( "/0/fileTypes/0" ).asText() );
    assertEquals( "pipelines", engines.at( "/1/id" ).asText() );
    assertFalse( engines.at( "/1/runtime" ).asBoolean() );
    // studio-pipelines alone: no designer without the runtime
    assertFalse( engines.at( "/1/designer" ).asBoolean() );
    assertEquals( "analysis", engines.at( "/2/id" ).asText() );
    assertFalse( engines.at( "/2/runtime" ).asBoolean() );
  }

  /** CWBA-1032: a plugin manager that fails gives every engine as missing, never a failed bootstrap. */
  @Test
  public void enginesWhenPluginsCantBeRead() throws Exception {
    Stub stub = new Stub() {
      @Override public List<String> registeredPlugins() { throw new IllegalStateException( "no plugin manager" ); }
    };
    JsonNode engines = body( stub ).get( "engines" );
    assertEquals( 3, engines.size() );
    for ( JsonNode e : engines ) {
      assertFalse( e.get( "runtime" ).asBoolean() );
    }
  }

  @Test
  public void neverCached() throws Exception {
    Response response = new ConsoleBootstrapResource( new Stub() ).getBootstrap();
    String cacheControl = response.getHeaderString( "Cache-Control" );
    assertTrue( cacheControl, cacheControl.contains( "no-store" ) );
    assertTrue( cacheControl, cacheControl.contains( "private" ) );
  }

  /** CWBA-1231: Manage Plugins is told apart from Administer Security, so Administration can say which one is missing. */
  @Test
  public void managePluginsIsItsOwnPermission() throws Exception {
    Stub stub = new Stub();
    stub.allowed = Set.of( ConsoleBootstrapResource.ADMINISTER_SECURITY );
    JsonNode admin = body( stub );
    assertTrue( admin.at( "/permissions/canAdminister" ).asBoolean() );
    assertFalse( admin.at( "/permissions/canManagePlugins" ).asBoolean() );
    stub.allowed = Set.of( ConsoleBootstrapResource.ADMINISTER_SECURITY, ConsoleBootstrapResource.MANAGE_PLUGINS );
    assertTrue( body( stub ).at( "/permissions/canManagePlugins" ).asBoolean() );
  }

  /** CWBA-1482: Manage Branding is its own permission too: neither Administer Security nor Manage Plugins gives it. */
  @Test
  public void manageBrandingIsItsOwnPermission() throws Exception {
    Stub stub = new Stub();
    stub.allowed = Set.of( ConsoleBootstrapResource.ADMINISTER_SECURITY, ConsoleBootstrapResource.MANAGE_PLUGINS );
    assertFalse( body( stub ).at( "/permissions/canManageBranding" ).asBoolean() );
    stub.allowed = Set.of( ConsoleBootstrapResource.MANAGE_BRANDING );
    JsonNode brander = body( stub );
    assertTrue( brander.at( "/permissions/canManageBranding" ).asBoolean() );
    assertFalse( brander.at( "/permissions/canAdminister" ).asBoolean() );
    assertFalse( brander.at( "/permissions/canManagePlugins" ).asBoolean() );
    assertEquals( "org.pentaho.helix.branding.manage", ConsoleBootstrapResource.MANAGE_BRANDING );
  }

  /** CWBA-1483: the brand block, in the session's language; the problem flag only for Manage Branding. */
  @Test
  public void theBrandBlockComesFromTheBrandService() throws Exception {
    Stub stub = new Stub();
    stub.brand = ( language, manage ) -> {
      java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
      m.put( "name", "Acme" );
      m.put( "language", language );
      m.put( "problem", manage ? "INVALID" : null );
      return m;
    };
    JsonNode user = body( stub );
    assertEquals( "Acme", user.at( "/brand/name" ).asText() );
    assertTrue( user.at( "/brand/problem" ).isNull() );
    assertEquals( "/pentaho", stub.brandContextPath );
    stub.allowed = Set.of( ConsoleBootstrapResource.MANAGE_BRANDING );
    assertEquals( "INVALID", body( stub ).at( "/brand/problem" ).asText() );
  }

  /** CWBA-1498: the brand block's navigation is worked out for the user's roles, the ones the bootstrap reports. */
  @Test
  public void theBrandBlockGetsTheUsersRoles() throws Exception {
    Stub stub = new Stub();
    body( stub );
    assertEquals( List.of( "Authenticated", "Power User" ), stub.brandRoles );
  }

  /** A brand that can't be read doesn't break the bootstrap: null, and the console keeps Helix's own look. */
  @Test
  public void aBrokenBrandServiceGivesNull() throws Exception {
    Stub stub = new Stub();
    stub.brand = ( language, manage ) -> {
      throw new IllegalStateException( "no brand folder" );
    };
    assertTrue( body( stub ).get( "brand" ).isNull() );
    assertTrue( body( new Stub() ).get( "brand" ).isNull() );
  }

  @Test
  public void userAndPermissionsComeFromTheSession() throws Exception {
    JsonNode body = body( new Stub() );
    assertEquals( "suzy", body.at( "/user/name" ).asText() );
    assertEquals( "/home/suzy", body.at( "/user/home" ).asText() );
    assertEquals( "Power User", body.at( "/user/roles/1" ).asText() );
    assertTrue( body.at( "/permissions/canRead" ).asBoolean() );
    assertTrue( body.at( "/permissions/canCreate" ).asBoolean() );
    assertTrue( body.at( "/permissions/canEdit" ).asBoolean() );
    assertFalse( body.at( "/permissions/canAdminister" ).asBoolean() );
    assertFalse( body.at( "/permissions/canSchedule" ).asBoolean() );
    assertFalse( body.at( "/permissions/hasDataAccess" ).asBoolean() );
    assertFalse( body.at( "/permissions/canManagePlugins" ).asBoolean() );
    assertFalse( body.at( "/permissions/canManageBranding" ).asBoolean() );
    assertEquals( "en_US", body.get( "locale" ).asText() );
    assertEquals( "11.1.0.0-SNAPSHOT", body.get( "productVersion" ).asText() );
    assertEquals( "docs/", body.at( "/system/documentation-url" ).asText() );
    // CWBA-746: on unless system.properties says false
    assertEquals( "true", body.at( "/system/csrf-enforce" ).asText() );
  }

  @Test
  public void administratorGetsEveryFlag() throws Exception {
    Stub admin = new Stub();
    admin.allowed = Set.of( ConsoleBootstrapResource.READ, ConsoleBootstrapResource.CREATE,
      ConsoleBootstrapResource.PUBLISH, ConsoleBootstrapResource.ADMINISTER_SECURITY,
      ConsoleBootstrapResource.SCHEDULE, ConsoleBootstrapResource.EXECUTE_SCHEDULES,
      ConsoleBootstrapResource.MANAGE_DATA_SOURCES, ConsoleBootstrapResource.MANAGE_PLUGINS,
      ConsoleBootstrapResource.MANAGE_BRANDING );
    JsonNode permissions = body( admin ).get( "permissions" );
    permissions.fields().forEachRemaining( e -> assertTrue( e.getKey(), e.getValue().asBoolean() ) );
  }

  @Test
  public void passwordChangeOnlyForRepositoryUsers() throws Exception {
    Stub stub = new Stub();
    assertTrue( body( stub ).at( "/authentication/canChangePassword" ).asBoolean() );
    stub.provider = "super";
    assertTrue( body( stub ).at( "/authentication/canChangePassword" ).asBoolean() );
    stub.provider = "ldap";
    JsonNode ldap = body( stub );
    assertEquals( "ldap", ldap.at( "/authentication/provider" ).asText() );
    assertFalse( ldap.at( "/authentication/canChangePassword" ).asBoolean() );
  }

  @Test
  public void executableTypesCarryOperationsAndFlags() throws Exception {
    IPluginOperation run = op( "RUN", null );
    IPluginOperation edit = op( "EDIT", "edit" );
    IPluginOperation schedule = op( "SCHEDULE_NEW", null );
    IContentInfo prpt = mock( IContentInfo.class );
    when( prpt.getExtension() ).thenReturn( "prpt" );
    when( prpt.getTitle() ).thenReturn( "Report" );
    when( prpt.getIconUrl() ).thenReturn( "content/reporting/images/prpt.png" );
    when( prpt.getOperations() ).thenReturn( List.of( run, edit, schedule ) );
    IContentInfo url = mock( IContentInfo.class );
    when( url.getExtension() ).thenReturn( "url" );
    when( url.getOperations() ).thenReturn( null );
    Stub stub = new Stub();
    stub.types = new ArrayList<>( java.util.Arrays.asList( prpt, null, url ) );

    JsonNode types = body( stub ).get( "executableTypes" );
    assertEquals( 2, types.size() );
    assertEquals( "prpt", types.at( "/0/extension" ).asText() );
    assertTrue( types.at( "/0/canSchedule" ).asBoolean() );
    assertTrue( types.at( "/0/canEdit" ).asBoolean() );
    assertEquals( "edit", types.at( "/0/operations/1/perspective" ).asText() );
    assertFalse( types.at( "/1/canSchedule" ).asBoolean() );
    assertEquals( 0, types.at( "/1/operations" ).size() );
  }

  @Test
  public void perspectivesAndOverlaysAreListed() throws Exception {
    IPluginPerspective p = mock( IPluginPerspective.class );
    when( p.getId() ).thenReturn( "test.perspective" );
    when( p.getTitle() ).thenReturn( "Test" );
    when( p.getContentUrl() ).thenReturn( "api/repos/test/content" );
    when( p.getLayoutPriority() ).thenReturn( 500 );
    XulOverlay o = mock( XulOverlay.class );
    when( o.getId() ).thenReturn( "startup.newMenu" );
    when( o.getSource() ).thenReturn( "<overlay/>" );
    when( o.getPriority() ).thenReturn( 1 );
    Stub stub = new Stub();
    stub.perspectives = List.of( p );
    stub.overlays = List.of( o );

    JsonNode body = body( stub );
    assertEquals( "test.perspective", body.at( "/perspectives/0/id" ).asText() );
    assertEquals( 500, body.at( "/perspectives/0/layoutPriority" ).asInt() );
    assertEquals( "startup.newMenu", body.at( "/overlays/0/id" ).asText() );
    assertEquals( "<overlay/>", body.at( "/overlays/0/source" ).asText() );
  }

  @Test
  public void favoritesAndRecentsAreLeftToTheirOwnEndpoints() throws Exception {
    Stub stub = new Stub();
    stub.settings = List.of( setting( "MANTLE_SHOW_HIDDEN_FILES", "true" ), setting( "favorites", "[big]" ),
      setting( "recent", "[big]" ), setting( "helix.theme", "dark" ) );
    @SuppressWarnings( "unchecked" )
    Map<String, String> settings = JSON.convertValue( body( stub ).get( "userSettings" ), Map.class );
    assertEquals( Map.of( "MANTLE_SHOW_HIDDEN_FILES", "true", "helix.theme", "dark" ), settings );
  }

  @Test
  public void aFailingSourceEmptiesOnlyItsSectionAndPermissionsFailClosed() throws Exception {
    Stub broken = new Stub() {
      @Override public boolean isAllowed( String action ) { throw new IllegalStateException( "policy down" ); }
      @Override public List<IContentInfo> contentTypes() { throw new IllegalStateException( "plugin broken" ); }
      @Override public String securityProvider() { throw new IllegalStateException( "no config" ); }
    };
    JsonNode body = body( broken );
    assertEquals( "suzy", body.at( "/user/name" ).asText() );
    body.get( "permissions" ).fields().forEachRemaining( e -> assertFalse( e.getKey(), e.getValue().asBoolean() ) );
    assertEquals( 0, body.get( "executableTypes" ).size() );
    assertFalse( body.at( "/authentication/canChangePassword" ).asBoolean() );
  }

  @Test
  public void noSessionNameMeansNoHomeFolder() throws Exception {
    Stub stub = new Stub();
    stub.name = null;
    JsonNode body = body( stub );
    assertEquals( "", body.at( "/user/name" ).asText() );
    assertEquals( "/public", body.at( "/user/home" ).asText() );
  }

  private static IPluginOperation op( String id, String perspective ) {
    IPluginOperation op = mock( IPluginOperation.class );
    when( op.getId() ).thenReturn( id );
    when( op.getPerspective() ).thenReturn( perspective );
    return op;
  }

  private static IUserSetting setting( String name, String value ) {
    IUserSetting s = mock( IUserSetting.class );
    when( s.getSettingName() ).thenReturn( name );
    when( s.getSettingValue() ).thenReturn( value );
    return s;
  }

  @Test
  public void csrfEnforceFollowsSystemProperties() throws Exception {
    Stub off = new Stub();
    off.csrfEnforce = " FALSE ";
    assertEquals( "false", body( off ).at( "/system/csrf-enforce" ).asText() );
    Stub on = new Stub();
    on.csrfEnforce = "true";
    assertEquals( "true", body( on ).at( "/system/csrf-enforce" ).asText() );
  }
}
