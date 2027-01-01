/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.manifest.Manifest;

import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.crosswalkdata.platform.pluginmgr.permissions.TestSystem.manifest;
import static com.crosswalkdata.platform.pluginmgr.permissions.TestSystem.kept;
import static com.crosswalkdata.platform.pluginmgr.permissions.TestSystem.permission;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-1114: first-install and upgrade seeding, remove with data, and a renamed plugin. */
public class PermissionSeederTest {

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-27T10:00:00Z" ), ZoneOffset.UTC );
  static final String READ = "org.pentaho.repository.read";
  static final String SCHEDULE = "org.pentaho.scheduler.execute";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  TestSystem sys;
  FakeBindings bindings;

  /** Role bindings in memory; counts the writes. */
  static final class FakeBindings implements PermissionSeeder.Bindings {
    final Map<String, List<String>> bound = new LinkedHashMap<>();
    final Set<String> immutable = Set.of( "Administrator" );
    int writes;

    FakeBindings role( String name, String... permissions ) {
      bound.put( name, new ArrayList<>( List.of( permissions ) ) );
      return this;
    }

    @Override
    public Set<String> roles() {
      return bound.keySet();
    }

    @Override
    public Set<String> immutable() {
      return immutable;
    }

    @Override
    public Map<String, List<String>> bound() {
      Map<String, List<String>> copy = new LinkedHashMap<>();
      bound.forEach( ( k, v ) -> copy.put( k, List.copyOf( v ) ) );
      return copy;
    }

    @Override
    public void set( String role, List<String> permissions ) {
      bound.put( role, new ArrayList<>( permissions ) );
      writes++;
    }
  }

  @Before
  public void setUp() throws Exception {
    sys = new TestSystem( tmp.newFolder( "system" ).toPath() );
    bindings = new FakeBindings().role( "Administrator" ).role( "Data Engineer" ).role( "Analyst", READ )
      .role( "Scheduler", SCHEDULE ).role( "Nobody" );
  }

  /** Runs the seeder as a start does: the plugins in {@code loaded} loaded and published their permissions. */
  PermissionSeeder.Result start( String... loaded ) throws Exception {
    var running = List.of( loaded );
    List<PluginPermissionAction> published = PluginPermissions.active( sys.system, running ).values().stream()
      .map( d -> new PluginPermissionAction( d.pluginId(), d.pluginName(), d.permission() ) ).toList();
    List<Manifest> present = PluginPermissions.loaded( sys.system, running );
    return PermissionSeeder.run( sys.system, published, present, bindings, CLOCK );
  }

  /** A server that already kept permissions.json: the plugins seen before are listed. */
  void knownServer( String... plugins ) throws Exception {
    sys.record().seen( List.of( plugins ), "2026-12-01T00:00:00Z", Map.of() );
  }

