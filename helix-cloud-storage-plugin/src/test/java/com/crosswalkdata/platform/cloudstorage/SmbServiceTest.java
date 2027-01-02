/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.cloudstorage;

import io.github.rmansoor.vfs.VfsProvider;
import io.github.rmansoor.vfs.VfsProviders;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.platform.api.vfs.VfsConnectionException;
import org.pentaho.platform.api.vfs.VfsEntryInfo;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * CWBA-1046 end to end in the plugin: an administrator makes an SMB connection to a real Samba share (the image the
 * library's tests use, pinned by digest, the share hardened with {@code follow symlinks = no} and
 * {@code wide links = no}), and the VFS connections service uses it with each user's shares: read, write and scheduled
 * output, as datasets, reports and pipeline runs (on the server and through run grants) call it. Skipped without
 * Docker, unless {@code -Dhelix.emulators.required=true}.
 * <p>
 * The account's password is made up for each run; it is a test value only.
 */
public class SmbServiceTest {

  static final String IMAGE = "ghcr.io/servercontainers/samba@sha256:8de9da6e58266c851fdd8bf8fa970203805d473d61ff8cbff4abd01e6683222e";
  private static final String USER = "helix";
  private static final String SHARE = "data";
  private static final String PASSWORD = UUID.randomUUID().toString();
  private static final String CSV = "region,amount\nnorth,10\nsouth,20\n";

  private static GenericContainer<?> samba;

  private final VfsConnectionStore.InMemory store = new VfsConnectionStore.InMemory();
  private final List<String> audit = new CopyOnWriteArrayList<>();
  private VfsConnectionServiceImpl service;
  private VfsConnectionAdmin admin;
  private String id;

  @BeforeClass
  public static void start() throws Exception {
    boolean docker;
    try {
      docker = DockerClientFactory.instance().isDockerAvailable();
    } catch ( RuntimeException e ) {
      docker = false;
    }
    if ( Boolean.getBoolean( "helix.emulators.required" ) && !docker ) {
      throw new IllegalStateException( "Docker is required (helix.emulators.required=true) and is not available." );
    }
    assumeTrue( "Docker is not available: the Samba tests are skipped.", docker );
    samba = new GenericContainer<>( DockerImageName.parse( IMAGE ) )
      .withEnv( "ACCOUNT_" + USER, PASSWORD )
      .withEnv( "UID_" + USER, "1000" )
      .withEnv( "AVAHI_DISABLE", "1" )
      .withEnv( "WSDD2_DISABLE", "1" )
      .withEnv( "NETBIOS_DISABLE", "1" )
      .withEnv( "DISABLE_FRUIT_DEFAULTS", "1" )
      .withEnv( "SAMBA_VOLUME_CONFIG_" + SHARE, "[" + SHARE + "]; path = /shares/" + SHARE + "; valid users = " + USER
        + "; guest ok = no; read only = no; browseable = yes; follow symlinks = no; wide links = no" )
      .withCreateContainerCmdModifier( cmd -> cmd.getHostConfig()
        .withTmpFs( Map.of( "/shares/" + SHARE, "rw,uid=1000,gid=1000,mode=0777" ) ) )
      .withExposedPorts( 445 )
      .waitingFor( Wait.forLogMessage( ".*smbd version .* started.*", 1 ).withStartupTimeout( Duration.ofMinutes( 3 ) ) );
    samba.start();
    // a folder in the share with a link in it that leads out of the share (what the share's settings must refuse)
    samba.execInContainer( "sh", "-c", "mkdir -p /shares/data/finance && ln -s /etc /shares/data/finance/outside"
      + " && chown -R 1000:1000 /shares/data/finance" );
  }

  @AfterClass
  public static void stop() {
    if ( samba != null ) {
      samba.stop();
    }
  }

  @Before
  public void setUp() throws Exception {
    List<VfsProvider> providers = new ArrayList<>( VfsProviders.load( getClass().getClassLoader() ) );
    TestSecrets secrets = new TestSecrets( "this-server" );
    Map<String, List<String>> roles = Map.of( "reader", List.of( "Business Analyst" ), "writer", List.of(), "stranger", List.of() );
    service = new VfsConnectionServiceImpl( store, secrets::open, u -> roles.getOrDefault( u, List.of() ), "Administrator",
      type -> providers.stream().filter( p -> p.type().equals( type ) ).findFirst(), audit::add );
    admin = new VfsConnectionAdmin( new VfsConnectionAdmin.Platform() {
      @Override
      public boolean canAdminister() {
        return true;
      }

      @Override
      public String currentUser() {
        return "admin";
      }

      @Override
      public String adminRole() {
        return "Administrator";
      }

      @Override
      public List<String> reservedNames() {
        return List.of();
      }

      @Override
      public List<org.pentaho.platform.api.vfs.IVfsConnectionUsage.VfsConnectionUse> uses( String cid, String name ) {
        return List.of();
      }
    }, store, secrets::seal, service, () -> providers, audit::add );

    VfsConnectionAdmin.Request r = request( PASSWORD );
    r.name = "finance-share";
    r.shares = List.of( share( "role", "Business Analyst", "READ" ), share( "user", "writer", "READ", "WRITE", "SCHEDULED_OUTPUT" ) );
    assertNull( "the test connection works", admin.test( null, r ) );
    id = admin.create( r ).id;
    awaitReady();
  }

