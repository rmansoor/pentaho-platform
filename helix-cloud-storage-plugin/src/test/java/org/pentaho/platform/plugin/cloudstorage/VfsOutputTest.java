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

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.vfs.VfsOutputCheck;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Scheduled output (CWBA-377) after the move into this plugin (CWBA-573): the tests that were data-access's, on the
 * plugin's own service. The word-for-word file is data-access's, unchanged: the move changes no answer.
 */
public class VfsOutputTest {

  private static final Path TEXTS = Path.of( "src/test/resources/org/pentaho/platform/plugin/cloudstorage/scheduled-output-texts.txt" );

  private final MemoryProvider memory = new MemoryProvider();
  private final VfsConnectionStore.InMemory stored = new VfsConnectionStore.InMemory();
  private final AtomicReference<String> user = new AtomicReference<>( "admin" );
  private final Map<String, List<String>> roles = new HashMap<>();
  private final List<String> audit = new ArrayList<>();
  private final TestSecrets secrets = new TestSecrets( "this-server" );
  private VfsConnectionServiceImpl service;
  private VfsConnectionAdmin admin;

  private void drop( String key, String text, String modified ) {
    memory.objects.put( key, text.getBytes( StandardCharsets.UTF_8 ) );
    memory.modified.put( key, java.time.Instant.parse( modified ) );
  }

  @Before
  public void setUp() {
    drop( "data/exports/sales/sales-2026-12-01.csv", "region,amount\nEast,10\n", "2026-12-01T06:00:00Z" );
    drop( "data/exports/sales/sales-2026-12-02.csv", "region,amount\nEast,10\nWest,20\n", "2026-12-02T06:00:00Z" );
    drop( "data/private/payroll.csv", "region,amount\nSecret,1\n", "2026-12-02T06:00:00Z" );
    roles.put( "admin", List.of( "Administrator" ) );
    roles.put( "suzy", List.of( "Business Analyst", "Authenticated" ) );
    roles.put( "tiffany", List.of( "Power User", "Authenticated" ) );
    service = new VfsConnectionServiceImpl( stored, secrets::open, u -> roles.getOrDefault( u, List.of() ), "Administrator",
      type -> "mem".equals( type ) ? Optional.of( memory ) : Optional.empty(), audit::add );
    admin = new VfsConnectionAdmin( new VfsConnectionAdmin.Platform() {
      @Override
      public boolean canAdminister() {
        return isAdmin();
      }

      @Override
      public String currentUser() {
        return user.get();
      }

      @Override
      public String adminRole() {
        return "Administrator";
      }

      @Override
      public List<String> reservedNames() {
        return List.of( "etl" );
      }

      @Override
      public List<org.pentaho.platform.api.vfs.IVfsConnectionUsage.VfsConnectionUse> uses( String id, String name ) {
        return List.of();
      }
    }, stored, secrets::seal, service, () -> List.of( memory ), audit::add )
      .withPrincipals( () -> List.of( "Administrator", "Business Analyst", "Power User", "Report Author" ),
        () -> List.of( "suzy", "tiffany", "pat" ) );
  }

  private boolean isAdmin() {
    return roles.getOrDefault( user.get(), List.of() ).contains( "Administrator" );
  }

  /** As the server builds it for each call. */
  private VfsOutput output() {
    return new VfsOutput( user::get, () -> service, id -> stored.byId( id ).map( c -> new VfsOutput.Place( c.getName(),
      c.getContainer(), c.getPrefix() ) ), this::isAdmin, service::refused );
  }

  private static VfsConnectionAdmin.ShareView share( String kind, String name, String... access ) {
    VfsConnectionAdmin.ShareView s = new VfsConnectionAdmin.ShareView();
    s.kind = kind;
    s.name = name;
    s.access = Set.of( access );
    return s;
  }

  private VfsConnectionAdmin.Request mem( String name, VfsConnectionAdmin.ShareView... shares ) {
    VfsConnectionAdmin.Request r = new VfsConnectionAdmin.Request();
    r.name = name;
    r.type = "mem";
    r.settings = new LinkedHashMap<>( Map.of( "auth", "keys", "accessKey", "AKIAEXAMPLE", "region", "us-east-1" ) );
    r.secrets = new LinkedHashMap<>( Map.of( "secretKey", MemoryProvider.GOOD_SECRET ) );
    r.container = "data";
    r.prefix = "exports";
    r.shares = List.of( shares );
    return r;
  }

  private static ApiException refused( Runnable r ) {
    try {
      r.run();
    } catch ( ApiException e ) {
      return e;
    }
    fail( "expected a refusal" );
    return null;
  }

  private static String shown( ApiException e ) {
    return e.getCode().getStatus() + "|" + e.getCode() + "|" + e.getPath() + "|" + e.getProblems() + "|" + e.getMessage();
  }