  @Test
  public void aFirstInstallGivesThePermissionToItsDefaultRolesThatExist() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null,
      permission( "pipes.use", "Data Engineer", "Administrator", "Report Author" ) ) );
    PermissionSeeder.Result r = start( "pipes" );

    assertEquals( List.of( "pipes.use -> Data Engineer" ), r.given() );
    assertEquals( List.of( "pipes.use -> Report Author" ), r.skipped() );
    assertEquals( List.of( "pipes.use" ), bindings.bound.get( "Data Engineer" ) );
    assertEquals( List.of(), bindings.bound.get( "Administrator" ) );
    assertFalse( bindings.roles().contains( "Report Author" ) );
    PermissionRecord.Entry e = sys.record().permissions().get( "pipes.use" );
    assertEquals( "pipes", e.plugin() );
    assertEquals( PermissionRecord.FIRST_INSTALL, e.reason() );
    assertEquals( List.of( "Data Engineer" ), e.roles() );
    assertEquals( List.of( "Report Author" ), e.skipped() );
    assertTrue( sys.record().read().plugins().containsKey( "pipes" ) );
  }

  @Test
  public void aRecordedIdIsNeverSeededAgainSoARemovedBindingStaysRemoved() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    start( "pipes" );
    bindings.set( "Data Engineer", List.of() );
    int writes = bindings.writes;
    PermissionSeeder.Result again = start( "pipes" );
    assertEquals( List.of(), again.given() );
    assertEquals( writes, bindings.writes );
    assertEquals( List.of(), bindings.bound.get( "Data Engineer" ) );
  }

  @Test
  public void aStartThatStoppedAfterTheBindingGivesNothingTwice() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    // the binding was written, then the start stopped before the id was recorded
    bindings.set( "Data Engineer", List.of( "pipes.use" ) );
    start( "pipes" );
    assertEquals( List.of( "pipes.use" ), bindings.bound.get( "Data Engineer" ) );
    assertEquals( List.of( "Data Engineer" ), sys.record().permissions().get( "pipes.use" ).roles() );
  }

  @Test
  public void aNewPermissionOfAPluginAlreadyHereGoesToTheRolesThatCouldUseContent() throws Exception {
    knownServer( "pipes" );
    sys.installed( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ) ) );
    PermissionSeeder.Result r = start( "pipes" );

    // the roles that could use content, and the default role too (CWBA-1116): it may have no Read Content
    assertEquals( List.of( "pipes.use -> Analyst", "pipes.use -> Data Engineer", "pipes.use -> Scheduler" ), r.given() );
    assertEquals( List.of( READ, "pipes.use" ), bindings.bound.get( "Analyst" ) );
    assertEquals( List.of( "pipes.use" ), bindings.bound.get( "Data Engineer" ) );
    assertEquals( List.of(), bindings.bound.get( "Nobody" ) );
    assertEquals( PermissionRecord.UPGRADE_SEED, sys.record().permissions().get( "pipes.use" ).reason() );
  }

  @Test
  public void aBuiltInPluginTheRecordDoesntKnowSeedsTheRolesThatCouldUseContent() throws Exception {
    // CWBA-1115: Studio Pipelines ships in the server, without a manifest until it declared permissions, so the record
    // never saw it; a first-install seed would leave only its default roles (often missing) able to use it
    knownServer( "base" );
    sys.builtIn( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ) ) );
    PermissionSeeder.Result r = start( "pipes" );

    assertEquals( List.of( "pipes.use -> Analyst", "pipes.use -> Data Engineer", "pipes.use -> Scheduler" ), r.given() );
    assertEquals( List.of( "pipes.use" ), bindings.bound.get( "Data Engineer" ) );
    assertEquals( List.of(), bindings.bound.get( "Nobody" ) );
    assertEquals( PermissionRecord.UPGRADE_SEED, sys.record().permissions().get( "pipes.use" ).reason() );
    // and once only
    bindings.set( "Analyst", List.of( READ ) );
    assertEquals( List.of(), start( "pipes" ).given() );
    assertEquals( List.of( READ ), bindings.bound.get( "Analyst" ) );
  }

  // ---- CWBA-1116: only a permission with keepAccess goes to the roles that could use content ----

  @Test
  public void aBuiltInPluginsPermissionWithoutKeepAccessGoesToItsDefaultRolesOnly() throws Exception {
    // a plugin copied into system/ (no Plugin Manager record) with a query and an administration permission: neither
    // may become everyone's; each goes to its default roles, and the administration one (Administrator only) to nobody
    knownServer( "base" );
    bindings.role( "Business Analyst" );
    sys.builtIn( "dataservices", manifest( "dataservices", null, permission( "dataservices.query", "Business Analyst" ),
      permission( "dataservices.admin", "Administrator" ) ) );
    PermissionSeeder.Result r = start( "dataservices" );

    assertEquals( List.of( "dataservices.query -> Business Analyst" ), r.given() );
    assertEquals( List.of( "dataservices.query" ), bindings.bound.get( "Business Analyst" ) );
    assertEquals( List.of( READ ), bindings.bound.get( "Analyst" ) );
    assertEquals( List.of( SCHEDULE ), bindings.bound.get( "Scheduler" ) );
    assertEquals( List.of(), bindings.bound.get( "Administrator" ) );
    // the same default-role path as a first install, recorded as such (CWBA-1116)
    assertEquals( PermissionRecord.DEFAULT_ROLES, sys.record().permissions().get( "dataservices.admin" ).reason() );
    assertEquals( PermissionRecord.DEFAULT_ROLES, sys.record().permissions().get( "dataservices.query" ).reason() );
  }

  @Test
  public void aNewPermissionWithoutKeepAccessOfAPluginAlreadyHereGoesToItsDefaultRoles() throws Exception {
    knownServer( "pipes" );
    sys.installed( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ),
      permission( "pipes.admin", "Data Engineer" ) ) );
    PermissionSeeder.Result r = start( "pipes" );
    assertEquals( List.of( "pipes.admin -> Data Engineer", "pipes.use -> Analyst", "pipes.use -> Data Engineer",
      "pipes.use -> Scheduler" ), r.given().stream().sorted().toList() );
    assertEquals( PermissionRecord.DEFAULT_ROLES, sys.record().permissions().get( "pipes.admin" ).reason() );
    assertEquals( List.of( READ, "pipes.use" ), bindings.bound.get( "Analyst" ) );
  }

  @Test
  public void aKeepAccessUpgradeAlsoGivesADefaultRoleWithoutReadContent() throws Exception {
    // a stock Report Author holds no Read Content: without its default role it would lose reports on the upgrade
    knownServer( "base" );
    bindings.role( "Report Author" );
    sys.builtIn( "reporting", manifest( "reporting", null, kept( "reporting.use", "Report Author", "Missing Role" ) ) );
    PermissionSeeder.Result r = start( "reporting" );
    assertEquals( List.of( "reporting.use -> Analyst", "reporting.use -> Report Author", "reporting.use -> Scheduler" ),
      r.given() );
    assertEquals( List.of( "reporting.use -> Missing Role" ), r.skipped() );
    PermissionRecord.Entry e = sys.record().permissions().get( "reporting.use" );
    assertEquals( PermissionRecord.UPGRADE_SEED, e.reason() );
    assertEquals( List.of( "Analyst", "Report Author", "Scheduler" ), e.roles() );
  }

  @Test
  public void aKeepAccessPermissionWithoutDefaultRolesIsRecordedAsAnUpgradeSeed() throws Exception {
    knownServer( "pipes" );
    sys.installed( "pipes", manifest( "pipes", null, kept( "pipes.view" ) ) );
    assertEquals( List.of( "pipes.view -> Analyst", "pipes.view -> Scheduler" ), start( "pipes" ).given() );
    assertEquals( PermissionRecord.UPGRADE_SEED, sys.record().permissions().get( "pipes.view" ).reason() );
  }

  // ---- CWBA-1191: keepAccessFrom, e.g. the Tray page: kept by the holders of Administer Security only ----

  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  static String keptFromAdministerSecurity( String id ) {
    String p = kept( id );
    return p.substring( 0, p.length() - 1 ) + ",\"keepAccessFrom\":[\"" + ADMINISTER_SECURITY + "\"]}";
  }

  @Test
  public void onAnUpgradeARoleHoldingAdministerSecurityKeepsTheTrayButAuthenticatedDoesNot() throws Exception {
    knownServer( "base" );
    bindings.role( "Operations", ADMINISTER_SECURITY ).role( "Authenticated", READ );
    sys.builtIn( "tray", manifest( "tray", null, keptFromAdministerSecurity( "tray.admin" ) ) );
    PermissionSeeder.Result r = start( "tray" );

    assertEquals( List.of( "tray.admin -> Operations" ), r.given() );
    assertEquals( List.of( ADMINISTER_SECURITY, "tray.admin" ), bindings.bound.get( "Operations" ) );
    assertEquals( List.of( READ ), bindings.bound.get( "Authenticated" ) );
    assertEquals( List.of( READ ), bindings.bound.get( "Analyst" ) );
    assertEquals( List.of( SCHEDULE ), bindings.bound.get( "Scheduler" ) );
    PermissionRecord.Entry e = sys.record().permissions().get( "tray.admin" );
    assertEquals( PermissionRecord.UPGRADE_SEED, e.reason() );
    assertEquals( List.of( "Operations" ), e.roles() );
  }

  @Test
  public void aFreshInstallOfTheTrayGivesItToNobodyButAdministrators() throws Exception {
    knownServer( "base" );
    bindings.role( "Operations", ADMINISTER_SECURITY );
    sys.installed( "tray", manifest( "tray", null, keptFromAdministerSecurity( "tray.admin" ) ) );
    assertEquals( List.of(), start( "tray" ).given() );
    bindings.bound.forEach( ( role, held ) -> assertFalse( role, held.contains( "tray.admin" ) ) );
    assertEquals( PermissionRecord.ADMINS_ONLY, sys.record().permissions().get( "tray.admin" ).reason() );
  }

  @Test
  public void theAuditLineNamesThePermissionTheRoleHeld() throws Exception {
    knownServer( "base" );
    bindings.role( "Operations", ADMINISTER_SECURITY );
    sys.builtIn( "tray", manifest( "tray", null, keptFromAdministerSecurity( "tray.admin" ) ) );
    com.crosswalkdata.platform.api.audit.IAuditLog log = org.mockito.Mockito.mock( com.crosswalkdata.platform.api.audit.IAuditLog.class );
    org.mockito.ArgumentCaptor<com.crosswalkdata.platform.api.audit.AuditEvent> events =
      org.mockito.ArgumentCaptor.forClass( com.crosswalkdata.platform.api.audit.AuditEvent.class );
    try ( org.mockito.MockedStatic<org.pentaho.platform.engine.core.system.PentahoSystem> system =
            org.mockito.Mockito.mockStatic( org.pentaho.platform.engine.core.system.PentahoSystem.class,
              org.mockito.Mockito.CALLS_REAL_METHODS ) ) {
      system.when( () -> org.pentaho.platform.engine.core.system.PentahoSystem.get(
        com.crosswalkdata.platform.api.audit.IAuditLog.class ) ).thenReturn( log );
      start( "tray" );
    }
    org.mockito.Mockito.verify( log, org.mockito.Mockito.atLeastOnce() ).record( events.capture() );
    List<String> audit = events.getAllValues().stream().map( e -> e.getTarget() + ": " + e.getDetail() ).toList();
    assertTrue( String.join( "\n", audit ), audit.stream().anyMatch( m -> m.contains( "tray.admin" )
      && m.contains( "Operations" ) && m.contains( "upgrade-seed: the role held " + ADMINISTER_SECURITY ) ) );
  }

  @Test
  public void aPluginManagerInstallWithKeepAccessStillGivesItsDefaultRoles() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ) ) );
    assertEquals( List.of( "pipes.use -> Data Engineer" ), start( "pipes" ).given() );
    assertEquals( List.of( READ ), bindings.bound.get( "Analyst" ) );
  }

  // ---- CWBA-1192: a permission without default roles is for administrators only, also on an upgrade ----

  @Test
  public void aPermissionWithoutDefaultRolesAddedToABuiltInPluginGoesToNoRole() throws Exception {
    // Studio Pipelines adds pipelines.code later, with no default role: the roles that could use content must not get it
    knownServer( "base" );
    sys.builtIn( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ) ) );
    start( "pipes" );
    sys.builtIn( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ), permission( "pipes.code" ) ) );
    PermissionSeeder.Result r = start( "pipes" );

    assertEquals( List.of(), r.given() );
    assertEquals( List.of(), r.skipped() );
    bindings.bound.forEach( ( role, held ) -> assertFalse( role, held.contains( "pipes.code" ) ) );
    PermissionRecord.Entry e = sys.record().permissions().get( "pipes.code" );
    assertEquals( PermissionRecord.ADMINS_ONLY, e.reason() );
    assertEquals( List.of(), e.roles() );
    // the plugin's other permission was seeded as before, and nothing is given at a later start either
    assertEquals( List.of( READ, "pipes.use" ), bindings.bound.get( "Analyst" ) );
    assertEquals( List.of(), start( "pipes" ).given() );
  }

  @Test
  public void aPermissionWithoutDefaultRolesOfAPluginAlreadyHereOrNewGoesToNoRole() throws Exception {
    knownServer( "known" );
    sys.installed( "known", manifest( "known", null, permission( "known.admin" ) ) );
    sys.installed( "fresh", manifest( "fresh", null, permission( "fresh.admin" ) ) );
    PermissionSeeder.Result r = start( "known", "fresh" );
    assertEquals( List.of(), r.given() );
    assertEquals( PermissionRecord.ADMINS_ONLY, sys.record().permissions().get( "known.admin" ).reason() );
    assertEquals( PermissionRecord.ADMINS_ONLY, sys.record().permissions().get( "fresh.admin" ).reason() );
    bindings.bound.forEach( ( role, held ) -> assertTrue( role, held.stream().noneMatch( p -> p.endsWith( ".admin" ) ) ) );
  }

  @Test
  public void aPluginInstalledThroughThePluginManagerStillSeedsItsDefaultRolesOnFirstInstall() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    // a copy in its folder doesn't make it built in: the Plugin Manager installed it
    Files.writeString( sys.system.resolve( "pipes" ).resolve( "helix-plugin.json" ),
      manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    assertEquals( List.of( "pipes.use -> Data Engineer" ), start( "pipes" ).given() );
  }

  @Test
  public void theFirstStartThatKeepsTheRecordTreatsEveryPluginAsAlreadyHere() throws Exception {
    sys.installed( "pipes", manifest( "pipes", null, kept( "pipes.use", "Data Engineer" ) ) );
    PermissionSeeder.Result r = start( "pipes" );
    assertEquals( List.of( "pipes.use -> Analyst", "pipes.use -> Data Engineer", "pipes.use -> Scheduler" ), r.given() );
    assertTrue( sys.record().read().exists() );
    // a plugin installed after that start is a first install
    sys.installed( "later", manifest( "later", null, kept( "later.use", "Data Engineer" ) ) );
    assertEquals( "keepAccess doesn't matter on a first install", List.of( "later.use -> Data Engineer" ),
      start( "pipes", "later" ).given() );
  }

  @Test
  public void removeWithDataTakesTheIdOutOfEveryRoleAndFreesIt() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    start( "pipes" );
    bindings.set( "Analyst", List.of( READ, "pipes.use" ) );
    // the start-up apply removed pipes with its data
    assertEquals( 1, sys.record().markForget( "pipes" ) );
    Files.delete( sys.system.resolve( ".plugin-manager/installed/pipes/helix-plugin.json" ) );
    PermissionSeeder.Result r = start();

    assertEquals( Set.of( "pipes.use -> Data Engineer", "pipes.use -> Analyst" ), Set.copyOf( r.taken() ) );
    assertEquals( List.of(), bindings.bound.get( "Data Engineer" ) );
    assertEquals( List.of( READ ), bindings.bound.get( "Analyst" ) );
    assertFalse( sys.record().permissions().containsKey( "pipes.use" ) );
    assertFalse( sys.record().read().plugins().containsKey( "pipes" ) );
  }

  @Test
  public void aRemoveWithoutDataKeepsTheBindingsAndTheReservation() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    start( "pipes" );
    Files.delete( sys.system.resolve( ".plugin-manager/installed/pipes/helix-plugin.json" ) );
    PermissionSeeder.Result r = start();
    assertEquals( List.of(), r.taken() );
    assertEquals( List.of( "pipes.use" ), bindings.bound.get( "Data Engineer" ) );
    assertEquals( "pipes", sys.record().permissions().get( "pipes.use" ).plugin() );
  }

  @Test
  public void aRenamedPluginTakesOverItsOldIdsWithoutSeedingThemAgain() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) ).signed( "pipes", "key-a" );
    start( "pipes" );
    assertEquals( "key-a", sys.record().signer( "pipes" ) );
    sys.signed( "pipelines", "key-a" );
    bindings.set( "Data Engineer", List.of() );
    Files.delete( sys.system.resolve( ".plugin-manager/installed/pipes/helix-plugin.json" ) );
    sys.installed( "pipelines", manifest( "pipelines", "\"replaces\":[\"pipes\"]",
      permission( "pipes.use", "Data Engineer" ) ) );
    PermissionSeeder.Result r = start( "pipelines" );

    assertEquals( List.of( "pipes.use: pipes -> pipelines" ), r.moved() );
    assertEquals( List.of(), r.given() );
    assertEquals( List.of(), bindings.bound.get( "Data Engineer" ) );
    assertEquals( "pipelines", sys.record().permissions().get( "pipes.use" ).plugin() );
  }

  @Test
  public void nothingPassesToARenamedPluginFromAnotherPublisherOrWhileTheOldOneIsLoaded() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) ).signed( "pipes", "key-a" );
    start( "pipes" );
    sys.installed( "pipelines", manifest( "pipelines", "\"replaces\":[\"pipes\"]" ) ).signed( "pipelines", "key-a" );
    // the old one still loaded
    assertEquals( List.of(), start( "pipes", "pipelines" ).moved() );
    // another publisher's key
    Files.delete( sys.system.resolve( ".plugin-manager/installed/pipes/helix-plugin.json" ) );
    sys.signed( "pipelines", "key-b" );
    assertEquals( List.of(), start( "pipelines" ).moved() );
    assertEquals( "pipes", sys.record().permissions().get( "pipes.use" ).plugin() );
  }

  @Test
  public void aPluginThatDidntLoadIsNotSeededNorCountedAsSeen() throws Exception {
    knownServer( "base" );
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) );
    PermissionSeeder.Result r = start();
    assertEquals( List.of(), r.given() );
    assertFalse( sys.record().permissions().containsKey( "pipes.use" ) );
    assertFalse( sys.record().read().plugins().containsKey( "pipes" ) );
  }
}