  private static VfsConnectionAdmin.Request request( String password ) {
    VfsConnectionAdmin.Request r = new VfsConnectionAdmin.Request();
    r.type = "smb";
    r.container = "//" + samba.getHost() + "/" + SHARE;
    r.prefix = "finance";
    r.settings.put( "port", Integer.toString( samba.getMappedPort( 445 ) ) );
    r.settings.put( "username", USER );
    r.secrets.put( "password", password );
    return r;
  }

  private static VfsConnectionAdmin.ShareView share( String kind, String name, String... access ) {
    VfsConnectionAdmin.ShareView s = new VfsConnectionAdmin.ShareView();
    s.kind = kind;
    s.name = name;
    s.access.addAll( Set.of( access ) );
    return s;
  }

  /** smbd logs "started" before it takes connections, and Docker's port proxy resets them meanwhile. */
  private void awaitReady() throws Exception {
    long end = System.nanoTime() + Duration.ofSeconds( 90 ).toNanos();
    while ( true ) {
      try {
        service.list( "writer", id, "", null, 10, null );
        return;
      } catch ( VfsConnectionException e ) {
        if ( System.nanoTime() > end ) {
          throw e;
        }
        Thread.sleep( 500 );
      }
    }
  }

  private static ByteArrayInputStream bytes( String s ) {
    return new ByteArrayInputStream( s.getBytes( StandardCharsets.UTF_8 ) );
  }

  private String read( String user, String path ) throws Exception {
    try ( InputStream in = service.read( user, id, path ) ) {
      return new String( in.readAllBytes(), StandardCharsets.UTF_8 );
    }
  }

  @Test
  public void eachUserUsesTheShareWithTheirOwnShares() throws Exception {
    VfsEntryInfo written = service.write( "writer", id, "2026/q1.csv", bytes( CSV ), CSV.length(), "text/csv", false );
    assertEquals( CSV.length(), written.size() );
    assertEquals( "the file is in the share's folder", CSV,
      samba.execInContainer( "cat", "/shares/data/finance/2026/q1.csv" ).getStdout() );

    // a dataset's reader: lists and reads, can't write
    assertEquals( CSV, read( "reader", "2026/q1.csv" ) );
    assertTrue( service.list( "reader", id, "2026", null, 100, null ).entries().stream().anyMatch( e -> e.path().endsWith( "q1.csv" ) ) );
    VfsConnectionException refused = assertThrows( VfsConnectionException.class,
      () -> service.write( "reader", id, "2026/q2.csv", bytes( CSV ), CSV.length(), "text/csv", true ) );
    assertEquals( VfsConnectionException.Kind.FORBIDDEN, refused.getKind() );
    // someone it isn't shared with doesn't see it
    assertTrue( service.usable( "stranger", null ).isEmpty() );
    assertTrue( service.find( "reader", "finance-share" ).isPresent() );

    // create-only refuses a taken name; scheduled output writes a report
    assertEquals( VfsConnectionException.Kind.ALREADY_EXISTS, assertThrows( VfsConnectionException.class,
      () -> service.write( "writer", id, "2026/q1.csv", bytes( CSV ), CSV.length(), "text/csv", false ) ).getKind() );
    service.writeOutput( "writer", id, "reports/daily.csv", bytes( CSV ), CSV.length(), "text/csv", true, "Daily" );
    assertEquals( CSV, read( "writer", "reports/daily.csv" ) );

    String lines = String.join( "\n", audit );
    assertTrue( lines, lines.contains( "type=smb" ) );
    assertFalse( "no password in the audit lines", lines.contains( PASSWORD ) );
  }

  @Test
  public void theHardenedShareRefusesALinkThatLeadsOut() throws Exception {
    VfsConnectionException e = assertThrows( VfsConnectionException.class, () -> read( "writer", "outside/hostname" ) );
    assertTrue( e.getKind().name(), Set.of( VfsConnectionException.Kind.NOT_FOUND, VfsConnectionException.Kind.FORBIDDEN,
      VfsConnectionException.Kind.STORAGE_DENIED ).contains( e.getKind() ) );
    assertFalse( "the link isn't listed as a way out", service.list( "writer", id, "", null, 100, null ).entries().stream()
      .map( VfsEntryInfo::path ).collect( Collectors.toList() ).contains( "outside/hostname" ) );
  }

  @Test
  public void aWrongPasswordFailsWithoutShowingIt() {
    String wrong = "definitely-not-the-password-42";
    String result = admin.test( id, request( wrong ) );
    assertTrue( "the test fails: " + result, result != null && !result.isEmpty() );
    assertFalse( result.contains( wrong ) );
    assertFalse( result.contains( PASSWORD ) );
  }
}