  @Test
  public void scheduledOutputGoesOnlyWhereSharedForOutputAndUnderTheRoot() throws Exception {
    roles.put( "pat", List.of( "Business Analyst" ) );
    roles.put( "suzy", List.of( "Power User" ) );
    VfsConnectionAdmin.AdminView v = admin.create( mem( "Reports bucket", share( "role", "Business Analyst", "READ" ) ) );
    VfsOutput cloud = output();
    assertEquals( "read only", VfsOutputCheck.OUTPUT_NOT_ALLOWED, cloud.checkOutput( v.id, "reports/daily", "pat" ) );
    VfsConnectionAdmin.Request allow = new VfsConnectionAdmin.Request();
    allow.shares = List.of( share( "role", "Business Analyst", "READ", "SCHEDULED_OUTPUT" ) );
    admin.update( v.id, allow );
    assertEquals( VfsOutputCheck.OK, cloud.checkOutput( v.id, "reports/daily", "pat" ) );
    assertEquals( VfsOutputCheck.OK, cloud.checkOutput( v.id, "", "pat" ) );
    assertEquals( VfsOutputCheck.NOT_SHARED, cloud.checkOutput( v.id, "reports", "suzy" ) );
    assertEquals( "the same as not shared (CWBA-422)", VfsOutputCheck.NOT_SHARED, cloud.checkOutput( "nope", "reports", "pat" ) );
    for ( String bad : List.of( "../up", "/abs", "a\\b", "a/%2e%2e", "${x}" ) ) {
      assertEquals( bad, VfsOutputCheck.BAD_PATH, cloud.checkOutput( v.id, bad, "pat" ) );
    }

    // what the schedule dialog lists: for the caller; another owner only for administrators
    user.set( "pat" );
    assertEquals( List.of( "Reports bucket" ), output().outputTargets( null ).stream().map( t -> t.name ).collect( Collectors.toList() ) );
    assertEquals( "forbidden", refused( () -> output().outputTargets( "suzy" ) ).getCode().name().toLowerCase() );
    user.set( "suzy" );
    assertTrue( output().outputTargets( null ).isEmpty() );
    assertEquals( "id", refused( () -> output().outputFolders( v.id, "", null ) ).getPath() );
    user.set( "admin" );
    assertEquals( 1, output().outputTargets( "pat" ).size() );

    // a run writes under the root, never replaces unless asked, and is checked again each time
    Path out = Files.createTempFile( "report", ".pdf" );
    Files.writeString( out, "%PDF-1.7 one" );
    CloudOutput.Written w = output().writeOutput( v.id, "reports/daily/sales.pdf", "pat", "Daily sales", out, false );
    assertEquals( "reports/daily/sales.pdf", w.key );
    assertEquals( "%PDF-1.7 one", new String( memory.objects.get( "data/exports/reports/daily/sales.pdf" ), StandardCharsets.UTF_8 ) );
    assertThrows( CloudOutput.AlreadyExists.class, () -> output().writeOutput( v.id, "reports/daily/sales.pdf", "pat", "Daily sales", out, false ) );
    Files.writeString( out, "%PDF-1.7 two" );
    output().writeOutput( v.id, "reports/daily/sales.pdf", "pat", "Daily sales", out, true );
    assertEquals( "%PDF-1.7 two", new String( memory.objects.get( "data/exports/reports/daily/sales.pdf" ), StandardCharsets.UTF_8 ) );
    assertThrows( IOException.class, () -> output().writeOutput( v.id, "../escape.pdf", "pat", "Daily sales", out, true ) );
    assertFalse( memory.objects.containsKey( "data/escape.pdf" ) );

    // through the platform's hook: the stream uploads on close; an existing object is refused up front
    CloudOutputTarget target =
      new CloudOutputTarget( () -> output() );
    assertEquals( "OK", target.check( v.id, "reports/daily", "pat" ).name() );
    assertEquals( "Reports bucket", target.describe( v.id ) );
    try ( java.io.OutputStream o = target.open( v.id, "reports/daily/stream.csv", "pat", "Daily sales", false ) ) {
      o.write( "a,b\n1,2\n".getBytes( StandardCharsets.UTF_8 ) );
    }
    assertEquals( "a,b\n1,2\n", new String( memory.objects.get( "data/exports/reports/daily/stream.csv" ), StandardCharsets.UTF_8 ) );
    assertThrows( java.nio.file.FileAlreadyExistsException.class, () -> target.open( v.id, "reports/daily/stream.csv", "pat", "Daily sales", false ) );

    // revoked: the next run fails with the reason and writes nothing
    roles.put( "pat", List.of() );
    IOException revoked = assertThrows( IOException.class, () -> target.open( v.id, "reports/daily/later.pdf", "pat", "Daily sales", true ).close() );
    assertEquals( ConnectionRefusal.forOutput( "pat" ), revoked.getMessage() );
    assertFalse( memory.objects.containsKey( "data/exports/reports/daily/later.pdf" ) );
    assertEquals( "application/pdf", VfsOutput.contentType( "x.PDF" ) );
    assertEquals( "application/octet-stream", VfsOutput.contentType( "x" ) );
    Files.deleteIfExists( out );
  }

