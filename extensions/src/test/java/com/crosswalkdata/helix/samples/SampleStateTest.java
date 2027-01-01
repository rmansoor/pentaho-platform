/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static com.crosswalkdata.helix.samples.SamplePackagesTest.FOLDER;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.SCHEMA;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.XMI;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.datasource;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.entity;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.manifest;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.write;
import static com.crosswalkdata.helix.samples.SamplePackagesTest.zip;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * A samples package's state and Restore samples (CWBA-1127), on a package made here (shared, a reports group, a data
 * role and a dataset) and a server held in memory: the state's groups, waits, kept and missing pieces and last change;
 * the restore that brings back what was deleted, of every kind, and never touches what was edited; a stopped package
 * tried again; a group waiting for its engine left for later; the request cancelled, used up and audited.
 */
public class SampleStateTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  static final String ID = "samples-retail";
  static final String SALES = FOLDER + "/Reports/Sales.prpt";
  private static final String STOCK = FOLDER + "/Reports/Stock.prpt";
  private static final byte[] SALES_BYTES = "sales".getBytes( StandardCharsets.UTF_8 );
  private static final byte[] STOCK_BYTES = "stock".getBytes( StandardCharsets.UTF_8 );
  private static final String DATASET = "retail-sales-by-region";
  private static final List<String> ANALYST = List.of( "org.pentaho.repository.create", "org.pentaho.security.publish" );

  private SamplePackagesTest.Fake env;
  private SamplePackagesTest.FakeDatasets datasets;

  @Before
  public void setUp() throws Exception {
    env = new SamplePackagesTest.Fake();
    datasets = new SamplePackagesTest.FakeDatasets( env );
    env.datasets = datasets;
    install( "1.0.0" );
  }

  private void install( String version ) throws Exception {
    install( env, tmp.getRoot().toPath(), version );
  }

  /** The package (shared, reports, a role, a dataset) in {@code root/system}, installed in {@code env}. */
  static void install( SamplePackagesTest.Fake env, Path root, String version ) throws Exception {
    Path folder = root.resolve( "system" ).resolve( ID );
    Path samples = folder.resolve( "samples" );
    Files.createDirectories( samples.resolve( "datasets" ) );
    Map<String, String> sums = new TreeMap<>();
    write( samples, "shared.zip", zip( manifest( entity( FOLDER, true ) + datasource( "Retail" )
      + "<ExportManifestMetadata domainId=\"retail\" file=\"retail.xmi\"/>"
      + "<ExportManifestMondrian file=\"Retail.mondrian.xml\"><catalogName>Retail</catalogName><parameters><entries>"
      + "<entry key=\"DataSource\" value=\"Retail\"/></entries></parameters></ExportManifestMondrian>" ),
      Map.of( "public/Retail/", new byte[0], "retail.xmi", XMI, "Retail.mondrian.xml", SCHEMA ) ), sums );
    write( samples, "reports.zip", zip( manifest( entity( FOLDER + "/Reports", true ) + entity( SALES, false )
      + entity( STOCK, false ) ), Map.of( "public/Retail/Reports/", new byte[0], SALES.substring( 1 ), SALES_BYTES,
      STOCK.substring( 1 ), STOCK_BYTES ) ), sums );
    write( samples, "roles.json", ( "{\"roles\":[{\"name\":\"Regional Analyst\",\"permissions\":[\"" + ANALYST.get( 0 )
      + "\",\"" + ANALYST.get( 1 ) + "\"]}]}" ).getBytes( StandardCharsets.UTF_8 ), sums );
    byte[] d = ( "{\"schemaVersion\":1,\"id\":\"" + DATASET + "\",\"source\":{\"type\":\"TABLES\",\"connection\":\"Retail\"}}" )
      .getBytes( StandardCharsets.UTF_8 );
    write( samples, "datasets/" + DATASET + ".json", d, sums );
    String index = "{\"formatVersion\":2,\"id\":\"" + ID + "\",\"business\":\"Retail\",\"folder\":\"" + FOLDER + "\","
      + "\"groups\":[{\"id\":\"shared\",\"zip\":\"shared.zip\",\"needs\":[]},"
      + "{\"id\":\"reports\",\"zip\":\"reports.zip\",\"needs\":[\"prpt\"]}],\"pieces\":["
      + "{\"group\":\"shared\",\"kind\":\"connection\",\"id\":\"Retail\"},"
      + "{\"group\":\"shared\",\"kind\":\"domain\",\"id\":\"retail\",\"sha256\":\"" + SamplePackages.sha256( XMI ) + "\"},"
      + "{\"group\":\"shared\",\"kind\":\"catalog\",\"id\":\"Retail\",\"sha256\":\"" + SamplePackages.sha256( SCHEMA )
      + "\",\"dataSource\":\"Retail\"},"
      + "{\"group\":\"reports\",\"kind\":\"file\",\"path\":\"" + SALES + "\",\"sha256\":\"" + SamplePackages.sha256( SALES_BYTES ) + "\"},"
      + "{\"group\":\"reports\",\"kind\":\"file\",\"path\":\"" + STOCK + "\",\"sha256\":\"" + SamplePackages.sha256( STOCK_BYTES ) + "\"},"
      + "{\"group\":\"roles\",\"kind\":\"role\",\"id\":\"Regional Analyst\",\"sha256\":\"" + SamplePackages.permissionsHash( ANALYST )
      + "\"}],\"datasets\":[{\"id\":\"" + DATASET + "\",\"file\":\"datasets/" + DATASET + ".json\",\"sha256\":\""
      + SamplePackages.sha256( d ) + "\",\"connection\":\"Retail\"}]}";
    write( samples, "samples.json", index.getBytes( StandardCharsets.UTF_8 ), sums );
    env.checksums.put( ID, sums );
    env.installed.removeIf( i -> i.id().equals( ID ) );
    env.installed.add( new SamplePackages.Installed( ID, version, folder ) );
  }

  private JsonNode record() throws Exception {
    return JSON.readTree( env.records.get( ID ) );
  }

  private static List<String> pieces( JsonNode list ) {
    List<String> out = new ArrayList<>();
    list.forEach( n -> out.add( n.path( "piece" ).asText() ) );
    return out;
  }

  // ------------------------------------------------------------------------------------------------ the state

  @Test
  public void aFreshImportHasEveryGroupImportedAndNothingKeptOrMissing() throws Exception {
    SamplePackages.run( env );
    JsonNode s = SampleState.describe( env, ID );
    assertEquals( "1.0.0", s.path( "version" ).asText() );
    assertEquals( "[{\"id\":\"shared\",\"state\":\"imported\",\"waitingFor\":[]},"
      + "{\"id\":\"reports\",\"state\":\"imported\",\"waitingFor\":[]}]", s.path( "groups" ).toString() );
    assertTrue( s.path( "datasets" ).path( "waitingFor" ).isNull() );
    assertEquals( 0, s.path( "kept" ).size() );
    assertEquals( 0, s.path( "missing" ).size() );
    assertEquals( 7, s.path( "lastChange" ).path( "imported" ).asInt() );
    assertTrue( s.path( "restore" ).isNull() );
    assertFalse( s.path( "stopped" ).asBoolean() );
  }

  @Test
  public void beforeTheFirstStartTheGroupsArePending() throws Exception {
    JsonNode s = SampleState.describe( env, ID );
    assertEquals( "pending", s.path( "groups" ).path( 0 ).path( "state" ).asText() );
    assertTrue( s.path( "lastStart" ).isNull() );
    assertTrue( s.path( "lastChange" ).isNull() );
  }

  @Test
  public void aGroupWithoutItsEngineAndDatasetsWithoutDataAccessSayWhatTheyWaitFor() throws Exception {
    env.served.remove( "prpt" );
    env.datasets = null;
    SamplePackages.run( env );
    JsonNode s = SampleState.describe( env, ID );
    assertEquals( "waiting", s.path( "groups" ).path( 1 ).path( "state" ).asText() );
    assertEquals( "[\"prpt\"]", s.path( "groups" ).path( 1 ).path( "waitingFor" ).toString() );
    assertEquals( "data-access", s.path( "datasets" ).path( "waitingFor" ).asText() );
  }

  @Test
  public void editedAndKeptPiecesAreListedWithWhyAndDeletedOnesAsMissingRolesAndConnectionsFirst() throws Exception {
    env.files.put( STOCK, "my stock".getBytes( StandardCharsets.UTF_8 ) );   // there before: kept user version
    SamplePackages.run( env );
    env.files.put( SALES, "my sales".getBytes( StandardCharsets.UTF_8 ) );   // edited after the import
    env.domains.remove( "retail" );
    env.roles.remove( "Regional Analyst" );
    datasets.stored.remove( DATASET );
    env.connections.remove( "Retail" );
    JsonNode s = SampleState.describe( env, ID );
    assertEquals( List.of( "file:" + SALES, "file:" + STOCK ), pieces( s.path( "kept" ) ) );
    assertEquals( "edited", s.path( "kept" ).path( 0 ).path( "why" ).asText() );
    assertEquals( "kept user version", s.path( "kept" ).path( 1 ).path( "why" ).asText() );
    assertEquals( List.of( "role:Regional Analyst", "connection:Retail", "domain:retail", "dataset:" + DATASET ),
      pieces( s.path( "missing" ) ) );
    s.path( "missing" ).forEach( n -> assertTrue( n.path( "restorable" ).asBoolean() ) );
    // names only: nothing of a connection's fields or a file's content
    assertFalse( s.toString().contains( "password" ) );
    assertFalse( s.toString().contains( "my sales" ) );
  }

  @Test
  public void aConnectionWhosePasswordAUserChangedIsListedAsEdited() throws Exception {
    SamplePackages.run( env );
    env.passwords.put( "Retail", "a user's" );
    JsonNode s = SampleState.describe( env, ID );
    assertEquals( List.of( "connection:Retail" ), pieces( s.path( "kept" ) ) );
    assertEquals( "edited", s.path( "kept" ).path( 0 ).path( "why" ).asText() );
  }

  @Test
  public void aMissingPieceOfAWaitingGroupIsNotRestorableNow() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    env.served.remove( "prpt" );
    JsonNode m = SampleState.describe( env, ID ).path( "missing" ).path( 0 );
    assertEquals( "file:" + SALES, m.path( "piece" ).asText() );
    assertFalse( m.path( "restorable" ).asBoolean() );
    assertEquals( "prpt", m.path( "notNow" ).asText() );
  }

  @Test
  public void aQuietStartKeepsTheLastChange() throws Exception {
    SamplePackages.run( env );
    String first = record().path( "lastChange" ).toString();
    SamplePackages.run( env );
    assertEquals( first, record().path( "lastChange" ).toString() );
    assertEquals( 7, record().path( "lastChange" ).path( "imported" ).asInt() );
  }

  @Test
  public void anUnknownIdOrOneThatIsntASamplesPackageIsNotFound() throws Exception {
    for ( String id : List.of( "samples-other", "../etc", "" ) ) {
      try {
        SampleState.describe( env, id );
        fail( id );
      } catch ( SampleState.NotFound expected ) {
        // fine
      }
    }
  }

  // ------------------------------------------------------------------------------------------------ restore

  @Test
  public void restoreBringsBackADeletedReportAndLeavesAnEditedOne() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    env.files.put( STOCK, "my stock".getBytes( StandardCharsets.UTF_8 ) );
    SamplePackages.run( env );
    assertFalse( "a deleted sample stays deleted without a restore", env.files.containsKey( SALES ) );

    JsonNode asked = SampleState.requestRestore( env, ID, "suzy" );
    assertEquals( "suzy", asked.path( "restore" ).path( "by" ).asText() );
    assertFalse( "nothing happens before the next start", env.files.containsKey( SALES ) );

    assertEquals( List.of( ID + " 1.0.0: imported=1 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( "sales", new String( env.files.get( SALES ), StandardCharsets.UTF_8 ) );
    assertEquals( "my stock", new String( env.files.get( STOCK ), StandardCharsets.UTF_8 ) );
    assertEquals( "imported", record().path( "pieces" ).path( "file:" + SALES ).path( "how" ).asText() );
    assertFalse( "the request is used up", record().has( SampleState.RESTORE ) );
    assertEquals( "the edited one's entry is untouched", "owned", record().path( "pieces" ).path( "file:" + STOCK ).path( "state" ).asText() );
    JsonNode s = SampleState.describe( env, ID );
    assertEquals( 0, s.path( "missing" ).size() );
    assertEquals( List.of( "file:" + STOCK ), pieces( s.path( "kept" ) ) );
  }

  @Test
  public void restoreBringsBackEveryKindAndARoleWithThePackagesPermissionsOnly() throws Exception {
    SamplePackages.run( env );
    env.members.put( "Regional Analyst", List.of( "suzy" ) );
    env.roles.remove( "Regional Analyst" );
    env.members.remove( "Regional Analyst" );                 // deleting a role takes its members
    env.connections.remove( "Retail" );
    env.domains.remove( "retail" );
    env.catalogs.remove( "Retail" );
    datasets.stored.remove( DATASET );
    SampleState.requestRestore( env, ID, "admin" );
    assertEquals( List.of( ID + " 1.0.0: imported=5 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( ANALYST, env.roles.get( "Regional Analyst" ) );
    assertEquals( List.of(), env.roleMembers( "Regional Analyst" ) );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertTrue( env.domains.containsKey( "retail" ) );
    assertTrue( env.catalogs.containsKey( "Retail" ) );
    assertTrue( datasets.stored.containsKey( DATASET ) );
    assertEquals( 0, SampleState.describe( env, ID ).path( "missing" ).size() );
  }

  @Test
  public void aConnectionOfThatNameMadeMeanwhileIsKeptNotOverwritten() throws Exception {
    SamplePackages.run( env );
    env.connections.remove( "Retail" );
    SampleState.requestRestore( env, ID, "admin" );
    String mine = SamplePackages.connectionFields( "MYSQL", "db.example.com", "shop", "me", "NATIVE" );
    env.connections.put( "Retail", mine );                     // made by hand before the restart
    SamplePackages.run( env );
    assertEquals( mine, env.connections.get( "Retail" ) );
    assertEquals( "owned", record().path( "pieces" ).path( "connection:Retail" ).path( "state" ).asText() );
    assertEquals( List.of( "connection:Retail" ), pieces( SampleState.describe( env, ID ).path( "kept" ) ) );
  }

  @Test
  public void aSamplePutBackBeforeTheStartIsntMissingAndAnEditedRoleIsLeftAlone() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    env.roles.put( "Regional Analyst", new ArrayList<>( List.of( "org.pentaho.repository.read" ) ) );
    SampleState.requestRestore( env, ID, "admin" );
    env.files.put( SALES, SALES_BYTES.clone() );               // put back by hand before the restart
    env.importedZips.clear();
    SamplePackages.run( env );
    assertEquals( "owned", record().path( "pieces" ).path( "file:" + SALES ).path( "state" ).asText() );
    assertEquals( List.of(), env.importedZips );                 // nothing was missing at the start
    assertEquals( List.of( "org.pentaho.repository.read" ), env.roles.get( "Regional Analyst" ) );
  }

  @Test
  public void aDatasetDeletedBeforeThePackagesComesBackWithARestore() throws Exception {
    env.oldMarker = "{\"installed\":{\"" + DATASET + "\":2}}";
    SamplePackages.run( env );
    assertEquals( "kept: deleted before the samples packages",
      record().path( "pieces" ).path( "dataset:" + DATASET ).path( "how" ).asText() );
    SampleState.requestRestore( env, ID, "admin" );
    SamplePackages.run( env );
    assertTrue( datasets.stored.containsKey( DATASET ) );
    assertEquals( "imported", record().path( "pieces" ).path( "dataset:" + DATASET ).path( "how" ).asText() );
  }

  @Test
  public void aWaitingGroupsMissingPieceStaysForALaterRestore() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    env.served.remove( "prpt" );
    SampleState.requestRestore( env, ID, "admin" );
    SamplePackages.run( env );
    assertTrue( record().path( "pieces" ).has( "file:" + SALES ) );
    assertFalse( record().has( SampleState.RESTORE ) );
    env.served.add( "prpt" );
    SamplePackages.run( env );
    assertFalse( "without a new restore it stays deleted", env.files.containsKey( SALES ) );
    SampleState.requestRestore( env, ID, "admin" );
    SamplePackages.run( env );
    assertTrue( env.files.containsKey( SALES ) );
  }

  @Test
  public void datasetsWithoutDataAccessKeepTheirEntryForALaterRestore() throws Exception {
    SamplePackages.run( env );
    datasets.stored.remove( DATASET );
    env.datasets = null;
    SampleState.requestRestore( env, ID, "admin" );
    SamplePackages.run( env );
    assertTrue( record().path( "pieces" ).has( "dataset:" + DATASET ) );
  }

  @Test
  public void restoreStartsAStoppedPackageAgain() throws Exception {
    env.dropOnImport.add( SALES );
    for ( int i = 0; i < SamplePackages.MAX_FAILED_STARTS; i++ ) {
      SamplePackages.run( env );
    }
    assertTrue( record().path( "stopped" ).asBoolean() );
    assertTrue( SampleState.describe( env, ID ).path( "stopped" ).asBoolean() );
    env.dropOnImport.clear();
    SampleState.requestRestore( env, ID, "admin" );
    assertEquals( List.of( ID + " 1.0.0: imported=2 adopted=0 kept=0" ), SamplePackages.run( env ) );   // and the dataset
    assertFalse( record().has( "stopped" ) );
    assertEquals( 0, record().path( "failedStarts" ).asInt() );
    assertTrue( env.files.containsKey( SALES ) );
  }

  @Test
  public void aStoppedPackageWhoseRestoreFailsAgainCountsFromOne() throws Exception {
    env.dropOnImport.add( SALES );
    for ( int i = 0; i < SamplePackages.MAX_FAILED_STARTS; i++ ) {
      SamplePackages.run( env );
    }
    SampleState.requestRestore( env, ID, "admin" );
    SamplePackages.run( env );                                  // fails again
    assertFalse( record().path( "stopped" ).asBoolean( false ) );
    assertEquals( 1, record().path( "failedStarts" ).asInt() );
  }

  @Test
  public void aFailedRestoreIsUsedUpAndCountsAsAFailedStart() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    env.dropOnImport.add( SALES );
    SampleState.requestRestore( env, ID, "admin" );
    SamplePackages.run( env );
    assertFalse( record().has( SampleState.RESTORE ) );
    assertEquals( 1, record().path( "failedStarts" ).asInt() );
    // what it dropped isn't in the record: the next start imports it as any new piece
    env.dropOnImport.clear();
    SamplePackages.run( env );
    assertTrue( env.files.containsKey( SALES ) );
  }

  @Test
  public void theStartThatUsesARestoreAuditsWhoAskedAndWhatCameBack() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    SampleState.requestRestore( env, ID, "suzy" );
    List<String> lines = new ArrayList<>();
    org.apache.logging.log4j.core.LoggerContext ctx =
      (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext( false );
    org.apache.logging.log4j.core.config.LoggerConfig lc = ctx.getConfiguration().getLoggerConfig( SamplesAudit.LOGGER );
    org.apache.logging.log4j.Level level = lc.getLevel();
    org.apache.logging.log4j.core.appender.AbstractAppender appender =
      new org.apache.logging.log4j.core.appender.AbstractAppender( "CWBA-1127-samples", null, null, true,
        org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY ) {
        @Override
        public void append( org.apache.logging.log4j.core.LogEvent event ) {
          if ( SamplesAudit.LOGGER.equals( event.getLoggerName() ) ) {
            lines.add( event.getMessage().getFormattedMessage() );
          }
        }
      };
    appender.start();
    lc.addAppender( appender, org.apache.logging.log4j.Level.INFO, null );
    lc.setLevel( org.apache.logging.log4j.Level.INFO );
    ctx.updateLoggers();
    try {
      SamplePackages.run( env );
    } finally {
      lc.removeAppender( appender.getName() );
      lc.setLevel( level );
      ctx.updateLoggers();
      appender.stop();
    }
    String restore = lines.stream().filter( l -> l.startsWith( "action=restore " ) ).findFirst().orElse( "" );
    assertTrue( lines.toString(), restore.startsWith( "action=restore package=" + ID + " version=1.0.0 requested by suzy at " ) );
    assertTrue( restore, restore.endsWith( "; missing=1 imported=1" ) );
  }

  @Test
  public void aCancelledRestoreDoesNothing() throws Exception {
    SamplePackages.run( env );
    env.files.remove( SALES );
    SampleState.requestRestore( env, ID, "admin" );
    assertTrue( SampleState.cancelRestore( env, ID ).path( "restore" ).isNull() );
    SamplePackages.run( env );
    assertFalse( env.files.containsKey( SALES ) );
  }

  @Test
  public void nothingToRestoreBeforeTheFirstStart() throws Exception {
    try {
      SampleState.requestRestore( env, ID, "admin" );
      fail();
    } catch ( SampleState.NothingToRestore expected ) {
      assertFalse( env.records.containsKey( ID ) );
    }
  }

  // ------------------------------------------------------------------------------------------------ clear the record

  private static final String PIPELINE = "file:/public/Retail/Pipelines/Monthly.ktr";

  /** The record as after an import, plus a pipeline entry kept since 1.0 and a stopped, restore-pending state. */
  private void importedWithAPipelineAndTrouble() throws Exception {
    SamplePackages.run( env );
    com.fasterxml.jackson.databind.node.ObjectNode r = (com.fasterxml.jackson.databind.node.ObjectNode) record();
    ( (com.fasterxml.jackson.databind.node.ObjectNode) r.get( "pieces" ) ).putObject( PIPELINE ).put( "group", "pipelines" )
      .put( "state", "kept" ).put( "stored", "node:1.0:0" ).put( "how", "kept user version" );
    r.put( "stopped", true ).put( "failedStarts", 3 ).put( "lastFailure", "reports: the import failed" );
    r.putObject( SampleState.RESTORE ).put( "requestedAt", "2027-01-01T10:00:00Z" ).put( "by", "suzy" );
    env.records.put( ID, r.toString() );
  }

  @Test
  public void clearingAReadableRecordKeepsTheDatasetsAndPipelinesAndNothingElse() throws Exception {
    importedWithAPipelineAndTrouble();
    JsonNode after = SampleState.clearRecord( env, ID, "suzy" );
    JsonNode r = record();
    List<String> kept = new ArrayList<>();
    r.path( "pieces" ).fieldNames().forEachRemaining( kept::add );
    assertEquals( List.of( "dataset:" + DATASET, PIPELINE ), kept.stream().sorted().toList() );
    for ( String gone : List.of( "lastStart", "lastChange", "stopped", "failedStarts", "lastFailure", SampleState.RESTORE,
      "waiting" ) ) {
      assertFalse( gone, r.has( gone ) );
    }
    assertEquals( ID, r.path( "id" ).asText() );
    assertEquals( "1.0.0", r.path( "version" ).asText() );
    assertEquals( "ok", after.path( "recordState" ).asText() );
    assertFalse( after.path( "stopped" ).asBoolean() );
    assertTrue( after.path( "restore" ).isNull() );
  }

  @Test
  public void afterAClearTheNextStartImportsAgainAndEditsAreKeptNotOverwritten() throws Exception {
    importedWithAPipelineAndTrouble();
    env.files.remove( SALES );                                                     // deleted: comes back
    env.files.put( STOCK, "my stock".getBytes( StandardCharsets.UTF_8 ) );        // changed: kept as theirs
    SampleState.clearRecord( env, ID, "suzy" );
    List<String> lines = SamplePackages.run( env );
    assertEquals( lines.toString(), 1, lines.size() );
    assertEquals( "sales", new String( env.files.get( SALES ), StandardCharsets.UTF_8 ) );
    assertEquals( "my stock", new String( env.files.get( STOCK ), StandardCharsets.UTF_8 ) );
    assertEquals( "kept user version", record().path( "pieces" ).path( "file:" + STOCK ).path( "how" ).asText() );
    assertEquals( "owned", record().path( "pieces" ).path( "file:" + SALES ).path( "state" ).asText() );
    assertFalse( record().path( "stopped" ).asBoolean( false ) );
  }

  @Test
  public void anUnreadableRecordCanBeClearedWhichRestoreRefuses() throws Exception {
    SamplePackages.run( env );
    env.records.put( ID, "{not json" );
    assertEquals( "unreadable", SampleState.describe( env, ID ).path( "recordState" ).asText() );
    try {
      SampleState.requestRestore( env, ID, "suzy" );
      fail( "restore on a record that can't be read" );
    } catch ( SampleState.NothingToRestore expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "can't be read" ) );
    }
    JsonNode after = SampleState.clearRecord( env, ID, "suzy" );
    assertFalse( env.records.containsKey( ID ) );
    assertEquals( "none", after.path( "recordState" ).asText() );
    // nothing of it could be kept: the next start imports all, and the dataset that is there is the user's
    SamplePackages.run( env );
    assertEquals( "a sample that equals the package's is the package's again", "adopted",
      record().path( "pieces" ).path( "file:" + SALES ).path( "how" ).asText() );
    assertEquals( "kept user version", record().path( "pieces" ).path( "dataset:" + DATASET ).path( "how" ).asText() );
  }

  @Test
  public void aStoppedPackageCanBeClearedAndStartsAgain() throws Exception {
    env.dropOnImport.add( SALES );
    for ( int i = 0; i < SamplePackages.MAX_FAILED_STARTS; i++ ) {
      SamplePackages.run( env );
    }
    assertTrue( record().path( "stopped" ).asBoolean() );
    SampleState.clearRecord( env, ID, "suzy" );
    env.dropOnImport.clear();
    assertTrue( SamplePackages.run( env ).get( 0 ).contains( "imported=" ) );
    assertFalse( record().has( "stopped" ) );
    assertTrue( env.files.containsKey( SALES ) );
  }

  @Test
  public void clearingWritesTheAuditLineWithTheUser() throws Exception {
    SamplePackages.run( env );
    List<String> lines = new ArrayList<>();
    org.apache.logging.log4j.core.LoggerContext ctx =
      (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext( false );
    org.apache.logging.log4j.core.config.LoggerConfig lc = ctx.getConfiguration().getLoggerConfig( SamplesAudit.LOGGER );
    org.apache.logging.log4j.Level level = lc.getLevel();
    org.apache.logging.log4j.core.appender.AbstractAppender appender =
      new org.apache.logging.log4j.core.appender.AbstractAppender( "CWBA-1193-samples", null, null, true,
        org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY ) {
        @Override
        public void append( org.apache.logging.log4j.core.LogEvent event ) {
          if ( SamplesAudit.LOGGER.equals( event.getLoggerName() ) ) {
            lines.add( event.getMessage().getFormattedMessage() );
          }
        }
      };
    appender.start();
    lc.addAppender( appender, org.apache.logging.log4j.Level.INFO, null );
    lc.setLevel( org.apache.logging.log4j.Level.INFO );
    ctx.updateLoggers();
    try {
      SampleState.clearRecord( env, ID, "suzy" );
    } finally {
      lc.removeAppender( appender.getName() );
      lc.setLevel( level );
      ctx.updateLoggers();
      appender.stop();
    }
    assertEquals( lines.toString(), 1, lines.size() );
    assertTrue( lines.get( 0 ), lines.get( 0 ).startsWith( "action=clear-record package=" + ID + " version=1.0.0 user=suzy " ) );
  }

  @Test
  public void nothingToClearWithoutARecordAndNoClearWhileItsBeingRemoved() throws Exception {
    try {
      SampleState.clearRecord( env, ID, "suzy" );
      fail( "no record" );
    } catch ( SampleState.NothingToClear expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "no record" ) );
    }
    SamplePackages.run( env );
    com.fasterxml.jackson.databind.node.ObjectNode r = (com.fasterxml.jackson.databind.node.ObjectNode) record();
    r.put( "removing", true );
    env.records.put( ID, r.toString() );
    try {
      SampleState.clearRecord( env, ID, "suzy" );
      fail( "being removed" );
    } catch ( SampleState.NothingToClear expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "being removed" ) );
    }
    assertTrue( env.records.containsKey( ID ) );
  }

  @Test
  public void anUnknownPackageCantBeCleared() throws Exception {
    try {
      SampleState.clearRecord( env, "samples-other", "suzy" );
      fail( "not installed" );
    } catch ( SampleState.NotFound expected ) {
      // fine
    }
  }

  @Test
  public void theStateSaysWhetherItsRecordIsThere() throws Exception {
    assertEquals( "none", SampleState.describe( env, ID ).path( "recordState" ).asText() );
    SamplePackages.run( env );
    assertEquals( "ok", SampleState.describe( env, ID ).path( "recordState" ).asText() );
    env.records.put( ID, "{\"formatVersion\":99}" );
    assertEquals( "unreadable", SampleState.describe( env, ID ).path( "recordState" ).asText() );
  }
}
