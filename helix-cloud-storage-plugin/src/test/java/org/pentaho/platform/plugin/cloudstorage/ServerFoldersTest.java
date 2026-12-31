/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.cloudstorage;

import io.github.rmansoor.vfs.Capability;
import io.github.rmansoor.vfs.VfsProvider;
import io.github.rmansoor.vfs.local.LocalProvider;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.vfs.IVfsConnectionUsage.VfsConnectionUse;
import com.crosswalkdata.platform.util.ServerFolderDenyList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-1080: folders of the server as VFS connections. The operator's {@code vfs.local.roots} is the ceiling, the
 * administrators choose within it, and the server's own folders stay out, as real paths.
 */
public class ServerFoldersTest {

  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  /** The chosen folders as saved: the store stands in for the repository file. */
  private final List<String> saved = new ArrayList<>();
  private final ServerFolders.Store store = new ServerFolders.Store() {
    @Override public List<String> read() {
      return List.copyOf( saved );
    }

    @Override public void write( List<String> folders ) {
      saved.clear();
      saved.addAll( folders );
    }
  };
  private final AtomicReference<String> ceiling = new AtomicReference<>();
  private final AtomicReference<String> user = new AtomicReference<>( "admin" );
  private final Map<String, List<String>> roles = new HashMap<>();
  private final List<String> audit = new ArrayList<>();

  private Path data;
  private Path server;
  private ServerFolders folders;

  @Before
  public void setUp() throws Exception {
    data = tmp.newFolder( "data" ).toPath().toRealPath();
    Files.createDirectories( data.resolve( "sales/2026" ) );
    Files.createDirectories( data.resolve( "hr" ) );
    server = tmp.newFolder( "pentaho-server" ).toPath().toRealPath();
    folders = new ServerFolders( ceiling::get, () -> new ServerFolderDenyList( List.of( server ) ), store );
    roles.put( "admin", List.of( "Administrator" ) );
    roles.put( "suzy", List.of( "Business Analyst" ) );
  }

  @Test
  public void withoutTheOperatorsFoldersNothingIsOfferedAndNothingCanBeChosen() {
    assertEquals( List.of(), folders.ceiling() );
    assertTrue( folders.provider().isEmpty() );
    IllegalArgumentException e = assertThrows( IllegalArgumentException.class, () -> folders.choose( List.of( data.toString() ) ) );
    assertTrue( e.getMessage(), e.getMessage().contains( LocalProvider.ROOTS_PROPERTY ) );
  }

  @Test
  public void anOperatorsFolderThatIsOrHoldsTheServersOwnIsLeftOutOfTheCeiling() throws Exception {
    Path holder = tmp.getRoot().toPath().toRealPath(); // holds both data and the server
    ceiling.set( holder + File.pathSeparator + data + File.pathSeparator + server.resolve( "tomcat" ) );
    assertEquals( List.of( data ), folders.ceiling() );
  }

  @Test
  public void administratorsChooseInsideTheCeilingOnly() throws Exception {
    ceiling.set( data.toString() );
    ServerFolders.View v = folders.choose( List.of( data.resolve( "sales" ).toString(), data.resolve( "sales" ) + "/" ) );
    assertEquals( List.of( data.toString() ), v.allowed );
    assertEquals( "the same folder twice is one", List.of( data.resolve( "sales" ).toString() ), v.chosen );

    Path outside = tmp.newFolder( "elsewhere" ).toPath();
    for ( String bad : List.of( outside.toString(), "relative/path", server.toString(), data.resolve( "missing" ).toString() ) ) {
      IllegalArgumentException e = assertThrows( bad, IllegalArgumentException.class, () -> folders.choose( List.of( bad ) ) );
      assertTrue( e.getMessage(), e.getMessage().startsWith( "'" + bad + "' can't be chosen" ) );
    }
    assertEquals( "a refused choice changes nothing", List.of( data.resolve( "sales" ).toString() ), saved );
  }

  @Test
  public void aSymbolicLinkCantStepOutOfTheCeiling() throws Exception {
    ceiling.set( data.toString() );
    Path outside = tmp.newFolder( "secrets" ).toPath();
    Path link = Files.createSymbolicLink( data.resolve( "shortcut" ), outside );
    assertThrows( IllegalArgumentException.class, () -> folders.choose( List.of( link.toString() ) ) );
    Path intoServer = Files.createSymbolicLink( data.resolve( "into-server" ), server );
    assertThrows( IllegalArgumentException.class, () -> folders.choose( List.of( intoServer.toString() ) ) );
  }

  @Test
  public void aConnectionsFolderMustBeAChosenFolderOrInsideOne() throws Exception {
    ceiling.set( data.toString() );
    folders.choose( List.of( data.resolve( "sales" ).toString() ) );
    assertNull( folders.containerProblem( data.resolve( "sales" ).toString() ) );
    assertNull( folders.containerProblem( data.resolve( "sales/2026" ).toString() ) );
    assertEquals( "must be one of the chosen server folders, or inside one", folders.containerProblem( data.resolve( "hr" ).toString() ) );
    assertEquals( "must be the absolute path of a folder of the server", folders.containerProblem( "sales" ) );
    assertEquals( "isn't a folder of the server", folders.containerProblem( data.resolve( "sales/none" ).toString() ) );
    assertEquals( "is required", folders.containerProblem( " " ) );
  }