  @Test
  public void scheduledOutputAnswersTheSameForAnIdThatIsGoneAndOneThatIsntShared() throws Exception {
    roles.put( "pat", List.of( "Business Analyst" ) );
    VfsConnectionAdmin.AdminView secret = admin.create( mem( "Board reports" ) );   // shared with nobody
    CloudOutputTarget target =
      new CloudOutputTarget( () -> output() );
    user.set( "pat" );
    audit.clear();
    String[] unshared = { target.check( secret.id, "x", "pat" ).name(), String.valueOf( target.describe( secret.id ) ),
      shown( refused( () -> output().outputFolders( secret.id, "", null ) ) ),
      output().outputMessage( output().checkOutput( secret.id, "x", "pat" ), secret.id, "pat" ) };
    String[] gone = { target.check( "no-such-id", "x", "pat" ).name(), String.valueOf( target.describe( "no-such-id" ) ),
      shown( refused( () -> output().outputFolders( "no-such-id", "", null ) ) ),
      output().outputMessage( output().checkOutput( "no-such-id", "x", "pat" ), "no-such-id", "pat" ) };
    assertEquals( List.of( unshared ), List.of( gone ) );
    assertEquals( "NOT_SHARED", unshared[ 0 ] );
    assertEquals( "no name for an id the user may not use: the platform puts it in its messages", "null", unshared[ 1 ] );
    assertFalse( unshared[ 2 ], unshared[ 2 ].contains( "Board reports" ) );
    assertTrue( audit.toString(), audit.stream().anyMatch( l -> l.contains( "id=\"no-such-id\"" ) && l.endsWith( "refused NOT_FOUND" ) ) );
    assertTrue( audit.toString(), audit.stream().anyMatch( l -> l.contains( "name=\"Board reports\"" ) && l.endsWith( "refused FORBIDDEN" ) ) );

    // someone who may use it still gets its name
    user.set( "admin" );
    assertEquals( "Board reports", target.describe( secret.id ) );
  }

  /** A call's answer as one line: its value, or the refusal's status, code, path, problems and message. */
  private String answer( java.util.concurrent.Callable<Object> call ) {
    try {
      Object o = call.call();
      if ( o instanceof CloudOutput.Written ) {
        return "= written " + ( (CloudOutput.Written) o ).key + " " + ( (CloudOutput.Written) o ).size;
      }
      return "= " + ( o instanceof String || o instanceof Boolean || o == null ? String.valueOf( o )
        : ConnectionsResource.MAPPER.writeValueAsString( o ) );
    } catch ( ApiException e ) {
      return "! " + shown( e );
    } catch ( Exception e ) {
      return "! " + e.getClass().getSimpleName() + "|" + e.getMessage();
    }
  }

