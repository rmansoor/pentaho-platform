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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The sample datasets of a samples package (CWBA-1126), with data-access's installer held in memory: installed with
 * their package as the first administrator, after their connection; waiting (never failing, never installed twice)
 * without data-access, an administrator or the connection; adopted from data-access's old marker, a deleted one never
 * back; an existing id kept; and the CWBA-1121 upgrade and removal rules.
 */
public class SampleDatasetsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ID = "samples-retail";
  private static final String DATASET = "retail-sales-by-region";

  private SamplePackagesTest.Fake env;
  private SamplePackagesTest.FakeDatasets datasets;

  @Before
  public void setUp() throws Exception {
    env = new SamplePackagesTest.Fake();
    datasets = new SamplePackagesTest.FakeDatasets( env );
    env.datasets = datasets;
    install( "1.0.0", definition( "Retail", "v1" ) );
  }

  private static String definition( String connection, String version ) {
    return "{\"schemaVersion\":1,\"id\":\"" + DATASET + "\",\"name\":\"Retail sales by region " + version
      + "\",\"source\":{\"type\":\"TABLES\",\"connection\":\"" + connection + "\"}}";
  }

  /** The shared group (folder, connection Retail, model, catalog) and one dataset, as the build writes them. */
  private Path install( String version, String datasetJson ) throws Exception {
    Path folder = tmp.getRoot().toPath().resolve( "system" ).resolve( ID );
    Path samples = folder.resolve( "samples" );
    Files.createDirectories( samples.resolve( "datasets" ) );
    Map<String, String> sums = new TreeMap<>();
    write( samples, "shared.zip", zip( manifest( entity( FOLDER, true ) + datasource( "Retail" )
      + "<ExportManifestMetadata domainId=\"retail\" file=\"retail.xmi\"/>"
      + "<ExportManifestMondrian file=\"Retail.mondrian.xml\"><catalogName>Retail</catalogName><parameters><entries>"
      + "<entry key=\"DataSource\" value=\"Retail\"/></entries></parameters></ExportManifestMondrian>" ),
      Map.of( "public/Retail/", new byte[0], "retail.xmi", XMI, "Retail.mondrian.xml", SCHEMA ) ), sums );
    String datasetsField = "";
    if ( datasetJson != null ) {
      byte[] d = datasetJson.getBytes( StandardCharsets.UTF_8 );
      write( samples, "datasets/" + DATASET + ".json", d, sums );
      datasetsField = ",\"datasets\":[{\"id\":\"" + DATASET + "\",\"file\":\"datasets/" + DATASET + ".json\",\"sha256\":\""
        + SamplePackages.sha256( d ) + "\",\"connection\":\"Retail\"}]";
    }
    String index = "{\"formatVersion\":1,\"id\":\"" + ID + "\",\"business\":\"Retail\",\"folder\":\"" + FOLDER + "\","
      + "\"groups\":[{\"id\":\"shared\",\"zip\":\"shared.zip\",\"needs\":[]}],\"pieces\":["
      + "{\"group\":\"shared\",\"kind\":\"connection\",\"id\":\"Retail\"},"
      + "{\"group\":\"shared\",\"kind\":\"domain\",\"id\":\"retail\",\"sha256\":\"" + SamplePackages.sha256( XMI ) + "\"},"
      + "{\"group\":\"shared\",\"kind\":\"catalog\",\"id\":\"Retail\",\"sha256\":\"" + SamplePackages.sha256( SCHEMA )
      + "\",\"dataSource\":\"Retail\"}]" + datasetsField + "}";
    write( samples, "samples.json", index.getBytes( StandardCharsets.UTF_8 ), sums );
    env.checksums.put( ID, sums );
    env.installed.removeIf( i -> i.id().equals( ID ) );
    env.installed.add( new SamplePackages.Installed( ID, version, folder ) );
    return folder;
  }

  private JsonNode record() throws Exception {
    return JSON.readTree( env.records.get( ID ) );
  }

  private JsonNode entry() throws Exception {
    return record().path( "pieces" ).path( "dataset:" + DATASET );
  }

  // ------------------------------------------------------------------------------------------------ install

  @Test
  public void aDatasetArrivesWithItsPackageAsTheFirstAdministratorAfterItsConnection() throws Exception {
    assertEquals( List.of( ID + " 1.0.0: imported=4 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( List.of( DATASET + " as admin" ), datasets.installs );       // "admin" before "Zed", ignoring case
    assertEquals( "imported", entry().path( "how" ).asText() );
    assertEquals( datasets.state( DATASET ).orElseThrow(), entry().path( "stored" ).asText() );   // the server's, not ours
    assertTrue( record().path( "waiting" ).isMissingNode() );
    // once: the next start installs nothing
    SamplePackages.run( env );
    assertEquals( 1, datasets.installs.size() );
  }

  @Test
  public void aPackageWithoutDatasetsBringsNone() throws Exception {
    install( "1.0.0", null );
    SamplePackages.run( env );
    assertTrue( datasets.stored.isEmpty() );
    assertFalse( record().path( "pieces" ).has( "dataset:" + DATASET ) );
  }

  @Test
  public void withoutDataAccessTheDatasetsWaitAndThePackageGoesOn() throws Exception {
    env.datasets = null;                               // an older data-access, whose own installer may be on: never twice
    assertEquals( List.of( ID + " 1.0.0: imported=3 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( "data-access", record().path( "waiting" ).path( "datasets" ).path( 0 ).asText() );
    assertEquals( 0, record().path( "failedStarts" ).asInt() );
    assertFalse( record().path( "pieces" ).has( "dataset:" + DATASET ) );
    // data-access arrives: the next start installs it
    env.datasets = datasets;
    SamplePackages.run( env );
    assertEquals( List.of( DATASET + " as admin" ), datasets.installs );
    assertTrue( record().path( "waiting" ).isMissingNode() );
  }

  @Test
  public void withoutAnAdministratorTheDatasetsWait() throws Exception {
    datasets.admins.clear();
    SamplePackages.run( env );
    assertEquals( "an administrator", record().path( "waiting" ).path( "datasets" ).path( 0 ).asText() );
    assertTrue( datasets.installs.isEmpty() );
    datasets.admins.add( "root" );
    SamplePackages.run( env );
    assertEquals( List.of( DATASET + " as root" ), datasets.installs );
  }

  @Test
  public void aDatasetWhoseConnectionIsntThereWaits() throws Exception {
    install( "1.0.0", definition( "Elsewhere", "v1" ) );
    SamplePackages.run( env );
    assertEquals( "their connection", record().path( "waiting" ).path( "datasets" ).path( 0 ).asText() );
    assertFalse( record().path( "pieces" ).has( "dataset:" + DATASET ) );
    assertEquals( 0, record().path( "failedStarts" ).asInt() );
  }

  @Test
  public void aDatasetOfThatIdThatIsThereIsKeptAsItIs() throws Exception {
    datasets.stored.put( DATASET, "someone's own" );
    SamplePackages.run( env );
    assertEquals( "kept user version", entry().path( "how" ).asText() );
    assertEquals( "someone's own", datasets.stored.get( DATASET ) );
    assertTrue( datasets.installs.isEmpty() );
  }

  @Test
  public void aDeletedDatasetNeverComesBack() throws Exception {
    SamplePackages.run( env );
    datasets.stored.clear();                           // an administrator deleted it
    SamplePackages.run( env );
    install( "1.1.0", definition( "Retail", "v2" ) );   // not after an upgrade either
    SamplePackages.run( env );
    assertEquals( 1, datasets.installs.size() );
    assertTrue( datasets.stored.isEmpty() );
  }

  @Test
  public void aChangedDefinitionIsRefusedAndNothingIsInstalled() throws Exception {
    Path folder = install( "1.0.0", definition( "Retail", "v1" ) );
    Files.writeString( folder.resolve( "samples/datasets/" + DATASET + ".json" ), definition( "Retail", "evil" ) );
    String line = SamplePackages.run( env ).get( 0 );
    assertTrue( line, line.contains( "was changed after the Plugin Manager installed it" ) );
    assertTrue( datasets.installs.isEmpty() );
  }

  @Test
  public void aDefinitionThatIsntTheOneSamplesJsonDescribesIsRefused() throws Exception {
    Path folder = install( "1.0.0", definition( "Retail", "v1" ) );
    byte[] other = definition( "Retail", "other" ).getBytes( StandardCharsets.UTF_8 );
    Files.write( folder.resolve( "samples/datasets/" + DATASET + ".json" ), other );
    env.checksums.get( ID ).put( "samples/datasets/" + DATASET + ".json", SamplePackages.sha256( other ) );
    assertTrue( SamplePackages.run( env ).get( 0 ).contains( "isn't the one samples.json describes" ) );
    assertTrue( datasets.installs.isEmpty() );
  }

  @Test
  public void aDefinitionElsewhereIsRefused() throws Exception {
    Path folder = install( "1.0.0", definition( "Retail", "v1" ) );
    Path index = folder.resolve( "samples/samples.json" );
    byte[] moved = Files.readString( index ).replace( "\"file\":\"datasets/", "\"file\":\"../" ).getBytes( StandardCharsets.UTF_8 );
    Files.write( index, moved );
    env.checksums.get( ID ).put( "samples/samples.json", SamplePackages.sha256( moved ) );
    assertTrue( SamplePackages.run( env ).get( 0 ).contains( "must be samples/datasets/" + DATASET + ".json" ) );
    assertTrue( datasets.installs.isEmpty() );
  }

  // ------------------------------------------------------------------------------------------------ adoption

  @Test
  public void aDatasetTheOldInstallerPutThereIsAdopted() throws Exception {
    datasets.stored.put( DATASET, "installed by data-access's starter" );
    env.oldMarker = "{\"setVersion\":2,\"installed\":{\"" + DATASET + "\":2,\"saas-mrr-by-plan\":1}}";
    SamplePackages.run( env );
    assertEquals( "adopted", entry().path( "how" ).asText() );
    assertEquals( "owned", entry().path( "state" ).asText() );
    assertTrue( datasets.installs.isEmpty() );
  }

  @Test
  public void oneTheOldInstallerPutThereThatWasDeletedNeverComesBack() throws Exception {
    env.oldMarker = "{\"setVersion\":2,\"installed\":{\"" + DATASET + "\":2}}";
    SamplePackages.run( env );
    assertEquals( "kept: deleted before the samples packages", entry().path( "how" ).asText() );
    assertTrue( datasets.installs.isEmpty() );
    SamplePackages.run( env );
    assertTrue( datasets.stored.isEmpty() );
  }

  @Test
  public void aMarkerThatDoesntListItIsANewDataset() throws Exception {
    env.oldMarker = "{\"setVersion\":1,\"installed\":{\"saas-mrr-by-plan\":1}}";   // a server that had set 1 only
    SamplePackages.run( env );
    assertEquals( List.of( DATASET + " as admin" ), datasets.installs );
  }

  // ------------------------------------------------------------------------------------------------ upgrade

  @Test
  public void anUpgradeReplacesADatasetNobodyChanged() throws Exception {
    SamplePackages.run( env );
    install( "1.1.0", definition( "Retail", "v2" ) );
    SamplePackages.run( env );
    assertEquals( List.of( DATASET + " as admin", DATASET + " as admin, replacing" ), datasets.installs );
    assertTrue( datasets.stored.get( DATASET ).contains( "v2" ) );
    assertEquals( "replaced", entry().path( "how" ).asText() );
  }

  @Test
  public void anUpgradeKeepsADatasetSomeoneChanged() throws Exception {
    SamplePackages.run( env );
    datasets.stored.put( DATASET, "edited by an analyst" );
    install( "1.1.0", definition( "Retail", "v2" ) );
    SamplePackages.run( env );
    assertEquals( "edited by an analyst", datasets.stored.get( DATASET ) );
    assertEquals( "kept user version", entry().path( "how" ).asText() );
  }

  // ------------------------------------------------------------------------------------------------ removal

  @Test
  public void removalTakesAnUnchangedDatasetBeforeItsConnection() throws Exception {
    SamplePackages.run( env );
    env.installed.clear();
    SamplePackages.run( env );
    assertEquals( List.of( DATASET ), datasets.deleted );
    assertFalse( env.connections.containsKey( "Retail" ) );
    assertFalse( env.records.containsKey( ID ) );
  }

  @Test
  public void removalKeepsAnEditedDatasetOrOneAFileStillUses() throws Exception {
    SamplePackages.run( env );
    datasets.stored.put( DATASET, "edited" );
    env.installed.clear();
    SamplePackages.run( env );
    assertTrue( datasets.deleted.isEmpty() );

    setUp();
    SamplePackages.run( env );
    datasets.usedBy.put( DATASET, List.of( "/public/Other/Uses it.prpt" ) );
    env.installed.clear();
    String line = SamplePackages.run( env ).get( 0 );
    assertTrue( line, line.contains( "kept=1" ) );        // kept: used by the report, not counted as removed
    assertTrue( datasets.deleted.isEmpty() );
    assertTrue( datasets.stored.containsKey( DATASET ) );
  }

  @Test
  public void withoutDataAccessARemovalWaitsForIt() throws Exception {
    SamplePackages.run( env );
    env.datasets = null;
    env.installed.clear();
    SamplePackages.run( env );
    assertTrue( env.records.containsKey( ID ) );       // "being removed": the rest at a later start
    assertTrue( datasets.stored.containsKey( DATASET ) );
    assertTrue( env.connections.containsKey( "Retail" ) );   // the dataset still uses it: it waits too
    env.datasets = datasets;
    SamplePackages.run( env );
    assertEquals( List.of( DATASET ), datasets.deleted );
  }
}
