/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.pipelines;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.ISystemSettings;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWDI-327: the one switch for runs inside the server, where it comes from, and what is recorded. */
public class ServerRunsTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private final Map<String, String> xml = new HashMap<>();
  private Path saved;
  private PipelineRunSettings settings;

  @Before
  public void setUp() {
    ISystemSettings system = mock( ISystemSettings.class );
    when( system.getSystemSetting( anyString(), anyString() ) ).thenAnswer(
      a -> xml.getOrDefault( a.getArgument( 0 ), a.getArgument( 1 ) ) );
    PentahoSystem.setSystemSettingsService( system );
    saved = folder.getRoot().toPath().resolve( "system/pipelines/server-runs.properties" );
    settings = new PipelineRunSettings( () -> saved );
  }

  @After
  public void tearDown() {
    PentahoSystem.setSystemSettingsService( null );
  }

  @Test
  public void anUpgradedServerWithoutTheSettingRunsOnlyOnWorkersAndSaysItIsNotSet() {
    PipelineRunSettings.ServerRuns now = settings.serverRuns();
    assertFalse( now.allowed() );
    assertFalse( now.decided() );
    assertEquals( PipelineRunSettings.Source.NOT_SET, now.source() );
    assertTrue( settings.useRunService() );
  }

  /** Servers shipped use-run-service false by default: it decides nothing, so an upgraded server runs only on workers. */
  @Test
  public void theOlderSwitchOffDecidesNothing() {
    xml.put( "pipelines/use-run-service", "false" );
    assertFalse( settings.serverRuns().allowed() );
    assertEquals( PipelineRunSettings.Source.NOT_SET, settings.serverRuns().source() );
  }

  @Test
  public void theWarningSaysRunsGoToWorkers() {
    assertTrue( ServerRunsPolicy.NOT_SET.startsWith( "Pipelines run only on workers" ) );
    assertTrue( ServerRunsPolicy.NOT_SET_NOTICE.contains( "only on workers" ) );
  }

  @Test
  public void pentahoXmlDecidesAndTheOlderSwitchStillCounts() {
    xml.put( "pipelines/use-run-service", "true" );
    assertFalse( settings.serverRuns().allowed() );
    assertEquals( PipelineRunSettings.Source.OLDER_SETTING, settings.serverRuns().source() );
    assertTrue( settings.useRunService() );

    xml.put( "pipelines/server-runs", "true" );
    assertTrue( "server-runs counts over the older switch", settings.serverRuns().allowed() );
    assertEquals( PipelineRunSettings.Source.CONFIGURATION, settings.serverRuns().source() );

    xml.put( "pipelines/server-runs", " FALSE " );
    assertFalse( settings.serverRuns().allowed() );
    assertTrue( settings.useRunService() );
  }

  @Test
  public void anAdministratorsChoiceCountsOverPentahoXmlAtOnce() throws Exception {
    xml.put( "pipelines/server-runs", "true" );
    PipelineRunSettings.ServerRuns before = settings.choose( false, "admin" );
    assertTrue( before.allowed() );
    PipelineRunSettings.ServerRuns now = settings.serverRuns();
    assertFalse( now.allowed() );
    assertEquals( PipelineRunSettings.Source.ADMINISTRATOR, now.source() );
    assertEquals( "admin", now.changedBy() );
    assertNotNull( now.changedAt() );
    assertTrue( settings.useRunService() );
    assertEquals( "only the server's account can read it", "rw-------",
      PosixFilePermissions.toString( Files.getPosixFilePermissions( saved ) ) );

    settings.choose( true, "rita" );
    assertTrue( settings.serverRuns().allowed() );
    assertEquals( "rita", settings.serverRuns().changedBy() );
  }

  @Test
  public void aSavedChoiceThatCantBeReadAllowsNothingInTheServer() throws Exception {
    Files.createDirectories( saved.getParent() );
    Files.writeString( saved, "allowed=maybe\n" );
    assertFalse( settings.serverRuns().allowed() );
    assertTrue( settings.useRunService() );
  }

  @Test
  public void eachRunInTheServerAndEachChangeIsAudited() {
    List<String> audited = new ArrayList<>();
    ServerRunsPolicy policy = new ServerRunsPolicy( settings, () -> "suzy",
      ( who, what, type, message, value ) -> audited.add( who + "|" + what + "|" + type + "|" + message + "|" + value ) );
    xml.put( "pipelines/server-runs", "true" );
    assertTrue( policy.allowed() );
    assertTrue( policy.decided() );
    policy.record( "schedule", "/public/etl/Load.ktr" );
    policy.recordChange( true, false, "admin" );
    assertEquals( List.of( "suzy|/public/etl/Load.ktr|" + ServerRunsPolicy.OBJECT_TYPE + "|schedule|server",
      "admin|pipelines/server-runs|" + ServerRunsPolicy.SWITCH_OBJECT_TYPE + "|allowed -> not allowed|not allowed" ), audited );
  }

  @Test
  public void anAuditThatFailsDoesntStopTheRun() {
    ServerRunsPolicy policy = new ServerRunsPolicy( settings, () -> null, ( who, what, type, message, value ) -> {
      throw new IllegalStateException( "no audit" );
    } );
    policy.record( "run", "/public/a.ktr" );
  }
}
