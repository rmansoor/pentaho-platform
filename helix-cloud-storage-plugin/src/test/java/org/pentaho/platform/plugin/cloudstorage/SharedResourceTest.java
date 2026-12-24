/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.plugin.cloudstorage;

import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-785: the connections shared with the caller, with what each allows, and nothing else about them. */
public class SharedResourceTest {

  private final MemoryProvider memory = new MemoryProvider();
  private final VfsConnectionStore.InMemory store = new VfsConnectionStore.InMemory();
  private final Map<String, List<String>> roles = new HashMap<>();
  private final AtomicReference<String> caller = new AtomicReference<>();
  private TestSecrets secrets;
  private VfsConnectionServiceImpl service;
  private SharedResource resource;

  @Before
  public void setUp() throws Exception {
    secrets = new TestSecrets( "this-server" );
    roles.put( "admin", List.of( "Administrator", "Authenticated" ) );
    roles.put( "suzy", List.of( "Business Analyst", "Authenticated" ) );
    roles.put( "tiffany", List.of( "Power User", "Authenticated" ) );
    roles.put( "olga", List.of( "Report Author", "Authenticated" ) );
    roles.put( "kim", List.of( "Authenticated" ) );
    service = new VfsConnectionServiceImpl( store, secrets::open, u -> roles.getOrDefault( u, List.of() ), "Administrator",
      type -> "mem".equals( type ) ? Optional.of( memory ) : Optional.empty(), line -> { } );
    store.set( List.of(
      connection( "c1", "Sales",
        new VfsConnectionRecord.Share( "role", "Business Analyst", Set.of( "READ" ) ),
        new VfsConnectionRecord.Share( "user", "tiffany", Set.of( "WRITE", "READ" ) ),
        new VfsConnectionRecord.Share( "role", "Report Author", Set.of( "SCHEDULED_OUTPUT" ) ) ),
      connection( "c2", "Payroll", new VfsConnectionRecord.Share( "user", "olga", Set.of( "READ" ) ) ),
      connection( "c3", "Archive" ) ) );
    resource = new SharedResource( caller::get, () -> service );
  }

  private VfsConnectionRecord connection( String id, String name, VfsConnectionRecord.Share... shares ) {
    VfsConnectionRecord c = new VfsConnectionRecord();
    c.setId( id );
    c.setName( name );
    c.setType( "mem" );
    c.setSettings( Map.of( "auth", "keys", "accessKey", "AKIAEXAMPLE", "endpoint", "https://storage.example.com" ) );
    c.setSecrets( Map.of( "secretKey", secrets.seal( id, "secretKey", MemoryProvider.GOOD_SECRET ) ) );
    c.setContainer( "private-bucket" );
    c.setPrefix( "exports" );
    c.setShares( List.of( shares ) );
    return c;
  }

  private String answerFor( String user ) {
    caller.set( user );
    Response r = resource.list();
    assertEquals( 200, r.getStatus() );
    return (String) r.getEntity();
  }

  @Test
  public void aUserSeesOnlyTheConnectionsSharedWithThemAndWhatEachAllows() {
    caller.set( "suzy" );
    assertEquals( List.of( Map.of( "id", "c1", "name", "Sales", "type", "mem", "access", List.of( "READ" ) ) ), resource.shared() );
    caller.set( "tiffany" );
    assertEquals( List.of( Map.of( "id", "c1", "name", "Sales", "type", "mem", "access", List.of( "READ", "WRITE" ) ) ),
      resource.shared() );
    caller.set( "olga" );
    // sorted by name; a direct share and a role share both count
    assertEquals( List.of(
      Map.of( "id", "c2", "name", "Payroll", "type", "mem", "access", List.of( "READ" ) ),
      Map.of( "id", "c1", "name", "Sales", "type", "mem", "access", List.of( "SCHEDULED_OUTPUT" ) ) ), resource.shared() );
  }

  @Test
  public void anotherUserDoesNotSeeConnectionsNotSharedWithThem() {
    String kim = answerFor( "kim" );
    assertEquals( "[ ]", kim.trim() );
    // suzy never sees olga's Payroll, nor the unshared Archive
    String suzy = answerFor( "suzy" );
    assertFalse( suzy, suzy.contains( "Payroll" ) );
    assertFalse( suzy, suzy.contains( "Archive" ) );
  }

  @Test
  public void theAnswerHasNoSettingsBucketsPathsHostsOrSecrets() {
    for ( String user : List.of( "admin", "suzy", "tiffany", "olga" ) ) {
      String body = answerFor( user );
      for ( String leak : List.of( "settings", "secret", "AKIAEXAMPLE", "storage.example.com", "private-bucket", "exports",
        "container", "prefix", "shares", MemoryProvider.GOOD_SECRET ) ) {
        assertFalse( user + " got " + leak + ": " + body, body.contains( leak ) );
      }
    }
  }

  @Test
  public void administratorsSeeEveryConnectionForReading() {
    caller.set( "admin" );
    List<Map<String, Object>> all = resource.shared();
    assertEquals( List.of( "Archive", "Payroll", "Sales" ), all.stream().map( m -> m.get( "name" ) ).toList() );
    assertTrue( all.stream().allMatch( m -> ( (List<?>) m.get( "access" ) ).contains( "READ" ) ) );
  }

  @Test
  public void nobodySignedInOrNoServiceGivesAnEmptyList() {
    caller.set( null );
    assertEquals( List.of(), resource.shared() );
    caller.set( " " );
    assertEquals( List.of(), resource.shared() );
    caller.set( "suzy" );
    assertEquals( List.of(), new SharedResource( caller::get, () -> null ).shared() );
  }
}