  @Test
  public void aFolderNoLongerAllowedDropsOutOfTheChoice() throws Exception {
    ceiling.set( data.toString() );
    folders.choose( List.of( data.resolve( "sales" ).toString() ) );
    assertTrue( folders.provider().isPresent() );
    ceiling.set( tmp.newFolder( "other" ).toString() ); // the operator moved the ceiling
    assertEquals( List.of(), folders.chosen() );
    assertTrue( folders.provider().isEmpty() );
  }

  @Test
  public void theProviderIsTheLibrarysOverTheChosenFolders() throws Exception {
    ceiling.set( data.toString() );
    folders.choose( List.of( data.resolve( "sales" ).toString() ) );
    VfsProvider p = folders.provider().orElseThrow();
    assertEquals( "local", p.type() );
    assertTrue( p.capabilities().contains( Capability.NATIVE_FOLDERS ) );
    // on a network share the claim of an atomic create is dropped
    VfsProvider shared = new ServerFolders.WithoutConditionalCreate( p );
    assertFalse( shared.capabilities().contains( Capability.CONDITIONAL_CREATE ) );
    assertTrue( shared.capabilities().contains( Capability.NATIVE_FOLDERS ) );
  }

  // ----------------------------------------------------------------- through the admin and the service

  private VfsConnectionServiceImpl service;
  private VfsConnectionAdmin admin;

  private void adminAndService() {
    VfsConnectionStore.InMemory connections = new VfsConnectionStore.InMemory();
    TestSecrets secrets = new TestSecrets( "this-server" );
    service = new VfsConnectionServiceImpl( connections, secrets::open, u -> roles.getOrDefault( u, List.of() ), "Administrator",
      type -> "local".equals( type ) ? folders.provider() : Optional.empty(), audit::add );
    VfsConnectionAdmin.Platform platform = new VfsConnectionAdmin.Platform() {
      @Override public boolean canAdminister() {
        return roles.getOrDefault( user.get(), List.of() ).contains( "Administrator" );
      }

      @Override public String currentUser() {
        return user.get();
      }

      @Override public String adminRole() {
        return "Administrator";
      }

      @Override public List<String> reservedNames() {
        return List.of();
      }

      @Override public List<VfsConnectionUse> uses( String connectionId, String connectionName ) {
        return List.of();
      }
    };
    admin = new VfsConnectionAdmin( platform, connections, secrets::seal, service,
      () -> folders.provider().map( List::of ).orElse( List.of() ), audit::add ).withServerFolders( folders );
  }

  private VfsConnectionAdmin.Request local( String name, String container ) {
    VfsConnectionAdmin.Request r = new VfsConnectionAdmin.Request();
    r.name = name;
    r.type = "local";
    r.settings = new LinkedHashMap<>();
    r.secrets = new LinkedHashMap<>();
    r.container = container;
    r.shares = List.of();
    return r;
  }

  @Test
  public void onlyAdministratorsSeeOrChooseTheServerFoldersAndAChoiceIsAudited() throws Exception {
    ceiling.set( data.toString() );
    adminAndService();
    ServerFolders.View v = admin.chooseServerFolders( List.of( data.resolve( "sales" ).toString() ) );
    assertEquals( List.of( data.resolve( "sales" ).toString() ), v.chosen );
    assertTrue( audit.toString(), audit.contains( "vfs-server-folders chosen by=\"admin\" folders=1" )
      || audit.stream().anyMatch( l -> l.startsWith( "vfs-server-folders chosen by=" ) && l.endsWith( " folders=1" ) ) );

    user.set( "suzy" );
    ApiException see = assertThrows( ApiException.class, () -> admin.serverFolders() );
    assertEquals( 403, see.getCode().getStatus() );
    assertThrows( ApiException.class, () -> admin.chooseServerFolders( List.of() ) );
  }

  @Test
  public void aLocalConnectionIsMadeInsideAChosenFolderAndReadsItsFiles() throws Exception {
    ceiling.set( data.toString() );
    adminAndService();
    Files.writeString( data.resolve( "sales/2026/q1.csv" ), "region,amount\nnorth,1\n" );

    ApiException outside = assertThrows( ApiException.class, () -> admin.create( local( "hr", data.resolve( "hr" ).toString() ) ) );
    assertEquals( "type local isn't offered before a folder is chosen", 422, outside.getCode().getStatus() );

    admin.chooseServerFolders( List.of( data.resolve( "sales" ).toString() ) );
    ApiException notChosen = assertThrows( ApiException.class, () -> admin.create( local( "hr", data.resolve( "hr" ).toString() ) ) );
    assertTrue( notChosen.getMessage(), notChosen.getMessage().contains( "must be one of the chosen server folders" ) );

    String id = admin.create( local( "sales", data.resolve( "sales" ).toString() ) ).id;
    assertEquals( "region,amount\nnorth,1\n",
      new String( service.read( "admin", id, "2026/q1.csv" ).readAllBytes(), StandardCharsets.UTF_8 ) );
  }
}
