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

import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.security.ISecureSettings;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.vfs.IVfsConnectionService;
import org.pentaho.platform.api.vfs.VfsConnectionException;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/** Starting cloud storage (CWBA-573): one service only, and everything through the granted handle. */
public class CloudStorageRegistrarTest {

  /** The handle data-access grants, in memory: one file, and open() reads only from it. */
  static final class MemoryHandle implements ISecureSettings {
    byte[] file;
    final TestSecrets sealer = new TestSecrets( "this-server" );
    final Map<String, Integer> opened = new HashMap<>();

    @Override
    public String pluginId() {
      return CloudStorageRegistrar.PLUGIN_ID;
    }

    @Override
    public Optional<byte[]> read() {
      return Optional.ofNullable( file );
    }

    @Override
    public void write( byte[] content ) {
      file = content;
    }

    @Override
    public boolean delete() {
      boolean was = file != null;
      file = null;
      return was;
    }

    @Override
    public String seal( String entryId, String field, String plain ) {
      return sealer.seal( entryId, field, plain );
    }

    @Override
    public Optional<String> open( String entryId, String field ) {
      opened.merge( entryId + "/" + field, 1, Integer::sum );
      for ( VfsConnectionRecord c : new VfsConnectionStore.InSecureSettings( () -> Optional.of( this ) ).get() ) {
        if ( c.getId().equals( entryId ) ) {
          return Optional.of( sealer.open( c, field ) );
        }
      }
      return Optional.empty();
    }
  }

  /** Stands in for PentahoSystem. */
  static final class Registry implements CloudStorageRegistrar.Registry {
    final Map<Class<?>, Object> published = new HashMap<>();

    @Override
    public boolean has( Class<?> type ) {
      return published.containsKey( type );
    }

    @Override
    public <T> Runnable publish( T object, Class<T> type ) {
      published.put( type, object );
      return () -> published.remove( type );
    }
  }

  final Registry registry = new Registry();
  CloudStorageRegistrar registrar;

  CloudStorageRegistrar registrar( java.util.function.Supplier<Optional<ISecureSettings>> handle ) {
    return new CloudStorageRegistrar( handle, () -> List.of( new MemoryProvider() ), registry, u -> List.of(),
      "Administrator", CloudStorageRegistrar.SERVER );
  }

  @After
  public void tearDown() {
    if ( registrar != null ) {
      registrar.unregister();
    }
  }

  static VfsConnectionRecord connection( MemoryHandle h, String id, String secret ) {
    VfsConnectionRecord c = new VfsConnectionRecord();
    c.setId( id );
    c.setName( "Sales " + id );
    c.setType( "mem" );
    c.setSettings( Map.of( "auth", "keys", "accessKey", "AKIAEXAMPLE" ) );
    c.setSecrets( Map.of( "secretKey", h.seal( id, "secretKey", secret ) ) );
    c.setContainer( "data" );
    c.setPrefix( "exports" );
    c.setShares( List.of( new VfsConnectionRecord.Share( "user", "suzy", java.util.Set.of( "READ" ) ) ) );
    return c;
  }

  @Test
  public void startingHoldsTheHttpHeaderLoggersAtInfo() {
    // CWBA-791: no log level makes the cloud SDKs' HTTP clients write a token
    registrar = registrar( () -> Optional.of( new MemoryHandle() ) );
    registrar.register();
    assertTrue( org.pentaho.helix.connector.spi.HttpHeaderLogs.held() );
    java.util.logging.Logger transport = java.util.logging.Logger.getLogger( "com.google.api.client.http.HttpTransport" );
    transport.setLevel( java.util.logging.Level.ALL );
    java.util.logging.LogRecord fine = new java.util.logging.LogRecord( java.util.logging.Level.FINE, "Authorization: Bearer x" );
    assertTrue( "a FINE record is dropped", !transport.getFilter().isLoggable( fine ) );
    transport.setLevel( java.util.logging.Level.INFO );
  }

  @Test
  public void itDoesntRegisterWhenAServiceIsThereAlready() {
    IVfsConnectionService existing = mock( IVfsConnectionService.class );
    registry.published.put( IVfsConnectionService.class, existing );
    registrar = registrar( () -> Optional.of( new MemoryHandle() ) );
    registrar.register();
    assertNull( registrar.service() );
    assertSame( existing, registry.published.get( IVfsConnectionService.class ) );
    assertTrue( "nor scheduled output", !registry.has( ICloudOutputTarget.class ) );
  }

