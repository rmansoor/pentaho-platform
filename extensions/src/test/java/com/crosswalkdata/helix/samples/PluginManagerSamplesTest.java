/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import com.crosswalkdata.platform.pluginmgr.manager.PluginAudit;
import com.crosswalkdata.platform.pluginmgr.manager.PluginManagerFolders;
import org.pentaho.platform.web.http.api.resources.PluginManagerV1Resource;

/**
 * The Plugin Manager's samples calls (CWBA-1127): {@code GET /plugins/{id}/samples}, {@code POST} and {@code DELETE
 * /plugins/{id}/samples/restore}. Manage Plugins only, refused before anything is looked up; 404 for an id that isn't
 * an installed samples package; 409 for a restore before anything was imported; the request audited with the user.
 */
public class PluginManagerSamplesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ID = SampleStateTest.ID;

  private SamplePackagesTest.Fake env;
  private Path root;
  private int lookups;
  private int lookupsOfRights;
  private final List<String> audit = new ArrayList<>();
  private AbstractAppender appender;
  private LoggerConfig auditConfig;
  private Level auditLevel;

  /** The resource, with Manage Plugins or not, the fake server, and no system switch (the fake has no security). */
  final class Resource extends PluginManagerV1Resource {
    final boolean allowed;
    final boolean administrator;
    final String user;

    Resource( boolean allowed, String user ) {
      this( allowed, allowed, user );
    }

    /** Manage Plugins or not, and Administer Security or not. */
    Resource( boolean allowed, boolean administrator, String user ) {
      this.allowed = allowed;
      this.administrator = administrator;
      this.user = user;
    }

    @Override
    protected boolean administrator() {
      lookupsOfRights++;
      return administrator;
    }

    @Override
    protected boolean allowed() {
      return allowed;
    }

    @Override
    protected String user() {
      return user;
    }

    @Override
    protected PluginManagerFolders folders() {
      return new PluginManagerFolders( root.resolve( "system" ) );
    }

    @Override
    protected SamplePackages.Environment samplesEnvironment() {
      lookups++;
      return env;
    }

    @Override
    protected <T> T asSystem( Callable<T> work ) throws Exception {
      lookups++;
      return work.call();
    }

    boolean isSamplesPackage( String id ) {
      return samplesPackage( root.resolve( "system" ), id );
    }
  }

  @Before
  public void setUp() throws Exception {
    env = new SamplePackagesTest.Fake();
    env.datasets = new SamplePackagesTest.FakeDatasets( env );
    root = tmp.getRoot().toPath();
    SampleStateTest.install( env, root, "1.0.0" );
    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    auditConfig = ctx.getConfiguration().getLoggerConfig( PluginAudit.LOGGER );
    auditLevel = auditConfig.getLevel();
    appender = new AbstractAppender( "CWBA-1127", null, null, true, Property.EMPTY_ARRAY ) {
      @Override
      public void append( LogEvent event ) {
        if ( PluginAudit.LOGGER.equals( event.getLoggerName() ) ) {
          audit.add( event.getMessage().getFormattedMessage() );
        }
      }
    };
    appender.start();
    auditConfig.addAppender( appender, Level.INFO, null );
    auditConfig.setLevel( Level.INFO );
    ctx.updateLoggers();
  }

  @After
  public void tearDown() {
    auditConfig.removeAppender( appender.getName() );
    auditConfig.setLevel( auditLevel );
    ( (LoggerContext) LogManager.getContext( false ) ).updateLoggers();
    appender.stop();
  }

  private static JsonNode body( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  @Test
  public void withoutManagePluginsEveryCallIs403BeforeAnythingIsLookedUp() throws Exception {
    SamplePackages.run( env );
    String before = env.records.get( ID );
    Resource r = new Resource( false, "suzy" );
    assertEquals( 403, r.samples( ID ).getStatus() );
    assertEquals( 403, r.restoreSamples( ID ).getStatus() );
    assertEquals( 403, r.cancelRestoreSamples( ID ).getStatus() );
    assertEquals( 403, r.samples( "samples-unknown" ).getStatus() );   // the same answer: no name is revealed
    assertEquals( 0, lookups );
    assertEquals( before, env.records.get( ID ) );
    assertEquals( List.of(), audit );
  }

  @Test
  public void theStateIsJsonThatIsntCached() throws Exception {
    SamplePackages.run( env );
    Response r = new Resource( true, "admin" ).samples( ID );
    assertEquals( 200, r.getStatus() );
    assertTrue( r.getHeaderString( "Cache-Control" ), r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    JsonNode s = body( r );
    assertEquals( ID, s.path( "id" ).asText() );
    assertEquals( 2, s.path( "groups" ).size() );
  }

  @Test
  public void anIdThatIsntAnInstalledSamplesPackageIs404() {
    Resource r = new Resource( true, "admin" );
    for ( String id : List.of( "samples-unknown", "Not-An-Id", "../etc" ) ) {
      assertEquals( id, 404, r.samples( id ).getStatus() );
      assertEquals( id, 404, r.restoreSamples( id ).getStatus() );
      assertEquals( id, 404, r.cancelRestoreSamples( id ).getStatus() );
    }
  }

  @Test
  public void aRestoreBeforeAnythingWasImportedIs409() throws Exception {
    Response r = new Resource( true, "admin" ).restoreSamples( ID );
    assertEquals( 409, r.getStatus() );
    JsonNode refusal = body( r ).path( "refusals" ).path( 0 );
    assertEquals( "NOTHING_IMPORTED", refusal.path( "reason" ).asText() );
    assertTrue( refusal.path( "message" ).asText().contains( "next start" ) );
    assertEquals( List.of(), audit );
  }

  @Test
  public void restoreIsRecordedForTheNextStartAndAuditedWithTheUserAndCancelToo() throws Exception {
    SamplePackages.run( env );
    Resource r = new Resource( true, "suzy" );
    Response asked = r.restoreSamples( ID );
    assertEquals( 200, asked.getStatus() );
    assertEquals( "suzy", body( asked ).path( "restore" ).path( "by" ).asText() );
    assertEquals( "suzy", JSON.readTree( env.records.get( ID ) ).path( "restore" ).path( "by" ).asText() );
    assertEquals( List.of( "action=restore-samples plugin=" + ID + " version=1.0.0 user=suzy from the next start" ), audit );

    Response cancelled = r.cancelRestoreSamples( ID );
    assertEquals( 200, cancelled.getStatus() );
    assertTrue( body( cancelled ).path( "restore" ).isNull() );
    assertFalse( JSON.readTree( env.records.get( ID ) ).has( "restore" ) );
    assertTrue( audit.toString(), audit.get( 1 ).startsWith( "action=cancel-restore-samples plugin=" + ID
      + " version=1.0.0 user=suzy" ) );
  }

  @Test
  public void aPluginIsASamplesPackageWhenItHasSamplesJson() throws Exception {
    Files.createDirectories( root.resolve( "system" ).resolve( "connector-duckdb" ) );
    Resource r = new Resource( true, "admin" );
    assertTrue( r.isSamplesPackage( ID ) );
    assertFalse( r.isSamplesPackage( "connector-duckdb" ) );
    assertFalse( r.isSamplesPackage( "../system" ) );
  }

  // ------------------------------------------------------------------------------------------------ clear the record

  @Test
  public void clearingNeedsAdministerSecurityAndManagePluginsAndLooksNothingUpBefore() throws Exception {
    SamplePackages.run( env );
    String before = env.records.get( ID );
    Resource manager = new Resource( true, false, "suzy" );                  // Manage Plugins only
    Resource nobody = new Resource( false, false, "bob" );
    Resource administratorOnly = new Resource( false, true, "adm" );         // not allowed to manage plugins
    for ( Resource r : List.of( manager, nobody, administratorOnly ) ) {
      assertEquals( 403, r.clearSamplesRecord( ID ).getStatus() );
      assertEquals( 403, r.clearSamplesRecord( "samples-unknown" ).getStatus() );     // no name is revealed
    }
    assertEquals( 0, lookups );
    assertEquals( before, env.records.get( ID ) );
    assertEquals( List.of(), audit );
  }

  @Test
  public void anAdministratorClearsTheRecordAndItIsAuditedWithTheUser() throws Exception {
    SamplePackages.run( env );
    Response r = new Resource( true, true, "adm" ).clearSamplesRecord( ID );
    assertEquals( 200, r.getStatus() );
    assertEquals( "ok", body( r ).path( "recordState" ).asText() );
    assertFalse( JSON.readTree( env.records.get( ID ) ).has( "lastStart" ) );
    assertEquals( List.of( "action=clear-samples-record plugin=" + ID + " version=1.0.0 user=adm from the next start" ), audit );
  }

  @Test
  public void clearingAnUnknownPackageIs404AndWithoutARecord409() throws Exception {
    Resource admin = new Resource( true, true, "adm" );
    assertEquals( 404, admin.clearSamplesRecord( "samples-unknown" ).getStatus() );
    assertEquals( 404, admin.clearSamplesRecord( "../etc" ).getStatus() );
    Response none = admin.clearSamplesRecord( ID );                        // installed, nothing imported yet
    assertEquals( 409, none.getStatus() );
    assertEquals( "NOTHING_TO_CLEAR", body( none ).path( "refusals" ).path( 0 ).path( "reason" ).asText() );
    assertEquals( List.of(), audit );
  }

  @Test
  public void theStateSaysWhoMayClear() throws Exception {
    SamplePackages.run( env );
    assertTrue( body( new Resource( true, true, "adm" ).samples( ID ) ).path( "canClear" ).asBoolean() );
    assertFalse( body( new Resource( true, false, "suzy" ).samples( ID ) ).path( "canClear" ).asBoolean() );
    // the same answer in what Restore and its cancel return
    assertFalse( body( new Resource( true, false, "suzy" ).restoreSamples( ID ) ).path( "canClear" ).asBoolean() );
    assertTrue( body( new Resource( true, true, "adm" ).cancelRestoreSamples( ID ) ).path( "canClear" ).asBoolean() );
  }
}
