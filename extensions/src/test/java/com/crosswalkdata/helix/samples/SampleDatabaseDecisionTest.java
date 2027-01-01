/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Before;
import org.junit.Test;

/**
 * What happens to a removed samples package's database (CWBA-1468): the importer, once it has removed the package's
 * samples, decides whether the package's connection stays (a report or model that stays uses it, or it was changed)
 * and with it the database, or is gone and the database is renamed. Each package on its own.
 */
public class SampleDatabaseDecisionTest {

  private SamplePackagesTest.Fake env;

  @Before
  public void setUp() {
    env = new SamplePackagesTest.Fake();
  }

  /** A package that left the Plugin Manager with a record naming a connection of its own, unchanged, and a database. */
  private void gone( String id, String connection, String database ) {
    String fields = "sha256:" + connection;
    env.connections.put( connection, fields );
    env.passwords.put( connection, "" );
    String salt = "00";
    env.records.put( id, "{\"formatVersion\":1,\"id\":\"" + id + "\",\"version\":\"1.0.0\",\"folder\":\"/public/" + id
      + "\",\"pieces\":{\"connection:" + connection + "\":{\"group\":\"shared\",\"state\":\"owned\",\"stored\":\""
      + fields + "\",\"how\":\"imported\",\"passwordCheck\":\"" + salt + ":" + env.passwordHash( salt, "" ) + "\"}}}" );
    env.retiring.put( database, id );
  }

  @Test
  public void aConnectionThatGoesTakesTheDatabaseWithIt() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    SamplePackages.run( env );
    assertFalse( env.connections.containsKey( "Retail" ) );
    assertEquals( List.of( "retail renamed" ), env.decisions );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aConnectionAFileThatStaysUsesKeepsTheDatabase() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    env.files.put( "/home/suzy/My report.prpt", "uses the connection Retail".getBytes( StandardCharsets.UTF_8 ) );
    SamplePackages.run( env );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertEquals( List.of( "retail kept" ), env.decisions );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aPipelineThatUsesTheConnectionKeepsTheDatabase() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    env.referrers.add( "/home/admin/My Load.ktr" );
    SamplePackages.run( env );
    assertEquals( List.of( "retail kept" ), env.decisions );
  }

  @Test
  public void aConnectionSomeoneChangedStaysAndKeepsTheDatabase() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    env.connections.put( "Retail", SamplePackages.connectionFields( "MYSQL", "db.example.com", "shop", "me", "NATIVE" ) );
    SamplePackages.run( env );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertEquals( List.of( "retail kept" ), env.decisions );
  }

  @Test
  public void twoPackagesRemovedOneKeepsItsDatabaseAndOneDoesNot() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    gone( "samples-saas", "SaaS", "saas" );
    env.files.put( "/home/suzy/Sales.prpt", "uses the connection Retail".getBytes( StandardCharsets.UTF_8 ) );
    List<String> lines = SamplePackages.run( env );
    assertEquals( lines.toString(), 2, lines.size() );
    assertEquals( List.of( "retail kept", "saas renamed" ), env.decisions.stream().sorted().toList() );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertFalse( env.connections.containsKey( "SaaS" ) );
    assertTrue( env.retiring.isEmpty() );
  }

  @Test
  public void aPackageWithoutAConnectionRenamesItsDatabase() throws Exception {
    env.records.put( "samples-x", "{\"formatVersion\":1,\"id\":\"samples-x\",\"version\":\"1.0.0\",\"folder\":\"/public/X\","
      + "\"pieces\":{}}" );
    env.retiring.put( "x", "samples-x" );
    SamplePackages.run( env );
    assertEquals( List.of( "x renamed" ), env.decisions );
  }

  @Test
  public void aDatabaseOfAnotherPackageIsLeftForItsOwnRemoval() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    env.retiring.put( "other", "samples-other" );                // its record is there, but the package is installed
    env.records.put( "samples-other", "{\"formatVersion\":1,\"id\":\"samples-other\",\"version\":\"1.0.0\",\"pieces\":{}}" );
    env.turnedOff.add( "samples-other" );
    SamplePackages.run( env );
    assertEquals( List.of( "retail renamed" ), env.decisions );
    assertEquals( java.util.Map.of( "other", "samples-other" ), env.retiring );
  }

  @Test
  public void aRemovalThatCantFinishDecidesNothingYet() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    env.records.put( "samples-retail", env.records.get( "samples-retail" ).replace( "\"pieces\":{",
      "\"pieces\":{\"file:/public/samples-retail/R.prpt\":{\"group\":\"reports\",\"state\":\"owned\",\"stored\":\"sha256:"
      + SamplePackages.sha256( "r".getBytes( StandardCharsets.UTF_8 ) ) + "\",\"how\":\"imported\"}," ) );
    env.files.put( "/public/samples-retail/R.prpt", "r".getBytes( StandardCharsets.UTF_8 ) );
    env.schedulesFail = true;                                    // nothing is removed without knowing
    SamplePackages.run( env );
    assertTrue( env.decisions.isEmpty() );
    assertEquals( java.util.Map.of( "retail", "samples-retail" ), env.retiring );
    assertTrue( env.records.containsKey( "samples-retail" ) );
    // the next start, with the schedules known, finishes the removal and decides
    env.schedulesFail = false;
    SamplePackages.run( env );
    assertEquals( List.of( "retail renamed" ), env.decisions );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aDecisionThatFailsIsTriedAgainAtTheNextStart() throws Exception {
    gone( "samples-retail", "Retail", "retail" );
    env.decisionFails = true;
    SamplePackages.run( env );
    assertTrue( env.decisions.isEmpty() );
    assertTrue( "the record stays, so the removal is tried again", env.records.containsKey( "samples-retail" ) );
    env.decisionFails = false;
    SamplePackages.run( env );
    assertEquals( List.of( "retail renamed" ), env.decisions );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aPackageThatLeftWithoutEverImportingRenamesItsDatabase() throws Exception {
    env.retiring.put( "retail", "samples-retail" );              // no record: nothing was imported, nothing is kept
    SamplePackages.run( env );
    assertEquals( List.of( "retail renamed" ), env.decisions );
  }

  @Test
  public void aPackageStillInThePluginManagerIsNotDecided() throws Exception {
    env.retiring.put( "retail", "samples-retail" );
    env.turnedOff.add( "samples-retail" );
    SamplePackages.run( env );
    assertTrue( env.decisions.isEmpty() );
  }
}
