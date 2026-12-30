/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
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
 * {@code GET /api/system/sample-packages} (CWBA-1123): administrators only; the installed packages' sample users, names
 * and roles only; a package whose samples.json was changed after the install is left out.
 */
public class SamplePackagesResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  private SamplePackagesTest.Fake env;

  @Before
  public void setUp() {
    env = new SamplePackagesTest.Fake();
  }

  private Path install( String id, String business, String users ) throws Exception {
    Path folder = tmp.getRoot().toPath().resolve( "system" ).resolve( id );
    Path samples = folder.resolve( "samples" );
    Files.createDirectories( samples );
    Map<String, String> sums = new TreeMap<>();
    String index = "{\"formatVersion\":1,\"id\":\"" + id + "\",\"business\":\"" + business + "\",\"folder\":\"/public/" + business
      + "\",\"sampleUsers\":" + users + ",\"groups\":[],\"pieces\":[]}";
    SamplePackagesTest.write( samples, "samples.json", index.getBytes( StandardCharsets.UTF_8 ), sums );
    env.checksums.put( id, sums );
    env.installed.add( new SamplePackages.Installed( id, "1.0.0", folder ) );
    return folder;
  }

  private JsonNode get( boolean admin ) throws Exception {
    Response r = new SamplePackagesResource( () -> admin, () -> SamplePackages.offers( env ) ).list();
    if ( r.getStatus() != 200 ) {
      return JSON.createObjectNode().put( "status", r.getStatus() );
    }
    return JSON.readTree( (String) r.getEntity() );
  }

  @Test
  public void anyoneButAnAdministratorGets403() throws Exception {
    install( "samples-retail", "Retail", "[{\"name\":\"viewer\",\"roles\":[]}]" );
    assertEquals( 403, get( false ).path( "status" ).asInt() );
  }

  @Test
  public void noPackageNoSampleUsers() throws Exception {
    assertEquals( 0, get( true ).path( "packages" ).size() );
  }

  @Test
  public void eachInstalledPackageWithItsUsersNamesAndRolesOnly() throws Exception {
    install( "samples-meridian-health", "Meridian Health", "[{\"name\":\"power\",\"roles\":[\"Power User\","
      + "\"Regional Manager West\"]},{\"name\":\"regional\",\"roles\":[\"Regional Analyst\"]},{\"name\":\"viewer\",\"roles\":[]}]" );
    install( "samples-flowboard-saas", "Flowboard SaaS", "[{\"name\":\"power\",\"roles\":[\"Power User\"]}]" );
    install( "samples-retail", "Retail", "[{\"name\":\"viewer\",\"roles\":[]}]" );
    JsonNode out = get( true );
    assertEquals( 3, out.path( "packages" ).size() );
    JsonNode meridian = out.path( "packages" ).get( 0 );
    assertEquals( "samples-meridian-health", meridian.path( "id" ).asText() );
    assertEquals( "Meridian Health", meridian.path( "business" ).asText() );
    assertEquals( "1.0.0", meridian.path( "version" ).asText() );
    assertEquals( "[\"Power User\",\"Regional Manager West\"]", meridian.path( "sampleUsers" ).get( 0 ).path( "roles" ).toString() );
    assertEquals( "[]", meridian.path( "sampleUsers" ).get( 2 ).path( "roles" ).toString() );
    // nothing else: no password, no path, no folder
    for ( JsonNode p : out.path( "packages" ) ) {
      assertEquals( List.of( "id", "version", "business", "sampleUsers" ), fieldNames( p ) );
      for ( JsonNode u : p.path( "sampleUsers" ) ) {
        assertEquals( List.of( "name", "roles" ), fieldNames( u ) );
      }
    }
    assertFalse( out.toString().contains( tmp.getRoot().toString() ) );
  }

  @Test
  public void aPasswordOrABadNameInSamplesJsonNeverComesOut() throws Exception {
    install( "samples-retail", "Retail", "[{\"name\":\"viewer\",\"roles\":[],\"password\":\"secret-1\"},"
      + "{\"name\":\"../x\",\"roles\":[]},{\"name\":\"author\",\"roles\":[\"Report Author\",\"*\"]}]" );
    JsonNode out = get( true );
    assertFalse( out.toString().contains( "secret-1" ) );
    assertEquals( 2, out.path( "packages" ).get( 0 ).path( "sampleUsers" ).size() );
    assertEquals( "[\"Report Author\"]", out.path( "packages" ).get( 0 ).path( "sampleUsers" ).get( 1 ).path( "roles" ).toString() );
  }

  @Test
  public void aSamplesJsonChangedAfterTheInstallIsLeftOut() throws Exception {
    Path folder = install( "samples-retail", "Retail", "[{\"name\":\"viewer\",\"roles\":[]}]" );
    install( "samples-flowboard-saas", "Flowboard SaaS", "[{\"name\":\"viewer\",\"roles\":[]}]" );
    Files.writeString( folder.resolve( "samples/samples.json" ), "{\"sampleUsers\":[{\"name\":\"evil\",\"roles\":[\"Administrator\"]}]}" );
    JsonNode out = get( true );
    assertEquals( 1, out.path( "packages" ).size() );
    assertEquals( "samples-flowboard-saas", out.path( "packages" ).get( 0 ).path( "id" ).asText() );
  }

  @Test
  public void aListThatFailsIs503() {
    Response r = new SamplePackagesResource( () -> true, () -> {
      throw new java.io.IOException( "no system folder" );
    } ).list();
    assertEquals( 503, r.getStatus() );
    assertTrue( r.getEntity() == null );
  }

  private static List<String> fieldNames( JsonNode n ) {
    List<String> out = new java.util.ArrayList<>();
    n.fieldNames().forEachRemaining( out::add );
    return out;
  }
}
