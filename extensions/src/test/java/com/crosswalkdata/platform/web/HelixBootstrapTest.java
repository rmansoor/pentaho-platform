/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;
import org.pentaho.platform.api.engine.perspective.pojo.IPluginPerspective;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** CWBA-1373: the bootstrap has the shape of the console's contract 1 (helix-console/src/api/bootstrap.ts). */
public class HelixBootstrapTest {

  private static JsonNode build( Set<String> allowed, List<IPluginPerspective> perspectives, Map<String, String> settings )
    throws Exception {
    Map<String, Object> body = HelixBootstrap.build( "suzy", "/home/suzy", List.of( "Authenticated", "Business Analyst" ),
      allowed::contains, "en-US", "10.1.0.0", perspectives, settings::get, HelixBootstrap.features( List.of( "data-access" ) ) );
    ObjectMapper json = new ObjectMapper();
    return json.readTree( json.writeValueAsString( body ) );
  }

  @Test
  public void carriesEveryFieldTheConsoleRequires() throws Exception {
    JsonNode b = build( Set.of(), List.of(), Map.of() );
    assertEquals( 1, b.get( "contract" ).asInt() );
    assertEquals( "suzy", b.get( "user" ).get( "name" ).asText() );
    assertEquals( "/home/suzy", b.get( "user" ).get( "home" ).asText() );
    assertEquals( 2, b.get( "user" ).get( "roles" ).size() );
    assertTrue( b.get( "authentication" ).get( "canChangePassword" ).isBoolean() );
    assertTrue( b.get( "authentication" ).get( "provider" ).isTextual() );
    assertEquals( "en-US", b.get( "locale" ).asText() );
    assertEquals( "10.1.0.0", b.get( "productVersion" ).asText() );
    assertTrue( b.get( "executableTypes" ).isArray() );
    assertTrue( b.get( "perspectives" ).isArray() );
    assertTrue( b.get( "userSettings" ).isObject() );
    // optional for the console: left out, so nothing is hidden and every engine counts as installed
    assertFalse( b.has( "engines" ) );
    assertFalse( b.has( "hidden" ) );
  }

  @Test
  public void everyPermissionIsABooleanDecidedByItsAction() throws Exception {
    JsonNode b = build( Set.of( "org.pentaho.repository.read", "org.pentaho.scheduler.manage" ), List.of(), Map.of() );
    JsonNode p = b.get( "permissions" );
    for ( String key : List.of( "canRead", "canCreate", "canEdit", "canPublish", "canAdminister", "canSchedule",
      "canExecuteSchedules", "hasDataAccess" ) ) {
      assertTrue( key, p.get( key ).isBoolean() );
    }
    assertTrue( p.get( "canRead" ).asBoolean() );
    assertTrue( p.get( "canSchedule" ).asBoolean() );
    assertFalse( p.get( "canAdminister" ).asBoolean() );
    assertFalse( p.get( "canCreate" ).asBoolean() );
    assertFalse( "not sent: nothing on helix-10.1 checks it", p.has( "canManagePlugins" ) );
    assertTrue( "no edit-permission set: editing is allowed", p.get( "canEdit" ).asBoolean() );
  }

  @Test
  public void canEditFollowsTheEditPermissionSetting() throws Exception {
    assertFalse( build( Set.of(), List.of(), Map.of( "edit-permission", "org.example.edit" ) )
      .get( "permissions" ).get( "canEdit" ).asBoolean() );
    assertTrue( build( Set.of( "org.example.edit" ), List.of(), Map.of( "edit-permission", "org.example.edit" ) )
      .get( "permissions" ).get( "canEdit" ).asBoolean() );
  }

  @Test
  public void perspectivesAndSettingsAreCopied() throws Exception {
    IPluginPerspective one = mock( IPluginPerspective.class );
    when( one.getId() ).thenReturn( "p1" );
    when( one.getTitle() ).thenReturn( "Page" );
    when( one.getContentUrl() ).thenReturn( "content/p1/index.html" );
    when( one.getLayoutPriority() ).thenReturn( 7 );
    JsonNode b = build( Set.of(), List.of( one ), Map.of( "documentation-url", "https://docs.example/x" ) );
    assertEquals( "p1", b.get( "perspectives" ).get( 0 ).get( "id" ).asText() );
    assertEquals( 7, b.get( "perspectives" ).get( 0 ).get( "layoutPriority" ).asInt() );
    assertEquals( "https://docs.example/x", b.get( "system" ).get( "documentation-url" ).asText() );
    assertFalse( b.get( "system" ).has( "startup-perspective" ) );
  }

  @Test
  public void featuresListWhatTheServerServes() throws Exception {
    assertEquals( 0, build( Set.of(), List.of(), Map.of() ).get( "features" ).size() );
    assertEquals( List.of( "sso" ), HelixBootstrap.features( List.of( "data-access", "helix-sso" ) ) );
    assertEquals( List.of(), HelixBootstrap.features( null ) );
  }

  /** CWBA-1131: the hidden block as the plugins' permissions give it. */
  @Test
  public void theHiddenBlockIsPassedOn() {
    Map<String, Object> given = Map.of( "menus", List.of( Map.of( "id", "admin.perspective.overlay.x", "reason", "permission" ) ),
      "newItems", List.of(), "adminTabs", List.of(), "contentTypes", Map.of() );
    assertEquals( given, HelixBootstrap.hidden( () -> given ) );
  }

  /** When the hidden items can't be read, or there are none, the console hides nothing; the server still refuses. */
  @Test
  public void aHiddenBlockThatCantBeReadHidesNothing() throws Exception {
    Map<String, Object> none = Map.of( "menus", List.of(), "newItems", List.of(), "adminTabs", List.of(),
      "contentTypes", Map.of() );
    assertEquals( none, HelixBootstrap.hidden( () -> {
      throw new IllegalStateException( "no access rules" );
    } ) );
    assertEquals( none, HelixBootstrap.hidden( Map::of ) );
    assertEquals( none, HelixBootstrap.hidden( () -> null ) );
    assertEquals( List.of( "menus", "newItems", "adminTabs", "contentTypes" ),
      List.copyOf( HelixBootstrap.hidden( Map::of ).keySet() ) );
  }
}
