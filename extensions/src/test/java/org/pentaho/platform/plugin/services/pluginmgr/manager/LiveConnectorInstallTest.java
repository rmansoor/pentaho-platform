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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.sign.TrustedKeys;
import org.pentaho.platform.plugin.services.connectors.Connectors;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-633: a new plugin that only brings connectors is put in place and its connectors loaded as soon as it is
 * installed; anything else keeps waiting for the next start.
 */
public class LiveConnectorInstallTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );
  static final PluginManagerConfig LIVE = new PluginManagerConfig( TrustedKeys.of( List.of() ), true, false, true );

  Path system;
  Path uploads;
  PluginManagerFolders folders;
  byte[] h2;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    uploads = tmp.newFolder( "uploads" ).toPath();
    folders = new PluginManagerFolders( system );
    Files.createDirectories( folders.root() );
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
    h2 = Files.readAllBytes( Paths.get( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation()
      .toURI() ) );
    // a connector plugin that was there when the server started
    install( TestHpk.connector( "connector-one", "1.0.0", "h2one", h2 ) );
    new org.pentaho.helix.plugins.stage.Applier( PluginParts.server( system ), CLOCK ).applyAll();
    Connectors.start( system );
  }

  @After
  public void tearDown() {
    Connectors.stop();
  }

  PluginStager.Staged install( TestHpk p ) throws Exception {
    return stage( p, PluginStager.Action.INSTALL );
  }

  PluginStager.Staged stage( TestHpk p, PluginStager.Action action ) throws Exception {
    return new PluginStager( folders, TrustedKeys.of( List.of() ), true, CLOCK )
      .stage( p.write( uploads ), p.fileName(), action, "admin", "upload:" + p.fileName() );
  }

  LiveConnectorInstall.Outcome tryNow( String id ) {
    return LiveConnectorInstall.tryNow( system, LIVE, id, "admin", CLOCK );
  }

  void waits( String id, String why ) {
    LiveConnectorInstall.Outcome o = tryNow( id );
    assertFalse( o.live() );
    assertTrue( o.why(), o.why().contains( why ) );
    assertTrue( "still staged", Files.exists( PluginParts.server( system ).action( id ) ) );
  }

  @Test
  public void aNewConnectorPluginIsUsableAtOnce() throws Exception {
    var one = Connectors.registry().orElseThrow().connector( "h2one" ).orElseThrow();
    install( TestHpk.connector( "connector-two", "1.0.0", "h2two", h2 ) );

    LiveConnectorInstall.Outcome o = tryNow( "connector-two" );
    assertTrue( o.why(), o.live() );
    assertEquals( List.of( "h2two" ), o.connectors() );
    assertEquals( List.of(), o.problems() );

    assertTrue( Files.isRegularFile( system.resolve( "connector-two/connectors/h2two/connector.json" ) ) );
    assertFalse( "applied, so nothing waits", Files.exists( PluginParts.server( system ).action( "connector-two" ) ) );
    assertFalse( new PluginInventory( system, List::of, List::of ).restartNeeded() );
    assertTrue( Connectors.addedLive().contains( "connector-two" ) );
    assertTrue( "the loaded one is untouched",
      one == Connectors.registry().orElseThrow().connector( "h2one" ).orElseThrow() );

    // usable: by the registry and by its connection type
    var two = Connectors.registry().orElseThrow().connector( "h2two" ).orElseThrow();
    Properties props = new Properties();
    props.setProperty( "user", "sa" );
    try ( Connection c = two.connect( "jdbc:h2:mem:live633", props ); Statement s = c.createStatement();
          ResultSet rs = s.executeQuery( "select 633" ) ) {
      assertTrue( rs.next() );
      assertEquals( 633, rs.getInt( 1 ) );
    }
    assertTrue( new org.pentaho.platform.plugin.services.connectors.ConnectorDialectProvider().getDialects( false )
      .stream().anyMatch( d -> "CONNECTOR_H2TWO".equals( d.getDatabaseType().getShortName() ) ) );

    // shown as running though the platform loads its plugin.xml only at the next start
    InstalledPlugin p = new PluginInventory( system, List::of, List::of ).list().stream()
      .filter( i -> i.id().equals( "connector-two" ) ).findFirst().orElseThrow();
    assertEquals( InstalledPlugin.Status.RUNNING, p.status() );
  }

  @Test
  public void anythingElseWaitsForTheNextStart() throws Exception {
    // the setting turned off
    install( TestHpk.connector( "connector-off", "1.0.0", "h2off", h2 ) );
    LiveConnectorInstall.Outcome off = LiveConnectorInstall.tryNow( system,
      new PluginManagerConfig( TrustedKeys.of( List.of() ), true, false, false ), "connector-off", "admin", CLOCK );
    assertFalse( off.live() );
    assertEquals( "live-connectors is false", off.why() );

    // a plugin with more than connectors
    install( TestHpk.connector( "connector-lib", "1.0.0", "h2lib", h2 ).text( "server/lib/extra.jar", "x" ) );
    waits( "connector-lib", "more than connectors (lib)" );
    install( TestHpk.connector( "connector-ui", "1.0.0", "h2ui", h2 )
      .text( "server/plugin.xml", "<plugin name=\"connector-ui\"><menu-items/></plugin>" ) );
    waits( "connector-ui", "plugin.xml declares more" );
    install( TestHpk.server( "plain", "1.0.0" ) );
    waits( "plain", "provides no connector" );

    // a connector id the server already has: staging refuses another plugin's copy, and one put in by hand after the
    // install was staged is caught too
    install( TestHpk.connector( "connector-again", "1.0.0", "h2hand", h2 ) );
    Path byHand = Files.createDirectories( system.resolve( "by-hand/connectors/h2hand/lib" ) );
    Files.copy( system.resolve( "connector-one/connectors/h2one/connector.json" ), byHand.resolveSibling(
      "connector.json" ) );
    Files.writeString( byHand.resolveSibling( "connector.json" ), Files.readString( byHand.resolveSibling(
      "connector.json" ) ).replace( "h2one", "h2hand" ) );
    Files.write( byHand.resolve( "h2.jar" ), h2 );
    Connectors.start( system );
    waits( "connector-again", "the connector h2hand is already on the server" );

    // an upgrade
    stage( TestHpk.connector( "connector-one", "1.1.0", "h2one", h2 ), PluginStager.Action.UPGRADE );
    waits( "connector-one", "only a new install" );

    // before the server has loaded its connectors
    install( TestHpk.connector( "connector-early", "1.0.0", "h2early", h2 ) );
    Connectors.stop();
    waits( "connector-early", "connectors are not loaded" );
  }

  java.util.Optional<String> wouldApplyNow( TestHpk p, PluginManagerConfig config ) throws Exception {
    return LiveConnectorInstall.wouldApplyNow( system, config, p.write( uploads ), p.fileName() );
  }

  /** CWBA-840: the check says, before anything is staged, whether an install will be added at once. */
  @Test
  public void theCheckSaysWhetherAnInstallAppliesAtOnce() throws Exception {
    assertEquals( java.util.Optional.empty(), wouldApplyNow( TestHpk.connector( "connector-two", "1.0.0", "h2two", h2 ),
      LIVE ) );
    assertFalse( "nothing staged or put in place", Files.exists( PluginParts.server( system ).action( "connector-two" ) )
      || Files.exists( system.resolve( "connector-two" ) ) );

    assertEquals( "live-connectors is false", wouldApplyNow( TestHpk.connector( "connector-two", "1.0.0", "h2two", h2 ),
      new PluginManagerConfig( TrustedKeys.of( List.of() ), true, false, false ) ).orElseThrow() );
    assertTrue( wouldApplyNow( TestHpk.connector( "connector-lib", "1.0.0", "h2lib", h2 )
      .text( "server/lib/extra.jar", "x" ), LIVE ).orElseThrow().contains( "more than connectors (lib)" ) );
    assertTrue( wouldApplyNow( TestHpk.server( "plain", "1.0.0" ), LIVE ).orElseThrow()
      .contains( "provides no connector" ) );
    assertTrue( wouldApplyNow( TestHpk.connector( "connector-dup", "1.0.0", "h2one", h2 ), LIVE ).orElseThrow()
      .contains( "the connector h2one is already on the server" ) );
    assertEquals( "it is not a new plugin", wouldApplyNow( TestHpk.connector( "connector-one", "1.0.0", "h2one", h2 ),
      LIVE ).orElseThrow() );
    install( TestHpk.connector( "connector-three", "1.0.0", "h2three", h2 ) );
    assertEquals( "already staged", "it is not a new plugin",
      wouldApplyNow( TestHpk.connector( "connector-three", "1.0.0", "h2three", h2 ), LIVE ).orElseThrow() );

    Connectors.stop();
    assertEquals( "the server's connectors are not loaded",
      wouldApplyNow( TestHpk.connector( "connector-two", "1.0.0", "h2two", h2 ), LIVE ).orElseThrow() );
  }

  @Test
  public void aBarePluginXmlIsOnlyTheElement() throws Exception {
    Path f = tmp.newFile( "plugin.xml" ).toPath();
    Files.writeString( f, "<plugin name=\"a\" title=\"A\">  </plugin>" );
    assertTrue( LiveConnectorInstall.barePluginXml( f ) );
    Files.writeString( f, "<plugin name=\"a\"><static-paths/></plugin>" );
    assertFalse( LiveConnectorInstall.barePluginXml( f ) );
    Files.writeString( f, "<!DOCTYPE plugin [<!ENTITY x SYSTEM \"file:///etc/hosts\">]><plugin name=\"&x;\"/>" );
    assertFalse( "no DTD", LiveConnectorInstall.barePluginXml( f ) );
    Files.writeString( f, "<other/>" );
    assertFalse( LiveConnectorInstall.barePluginXml( f ) );
  }
}
