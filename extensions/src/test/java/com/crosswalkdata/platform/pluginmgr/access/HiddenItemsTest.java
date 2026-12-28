/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.Test;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.platform.engine.core.system.Engines;

/** CWBA-1131: the console's hidden block comes only from what the manifests declare, and from plugins that are out. */
public class HiddenItemsTest {

  /** A test plugin: a menu entry and an admin tab for admins of it, its API, and its .k1131 files. */
  static Manifest demo() throws Exception {
    return read( "{\"manifestVersion\":1,\"id\":\"k1131-demo\",\"name\":\"Demo\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},"
      + "\"provides\":{"
      + "\"menus\":[{\"id\":\"admin.perspective.overlay.k1131-demo\",\"guards\":{\"view\":\"demo.admin\"}}],"
      + "\"adminTabs\":[{\"id\":\"demo\",\"guards\":{\"view\":\"demo.admin\"}}],"
      + "\"contentTypes\":[{\"id\":\"k1131\",\"guards\":{\"view\":\"demo.use\",\"run\":\"demo.run\",\"edit\":\"demo.design\"}}],"
      + "\"restPaths\":[{\"path\":\"/plugin/k1131-demo/api\",\"guards\":{\"view\":\"demo.use\",\"edit\":\"demo.design\"}}]},"
      + "\"permissions\":["
      + "{\"id\":\"demo.admin\",\"name\":\"Administer the demo\",\"defaultRoles\":[],\"labels\":{\"de\":\"Demo verwalten\"}},"
      + "{\"id\":\"demo.use\",\"name\":\"Use the demo\",\"defaultRoles\":[]},"
      + "{\"id\":\"demo.run\",\"name\":\"Run the demo\",\"defaultRoles\":[]},"
      + "{\"id\":\"demo.design\",\"name\":\"Design for the demo\",\"defaultRoles\":[]}]}" );
  }

  /** A plugin that declares no guards: nothing of it is ever hidden. */
  static Manifest open() throws Exception {
    return read( "{\"manifestVersion\":1,\"id\":\"k1131-open\",\"name\":\"Open\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},"
      + "\"provides\":{\"contentTypes\":[\"k1131o\"],\"restPaths\":[\"/plugin/k1131-open/api\"]}}" );
  }

  static Manifest read( String json ) throws Exception {
    return ManifestReader.read( new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }

  private static final List<Engines.State> ALL_ENGINES = Engines.states( List.of( "reporting", "studio-reporting",
    "pdi-platform-plugin", "studio-pipelines", "analytics-studio" ) );

  private static Map<String, Object> hidden( List<Engines.State> engines, Set<String> held, Locale locale )
    throws Exception {
    List<Manifest> loaded = List.of( demo(), open() );
    PluginAccess access = new PluginAccess( () -> loaded, List::of, () -> engines, new PluginRoutes( PluginAccess.NO_LOOKUP ) );
    return access.hidden( held::contains, locale );
  }

  @SuppressWarnings( "unchecked" )
  private static List<Map<String, Object>> list( Map<String, Object> h, String key ) {
    return (List<Map<String, Object>>) h.get( key );
  }

  @SuppressWarnings( "unchecked" )
  private static Map<String, Map<String, Object>> types( Map<String, Object> h ) {
    return (Map<String, Map<String, Object>>) h.get( "contentTypes" );
  }

  @Test
  public void aUserWithoutTheDemosPermissionsHasAllOfItHidden() throws Exception {
    Map<String, Object> h = hidden( ALL_ENGINES, Set.of(), Locale.GERMAN );

    assertEquals( "admin.perspective.overlay.k1131-demo", list( h, "menus" ).get( 0 ).get( "id" ) );
    assertEquals( "permission", list( h, "menus" ).get( 0 ).get( "reason" ) );
    assertEquals( "Demo verwalten", list( h, "menus" ).get( 0 ).get( "label" ) );
    assertEquals( "demo", list( h, "adminTabs" ).get( 0 ).get( "id" ) );
    assertEquals( "k1131-demo", list( h, "newItems" ).get( 0 ).get( "id" ) );
    Map<String, Object> t = types( h ).get( "k1131" );
    assertEquals( Boolean.FALSE, t.get( "view" ) );
    assertEquals( Boolean.FALSE, t.get( "run" ) );
    assertEquals( Boolean.FALSE, t.get( "edit" ) );
    assertEquals( "k1131-demo", t.get( "plugin" ) );
  }

  @Test
  public void eachActionIsShownAsTheUserHoldsIt() throws Exception {
    Map<String, Object> h = hidden( ALL_ENGINES, Set.of( "demo.use", "demo.run" ), Locale.ENGLISH );

    Map<String, Object> t = types( h ).get( "k1131" );
    assertEquals( Boolean.TRUE, t.get( "view" ) );
    assertEquals( Boolean.TRUE, t.get( "run" ) );
    assertEquals( Boolean.FALSE, t.get( "edit" ) );
    assertEquals( "Design for the demo", t.get( "label" ) );
    // New items change things through the plugin's API, which needs Design
    assertEquals( "demo.design", list( h, "newItems" ).get( 0 ).get( "permission" ) );
    // the menu and tab need Administer the demo
    assertEquals( 1, list( h, "menus" ).size() );
  }

  @Test
  public void aUserWithEverythingHasNothingHidden() throws Exception {
    Map<String, Object> h = hidden( ALL_ENGINES, Set.of( "demo.admin", "demo.use", "demo.run", "demo.design" ),
      Locale.ENGLISH );
    assertTrue( list( h, "menus" ).isEmpty() );
    assertTrue( list( h, "adminTabs" ).isEmpty() );
    assertTrue( list( h, "newItems" ).isEmpty() );
    assertTrue( types( h ).isEmpty() );
  }

  @Test
  public void aPluginThatDeclaresNoGuardsHasNothingHidden() throws Exception {
    Map<String, Object> h = hidden( ALL_ENGINES, Set.of(), Locale.ENGLISH );
    assertFalse( types( h ).containsKey( "k1131o" ) );
    assertTrue( list( h, "newItems" ).stream().noneMatch( e -> "k1131-open".equals( e.get( "id" ) ) ) );
  }

  @Test
  public void theTypesOfAnEngineThatIsNotInstalledAreHiddenAsNotInstalled() throws Exception {
    List<Engines.State> noReporting = Engines.states( List.of( "pdi-platform-plugin", "studio-pipelines",
      "analytics-studio" ) );
    Map<String, Object> user = hidden( noReporting, Set.of(), Locale.ENGLISH );
    Map<String, Object> prpt = types( user ).get( "prpt" );
    assertEquals( "not-installed", prpt.get( "reason" ) );
    assertEquals( Boolean.FALSE, prpt.get( "view" ) );
    assertEquals( Boolean.FALSE, prpt.get( "run" ) );
    assertTrue( list( user, "newItems" ).stream().anyMatch( e -> "not-installed".equals( e.get( "reason" ) ) ) );

    // an administrator still sees the files, to move or clean them up, but can't run or change them
    Map<String, Object> admin = hidden( noReporting, Set.of( PluginAccess.ADMINISTRATOR ), Locale.ENGLISH );
    assertEquals( Boolean.TRUE, types( admin ).get( "prpt" ).get( "view" ) );
    assertEquals( Boolean.FALSE, types( admin ).get( "prpt" ).get( "run" ) );
  }
}
