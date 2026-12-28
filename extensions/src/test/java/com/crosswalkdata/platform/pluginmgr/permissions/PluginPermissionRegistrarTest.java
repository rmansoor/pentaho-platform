/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IAuthorizationAction;
import org.pentaho.platform.api.engine.IPentahoObjectReference;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference;
import org.pentaho.platform.engine.core.system.objfac.spring.Const;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import static com.crosswalkdata.platform.pluginmgr.permissions.TestSystem.manifest;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** CWBA-1114: the plugins' permissions become authorization actions, and only theirs. */
public class PluginPermissionRegistrarTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  TestSystem sys;
  List<String> loaded = new ArrayList<>();
  IPentahoObjectRegistration serverAction;

  @Before
  public void setUp() throws Exception {
    sys = new TestSystem( tmp.newFolder( "system" ).toPath() );
    IAuthorizationAction own = () -> "org.pentaho.security.administerSecurity";
    serverAction = PentahoSystem.registerReference(
      new SingletonPentahoObjectReference.Builder<IAuthorizationAction>( IAuthorizationAction.class ).object( own ).build() );
  }

  @After
  public void tearDown() {
    serverAction.remove();
  }

  static List<String> names( List<? extends IAuthorizationAction> actions ) {
    return actions.stream().map( IAuthorizationAction::getName ).sorted().collect( Collectors.toList() );
  }

  static List<PluginPermissionAction> registered() {
    return PentahoSystem.getAll( IAuthorizationAction.class ).stream()
      .filter( PluginPermissionAction.class::isInstance ).map( PluginPermissionAction.class::cast ).toList();
  }

  @Test
  public void publishesTheLoadedPluginsPermissionsTaggedWithThePluginAndTakesThemBackWhenTheyGo() throws Exception {
    String labels = "{\"id\":\"pipes.use\",\"name\":\"Use pipelines\",\"description\":\"Run pipelines.\","
      + "\"labels\":{\"de\":\"Pipelines verwenden\"},\"descriptions\":{\"de\":\"Pipelines ausführen.\"}}";
    sys.installed( "pipes", manifest( "pipes", null, labels ) )
      // a plugin installed by hand declaring a server permission: ignored
      .installed( "sneaky", manifest( "sneaky", null, TestSystem.permission( "org.pentaho.security.administerSecurity" ) ) );
    loaded.addAll( List.of( "pipes", "sneaky" ) );
    PluginPermissionRegistrar r = new PluginPermissionRegistrar( null, () -> sys.system, () -> loaded );
    r.onAfterPluginsLoaded();
    try {
      assertEquals( List.of( "pipes.use" ), names( r.published() ) );
      assertEquals( List.of( "pipes.use" ), names( registered() ) );
      PluginPermissionAction a = registered().get( 0 );
      assertEquals( "Use pipelines", a.getLocalizedDisplayName( "en" ) );
      assertEquals( "Pipelines verwenden", a.getLocalizedDisplayName( "de-DE" ) );
      assertEquals( "Pipelines ausführen.", a.getLocalizedDescription( "de" ) );
      assertEquals( "Use pipelines", a.getLocalizedDisplayName( Locale.JAPANESE.toLanguageTag() ) );
      assertEquals( "Plugin pipes", a.getPluginName() );
      IPentahoObjectReference<IAuthorizationAction> ref = PentahoSystem.getObjectReferences( IAuthorizationAction.class,
        null ).stream().filter( x -> x.getObject() instanceof PluginPermissionAction ).findFirst().orElseThrow();
      assertEquals( "pipes", ref.getAttributes().get( Const.PUBLISHER_PLUGIN_ID_ATTRIBUTE ) );

      // the next load: pipes didn't load (removed, turned off or refused)
      loaded.clear();
      r.onAfterPluginsLoaded();
      assertEquals( List.of(), names( r.published() ) );
      assertTrue( registered().isEmpty() );
    } finally {
      r.publish( java.util.Map.of() );
    }
  }
}