  @Test
  public void itRegistersAndReadsTheConnectionsAndSecretsThroughTheHandle() throws Exception {
    MemoryHandle h = new MemoryHandle();
    new VfsConnectionStore.InSecureSettings( () -> Optional.of( h ) )
      .set( List.of( connection( h, "c1", MemoryProvider.GOOD_SECRET ) ) );
    assertTrue( new String( h.file, StandardCharsets.UTF_8 ).startsWith( "{\"version\":1,\"connections\":[" ) );
    registrar = registrar( () -> Optional.of( h ) );
    registrar.register();
    assertSame( registrar.service(), registry.published.get( IVfsConnectionService.class ) );
    assertTrue( registry.published.get( ICloudOutputTarget.class ) instanceof CloudOutputTarget );
    assertEquals( "Sales c1", registrar.service().find( "suzy", "sales c1" ).orElseThrow().name() );
    registrar.service().list( "suzy", "c1", "", null, 0, null );
    assertEquals( Integer.valueOf( 1 ), h.opened.get( "c1/secretKey" ) );
    registrar.unregister();
    assertTrue( registry.published.isEmpty() );
    registrar = null;
  }

  /** CWBA-573: a handle that can't be had while the server starts doesn't stop the service; its next use asks again. */
  @Test
  public void aHandleThatCantBeHadYetDoesntStopTheService() throws Exception {
    MemoryHandle h = new MemoryHandle();
    java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
    registrar = registrar( () -> {
      if ( asked.incrementAndGet() == 1 ) {
        throw new IllegalStateException( "refused: the server is starting" );
      }
      return Optional.of( h );
    } );
    registrar.register();
    assertNotNull( registrar.service() );
    assertTrue( registry.published.containsKey( IVfsConnectionService.class ) );
    h.write( ( "{\"version\":1,\"connections\":[]}" ).getBytes( StandardCharsets.UTF_8 ) );
    assertEquals( List.of(), registrar.service().usable( "suzy", null ) );
    assertTrue( asked.get() >= 2 );
  }

  @Test
  public void withoutAHandleThereAreNoConnectionsAndNothingIsSaved() {
    registrar = registrar( Optional::empty );
    registrar.register();
    assertEquals( List.of(), registrar.service().usable( "suzy", null ) );
    VfsConnectionStore store = new VfsConnectionStore.InSecureSettings( Optional::empty );
    assertEquals( List.of(), store.get() );
    assertThrows( VfsConnectionStore.Untrusted.class, store::getForChange );
    assertThrows( VfsConnectionStore.Untrusted.class, () -> store.set( List.of() ) );
  }

  @Test
  public void aFileThatCantBeReadIsNotUsedAndNotOverwritten() {
    MemoryHandle h = new MemoryHandle();
    h.file = "{ broken".getBytes( StandardCharsets.UTF_8 );
    VfsConnectionStore store = new VfsConnectionStore.InSecureSettings( () -> Optional.of( h ) );
    assertEquals( List.of(), store.get() );
    assertThrows( VfsConnectionStore.Untrusted.class, store::getForChange );
    assertEquals( "{ broken", new String( h.file, StandardCharsets.UTF_8 ) );
  }

  @Test
  public void aSecretTheHandleCantOpenIsReportedWithoutBeingShown() {
    MemoryHandle h = new MemoryHandle();
    VfsConnectionRecord c = connection( h, "c1", MemoryProvider.GOOD_SECRET );
    c.setSecrets( Map.of( "secretKey", new TestSecrets( "another-server" ).seal( "c1", "secretKey", MemoryProvider.GOOD_SECRET ) ) );
    new VfsConnectionStore.InSecureSettings( () -> Optional.of( h ) ).set( List.of( c ) );
    registrar = registrar( () -> Optional.of( h ) );
    registrar.register();
    VfsConnectionException e = assertThrows( VfsConnectionException.class,
      () -> registrar.service().list( "suzy", "c1", "", null, 0, null ) );
    assertEquals( VfsConnectionException.Kind.SECRETS_UNREADABLE, e.getKind() );
    assertTrue( !e.getMessage().contains( MemoryProvider.GOOD_SECRET ) );
  }
}