  @Test
  public void scheduledOutputAnswersWordForWordAsBefore() throws Exception {
    roles.put( "pat", List.of( "Business Analyst" ) );
    roles.put( "olga", List.of( "Report Author" ) );
    VfsConnectionAdmin.AdminView v = admin.create( mem( "Reports bucket", share( "role", "Business Analyst", "READ",
      "SCHEDULED_OUTPUT" ), share( "role", "Report Author", "READ" ) ) );
    VfsConnectionAdmin.AdminView hidden = admin.create( mem( "Board reports" ) );   // shared with nobody
    CloudOutputTarget target =
      new CloudOutputTarget( () -> output() );
    Path out = Files.createTempFile( "report", ".pdf" );
    Files.writeString( out, "%PDF-1.7" );
    List<String> lines = new java.util.ArrayList<>();
    java.util.function.BiConsumer<String, String> add = ( what, answer ) -> {
      lines.add( what + " " + answer );
      for ( String a : audit ) {
        lines.add( "    audit " + a );
      }
      audit.clear();
    };
    audit.clear();

    String[] ids = { v.id, hidden.id, "no-such-id" };
    String[] users = { "pat", "olga", "suzy", "admin" };
    for ( String caller : users ) {
      user.set( caller );
      add.accept( caller + " targets", answer( () -> output().outputTargets( null ) ) );
      add.accept( caller + " targets of pat", answer( () -> output().outputTargets( "pat" ) ) );
      for ( String id : ids ) {
        add.accept( caller + " describe " + id, answer( () -> target.describe( id ) ) );
        for ( String folder : new String[] { "", "reports", "../up", null } ) {
          add.accept( caller + " folders " + id + " " + folder, answer( () -> output().outputFolders( id, folder, null ) ) );
        }
        add.accept( caller + " folders of pat " + id, answer( () -> output().outputFolders( id, "", "pat" ) ) );
      }
    }
    user.set( "pat" );
    for ( String runAs : users ) {
      for ( String id : ids ) {
        for ( String folder : new String[] { "reports", "../up" } ) {
          add.accept( "check " + runAs + " " + id + " " + folder, answer( () -> target.check( id, folder, runAs ).name() ) );
          add.accept( "message " + runAs + " " + id + " " + folder, answer( () -> output().outputMessage(
            output().checkOutput( id, folder, runAs ), id, runAs ) ) );
        }
        for ( String key : new String[] { "reports/a.pdf", "../up/a.pdf", "/abs.pdf", "reports/" } ) {
          add.accept( "exists " + runAs + " " + id + " " + key, answer( () -> output().outputExists( id, key, runAs ) ) );
          add.accept( "write " + runAs + " " + id + " " + key, answer( () -> output().writeOutput( id, key, runAs, "Daily", out,
            false ) ) );
          add.accept( "open " + runAs + " " + id + " " + key, answer( () -> {
            target.open( id, key, runAs, "Daily", false ).close();
            return "closed";
          } ) );
        }
      }
    }
    // a folder not there yet, a missing bucket, a store that is down; a failed write
    memory.listFailure = new io.github.rmansoor.vfs.VfsException.NotFound( "Gone." );
    add.accept( "folders, no folder yet", answer( () -> output().outputFolders( v.id, "reports/daily", null ) ) );
    memory.listFailure = new io.github.rmansoor.vfs.VfsException.NotFound( "The bucket does not exist.",
      io.github.rmansoor.vfs.VfsException.NotFound.Missing.CONTAINER );
    add.accept( "folders, no bucket", answer( () -> output().outputFolders( v.id, "reports/daily", null ) ) );
    memory.listFailure = new io.github.rmansoor.vfs.VfsException.Unavailable( "The store is down." );
    add.accept( "folders, store down", answer( () -> output().outputFolders( v.id, "", null ) ) );
    memory.listFailure = null;
    memory.writeFailure = new io.github.rmansoor.vfs.VfsException.Unavailable( "The store is down." );
    add.accept( "write, store down", answer( () -> output().writeOutput( v.id, "reports/b.pdf", "pat", "Daily", out, true ) ) );
    add.accept( "open, store down", answer( () -> {
      target.open( v.id, "reports/c.pdf", "pat", "Daily", true ).close();
      return "closed";
    } ) );
    memory.writeFailure = null;
    // already there; overwriting
    add.accept( "write again", answer( () -> output().writeOutput( v.id, "reports/a.pdf", "pat", "Daily", out, false ) ) );
    add.accept( "open again", answer( () -> target.open( v.id, "reports/a.pdf", "pat", "Daily", false ) ) );
    add.accept( "overwrite", answer( () -> output().writeOutput( v.id, "reports/a.pdf", "pat", "Daily", out, true ) ) );
    // the share is taken away: the next run
    roles.put( "pat", List.of() );
    add.accept( "revoked write", answer( () -> output().writeOutput( v.id, "reports/d.pdf", "pat", "Daily", out, true ) ) );
    add.accept( "revoked open", answer( () -> {
      target.open( v.id, "reports/d.pdf", "pat", "Daily", true ).close();
      return "closed";
    } ) );
    for ( String n : new String[] { "a.PDF", "b.csv", "c.html", "d.htm", "e.txt", "f.xml", "g.json", "h.xlsx", "i.xls", "j.rtf", "k.zip",
      "l.png", "m", "n.docx" } ) {
      Files.writeString( out, n );
      roles.put( "pat", List.of( "Business Analyst" ) );
      output().writeOutput( v.id, "types/" + n, "pat", "Daily", out, true );
      lines.add( "content type " + n + " " + memory.contentTypes.get( "data/exports/types/" + n ) );
      audit.clear();
    }
    Files.deleteIfExists( out );

    String got = String.join( "\n", lines ).replace( v.id, "<reports>" ).replace( hidden.id, "<board>" ) + "\n";
    // condition (b): no audit line carries a connection's settings or secrets, only its id, name, path and the reason
    for ( String l : lines ) {
      if ( l.trim().startsWith( "audit" ) ) {
        for ( String never : List.of( "AKIAEXAMPLE", MemoryProvider.GOOD_SECRET, "us-east-1", "secretKey", "accessKey", "region" ) ) {
          assertFalse( l, l.contains( never ) );
        }
      }
    }
    if ( Boolean.getBoolean( "texts.update" ) ) {
      Files.writeString( TEXTS, got );
    }
    assertEquals( Files.readString( TEXTS ), got );
  }
}
