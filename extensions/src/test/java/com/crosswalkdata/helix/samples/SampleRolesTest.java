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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The data roles of a samples package (CWBA-1123), on a package made here and a server held in memory: created once
 * and before the models, an existing role never changed, a user store whose roles are read-only, the upgrade of a
 * role nobody changed, and the removal rules (no members, unchanged, no other package has it, no model stayed).
 */
public class SampleRolesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String ID = "samples-meridian-health";
  private static final List<String> ANALYST = List.of( "org.pentaho.repository.create", "org.pentaho.security.publish" );

  private SamplePackagesTest.Fake env;

  @Before
  public void setUp() throws Exception {
    env = new SamplePackagesTest.Fake();
    install( ID, "1.0.0", roles( "Finance", List.of(), "Regional Analyst", ANALYST ), 2 );
  }

  private static Map<String, List<String>> roles( Object... nameThenPermissions ) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for ( int i = 0; i < nameThenPermissions.length; i += 2 ) {
      @SuppressWarnings( "unchecked" )
      List<String> p = (List<String>) nameThenPermissions[ i + 1 ];
      out.put( (String) nameThenPermissions[ i ], p );
    }
    return out;
  }

  /** A package with the shared group (folder, connection, model, catalog) and the given roles, at that format. */
  private Path install( String id, String version, Map<String, List<String>> roles, int format ) throws Exception {
    Path folder = tmp.getRoot().toPath().resolve( "system" ).resolve( id );
    Path samples = folder.resolve( "samples" );
    Files.createDirectories( samples );
    Map<String, String> sums = new TreeMap<>();
    write( samples, "shared.zip", zip( manifest( entity( FOLDER, true ) + datasource( "Retail" )
      + "<ExportManifestMetadata domainId=\"retail\" file=\"retail.xmi\"/>"
      + "<ExportManifestMondrian file=\"Retail.mondrian.xml\"><catalogName>Retail</catalogName><parameters><entries>"
      + "<entry key=\"DataSource\" value=\"Retail\"/></entries></parameters></ExportManifestMondrian>" ),
      Map.of( "public/Retail/", new byte[0], "retail.xmi", XMI, "Retail.mondrian.xml", SCHEMA ) ), sums );
    StringBuilder rolePieces = new StringBuilder();
    StringBuilder rolesJson = new StringBuilder( "{\"roles\":[" );
    for ( Map.Entry<String, List<String>> r : roles.entrySet() ) {
      rolePieces.append( ",{\"group\":\"roles\",\"kind\":\"role\",\"id\":\"" ).append( r.getKey() )
        .append( "\",\"sha256\":\"" ).append( SamplePackages.permissionsHash( r.getValue() ) ).append( "\"}" );
      if ( rolesJson.charAt( rolesJson.length() - 1 ) != '[' ) {
        rolesJson.append( ',' );
      }
      rolesJson.append( "{\"name\":\"" ).append( r.getKey() ).append( "\",\"permissions\":[" );
      for ( int i = 0; i < r.getValue().size(); i++ ) {
        rolesJson.append( i > 0 ? "," : "" ).append( '"' ).append( r.getValue().get( i ) ).append( '"' );
      }
      rolesJson.append( "]}" );
    }
    rolesJson.append( "]}" );
    if ( !roles.isEmpty() ) {
      write( samples, "roles.json", rolesJson.toString().getBytes( StandardCharsets.UTF_8 ), sums );
    }
    String index = "{\"formatVersion\":" + format + ",\"id\":\"" + id + "\",\"business\":\"Meridian Health\",\"folder\":\""
      + FOLDER + "\",\"groups\":[{\"id\":\"shared\",\"zip\":\"shared.zip\",\"needs\":[]}],\"pieces\":["
      + "{\"group\":\"shared\",\"kind\":\"connection\",\"id\":\"Retail\"},"
      + "{\"group\":\"shared\",\"kind\":\"domain\",\"id\":\"retail\",\"sha256\":\"" + SamplePackages.sha256( XMI ) + "\"},"
      + "{\"group\":\"shared\",\"kind\":\"catalog\",\"id\":\"Retail\",\"sha256\":\"" + SamplePackages.sha256( SCHEMA )
      + "\",\"dataSource\":\"Retail\"}" + rolePieces + "]}";
    write( samples, "samples.json", index.getBytes( StandardCharsets.UTF_8 ), sums );
    env.checksums.put( id, sums );
    env.installed.removeIf( i -> i.id().equals( id ) );
    env.installed.add( new SamplePackages.Installed( id, version, folder ) );
    return folder;
  }

  private JsonNode record( String id ) throws Exception {
    return JSON.readTree( env.records.get( id ) );
  }

  private String how( String role ) throws Exception {
    return record( ID ).path( "pieces" ).path( "role:" + role ).path( "how" ).asText( "" );
  }

  /** The package taken out by the Plugin Manager: its record is there, the package isn't. */
  private List<String> remove() {
    env.installed.clear();
    return SamplePackages.run( env );
  }

  // ------------------------------------------------------------------------------------------------ import

  @Test
  public void missingRolesAreCreatedWithTheirPermissionsBeforeTheModels() throws Exception {
    List<String> lines = SamplePackages.run( env );
    assertEquals( List.of( ID + " 1.0.0: imported=5 adopted=0 kept=0" ), lines );
    assertEquals( List.of(), env.roles.get( "Finance" ) );
    assertEquals( ANALYST, env.roles.get( "Regional Analyst" ) );
    assertEquals( Map.of( "Finance", 0, "Regional Analyst", 0 ), env.zipsBeforeRole );
    assertEquals( "imported", how( "Finance" ) );
    assertEquals( "owned", record( ID ).path( "pieces" ).path( "role:Regional Analyst" ).path( "state" ).asText() );
    assertEquals( "sha256:" + SamplePackages.permissionsHash( ANALYST ),
      record( ID ).path( "pieces" ).path( "role:Regional Analyst" ).path( "stored" ).asText() );
  }

  @Test
  public void rolesAreCreatedOnce() throws Exception {
    SamplePackages.run( env );
    env.roles.put( "Regional Analyst", new ArrayList<>( List.of( "org.pentaho.repository.read" ) ) );   // an admin's change
    env.zipsBeforeRole.clear();
    assertEquals( List.of( ID + " 1.0.0: imported=0 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertTrue( env.zipsBeforeRole.isEmpty() );
    assertEquals( List.of( "org.pentaho.repository.read" ), env.roles.get( "Regional Analyst" ) );
  }

  @Test
  public void anExistingRoleIsNeverChanged() throws Exception {
    env.roles.put( "Finance", new ArrayList<>() );                                  // as the package's: adopted
    env.roles.put( "Regional Analyst", new ArrayList<>( List.of( "org.pentaho.repository.read" ) ) );   // other: kept
    SamplePackages.run( env );
    assertEquals( "adopted", how( "Finance" ) );
    assertEquals( "kept user version", how( "Regional Analyst" ) );
    assertEquals( List.of( "org.pentaho.repository.read" ), env.roles.get( "Regional Analyst" ) );
    assertTrue( env.zipsBeforeRole.isEmpty() );                                     // nothing created
  }

  @Test
  public void aReadOnlyUserStoreKeepsTheRolesAndThePackageGoesOn() throws Exception {
    env.rolesReadOnly = true;
    List<String> lines = SamplePackages.run( env );
    assertEquals( List.of( ID + " 1.0.0: imported=3 adopted=0 kept=2" ), lines );
    assertEquals( "kept: roles are read-only here", how( "Finance" ) );
    assertEquals( 0, record( ID ).path( "failedStarts" ).asInt() );
    assertTrue( env.roles.isEmpty() );
    assertTrue( env.domains.containsKey( "retail" ) );
  }

  @Test
  public void aRolePieceNeedsFormatTwoAndItsRolesJson() throws Exception {
    install( ID, "1.0.0", roles( "Finance", List.of() ), 1 );
    assertTrue( SamplePackages.run( env ).get( 0 ).contains( "has a role piece but format 1" ) );
    assertTrue( env.roles.isEmpty() );
    assertTrue( env.importedZips.isEmpty() );
  }

  @Test
  public void aChangedRolesJsonIsRefused() throws Exception {
    Path folder = install( ID, "1.0.0", roles( "Finance", List.of() ), 2 );
    Files.writeString( folder.resolve( "samples/roles.json" ),
      "{\"roles\":[{\"name\":\"Finance\",\"permissions\":[\"org.pentaho.security.administerSecurity\"]}]}" );
    assertTrue( SamplePackages.run( env ).get( 0 ).contains( "roles.json was changed after the Plugin Manager installed it" ) );
    assertTrue( env.roles.isEmpty() );
  }

  @Test
  public void rolesJsonMustAgreeWithSamplesJson() throws Exception {
    Path folder = install( ID, "1.0.0", roles( "Finance", List.of() ), 2 );
    byte[] other = "{\"roles\":[{\"name\":\"Finance\",\"permissions\":[\"org.pentaho.repository.read\"]}]}"
      .getBytes( StandardCharsets.UTF_8 );
    Files.write( folder.resolve( "samples/roles.json" ), other );
    env.checksums.get( ID ).put( "samples/roles.json", SamplePackages.sha256( other ) );
    assertTrue( SamplePackages.run( env ).get( 0 ).contains( "isn't the one samples.json describes" ) );
    assertTrue( env.roles.isEmpty() );
  }

  @Test
  public void aBadRoleNameOrPermissionIsRefused() throws Exception {
    for ( String bad : List.of( "{\"name\":\"../x\",\"permissions\":[]}", "{\"name\":\"Finance\",\"permissions\":[\"*\"]}" ) ) {
      Path folder = install( ID, "1.0.0", roles( "Finance", List.of() ), 2 );
      byte[] b = ( "{\"roles\":[" + bad + "]}" ).getBytes( StandardCharsets.UTF_8 );
      Files.write( folder.resolve( "samples/roles.json" ), b );
      env.checksums.get( ID ).put( "samples/roles.json", SamplePackages.sha256( b ) );
      env.records.clear();
      String line = SamplePackages.run( env ).get( 0 );
      assertTrue( line, line.contains( "roles.json names the role" ) || line.contains( "the permission '*'" ) );
    }
    assertTrue( env.roles.isEmpty() );
  }

  // ------------------------------------------------------------------------------------------------ upgrade

  @Test
  public void anUpgradeChangesOnlyARoleNobodyChanged() throws Exception {
    install( ID, "1.0.0", roles( "Finance", List.of(), "Regional Analyst", ANALYST ), 2 );
    SamplePackages.run( env );
    env.roles.put( "Finance", new ArrayList<>( List.of( "org.pentaho.repository.read" ) ) );   // edited by an admin
    List<String> wider = List.of( "org.pentaho.repository.create", "org.pentaho.repository.read", "org.pentaho.security.publish" );
    install( ID, "1.1.0", roles( "Finance", List.of( "org.pentaho.scheduler.execute" ), "Regional Analyst", wider ), 2 );
    SamplePackages.run( env );
    assertEquals( wider, env.roles.get( "Regional Analyst" ) );
    assertEquals( "replaced", how( "Regional Analyst" ) );
    assertEquals( List.of( "org.pentaho.repository.read" ), env.roles.get( "Finance" ) );
    assertEquals( "kept user version", how( "Finance" ) );
  }

  @Test
  public void aRoleTheNewVersionDropsGoesAsOnARemoval() throws Exception {
    SamplePackages.run( env );
    install( ID, "1.1.0", roles( "Finance", List.of() ), 2 );
    SamplePackages.run( env );
    assertEquals( List.of( "Regional Analyst" ), env.deletedRoles );
    assertFalse( record( ID ).path( "pieces" ).has( "role:Regional Analyst" ) );
  }

  // ------------------------------------------------------------------------------------------------ removal

  @Test
  public void removalTakesUnchangedRolesNobodyHas() throws Exception {
    SamplePackages.run( env );
    remove();
    assertEquals( List.of( "Finance", "Regional Analyst" ), env.deletedRoles );
    assertFalse( env.records.containsKey( ID ) );
  }

  @Test
  public void aRoleWithMembersOrEditedStays() throws Exception {
    SamplePackages.run( env );
    env.members.put( "Finance", List.of( "suzy" ) );
    env.roles.put( "Regional Analyst", new ArrayList<>( List.of( "org.pentaho.repository.read" ) ) );
    remove();
    assertTrue( env.deletedRoles.isEmpty() );
    assertTrue( env.roles.containsKey( "Finance" ) && env.roles.containsKey( "Regional Analyst" ) );
    assertFalse( env.records.containsKey( ID ) );                                   // no longer the package's
  }

  @Test
  public void aRoleAnotherPackageHasStays() throws Exception {
    SamplePackages.run( env );
    env.records.put( "samples-other", "{\"formatVersion\":1,\"id\":\"samples-other\",\"version\":\"1.0.0\","
      + "\"pieces\":{\"role:Finance\":{\"group\":\"roles\",\"state\":\"owned\",\"stored\":\"x\",\"how\":\"adopted\"}}}" );
    env.turnedOff.add( "samples-other" );                                           // still installed, turned off
    remove();
    assertEquals( List.of( "Regional Analyst" ), env.deletedRoles );
  }

  @Test
  public void theRolesStayWhenAModelOfThePackageStayed() throws Exception {
    SamplePackages.run( env );
    env.files.put( "/public/Other/Uses retail.xanalyzer", "<report model=\"retail\"/>".getBytes( StandardCharsets.UTF_8 ) );
    remove();
    assertTrue( env.domains.containsKey( "retail" ) );
    assertTrue( env.deletedRoles.isEmpty() );
    assertTrue( env.roles.containsKey( "Finance" ) );
  }

  @Test
  public void aPackageWithoutRolesIsFormatOneAsBefore() throws Exception {
    install( ID, "1.0.0", roles(), 1 );
    assertEquals( List.of( ID + " 1.0.0: imported=3 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertTrue( env.roles.isEmpty() );
  }
}
