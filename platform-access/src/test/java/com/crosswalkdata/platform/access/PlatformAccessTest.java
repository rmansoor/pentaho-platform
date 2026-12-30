/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: Apache-2.0 */

package com.crosswalkdata.platform.access;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;

public class PlatformAccessTest {

  /** The statics that don't stand for a bridge method. */
  private static final Set<String> NOT_DELEGATES = Set.of( "install", "reset", "bridge", "load" );

  @After
  public void forget() {
    PlatformAccess.reset();
  }

  private static List<Method> delegates() {
    List<Method> out = new ArrayList<>();
    for ( Method m : PlatformAccess.class.getDeclaredMethods() ) {
      if ( Modifier.isPublic( m.getModifiers() ) && Modifier.isStatic( m.getModifiers() )
        && !NOT_DELEGATES.contains( m.getName() ) ) {
        out.add( m );
      }
    }
    return out;
  }

  private static String signature( Method m ) {
    return m.getName() + Arrays.toString( m.getParameterTypes() );
  }

  private static Object argFor( Class<?> type ) {
    if ( type == Class.class ) {
      return Runnable.class;
    }
    if ( type == String.class ) {
      return "a-string";
    }
    if ( type == Map.class ) {
      return Map.of( "plugin-id", "p" );
    }
    if ( type == IPentahoSession.class ) {
      return Proxy.newProxyInstance( type.getClassLoader(), new Class<?>[] { type }, ( p, m, a ) -> null );
    }
    return Proxy.newProxyInstance( type.getClassLoader(), new Class<?>[] { type }, ( p, m, a ) -> null );
  }

  private static Object answerFor( Class<?> type ) {
    if ( type == boolean.class ) {
      return true;
    }
    if ( type == void.class ) {
      return null;
    }
    if ( type == String.class ) {
      return "answer";
    }
    if ( type == List.class ) {
      return List.of( "answer" );
    }
    if ( type == Object.class ) {
      return "answer";
    }
    return Proxy.newProxyInstance( type.getClassLoader(), new Class<?>[] { type }, ( p, m, a ) -> null );
  }

  @Test
  public void everyBridgeMethodHasOneStatic() {
    Set<String> bridge = new TreeSet<>();
    for ( Method m : PlatformBridge.class.getMethods() ) {
      bridge.add( signature( m ) );
    }
    Set<String> statics = new TreeSet<>();
    for ( Method m : delegates() ) {
      statics.add( signature( m ) );
    }
    assertEquals( bridge, statics );
  }

  @Test
  public void everyStaticCallsTheSameBridgeMethodWithItsArgumentsAndAnswersItsAnswer() throws Exception {
    AtomicReference<Method> called = new AtomicReference<>();
    AtomicReference<Object[]> args = new AtomicReference<>();
    AtomicReference<Object> answer = new AtomicReference<>();
    PlatformBridge recording = (PlatformBridge) Proxy.newProxyInstance( PlatformBridge.class.getClassLoader(),
      new Class<?>[] { PlatformBridge.class }, ( proxy, method, a ) -> {
        called.set( method );
        args.set( a == null ? new Object[ 0 ] : a );
        Object out = answerFor( method.getReturnType() );
        answer.set( out );
        return out;
      } );
    PlatformAccess.install( recording );

    for ( Method m : delegates() ) {
      Object[] given = Arrays.stream( m.getParameterTypes() ).map( PlatformAccessTest::argFor ).toArray();
      called.set( null );
      Object out = m.invoke( null, given );
      String what = signature( m );
      assertEquals( what, signature( m ), signature( called.get() ) );
      assertTrue( what, Arrays.equals( given, args.get() ) );
      if ( m.getReturnType() != void.class ) {
        assertSame( what, answer.get(), out );
      }
    }
  }

  @Test
  public void nullAnswersPassThrough() {
    PlatformAccess.install( new MapBridge() );
    assertNull( PlatformAccess.get( Runnable.class ) );
    assertTrue( PlatformAccess.getAll( Runnable.class ).isEmpty() );
    assertNull( PlatformAccess.session() );
    assertEquals( "fallback", PlatformAccess.systemSetting( "x", "fallback" ) );
  }

  @Test
  public void installedBridgeWinsUntilReset() {
    Runnable r = () -> { };
    PlatformAccess.install( new MapBridge().with( Runnable.class, r ) );
    assertSame( r, PlatformAccess.get( Runnable.class ) );
    PlatformAccess.install( new MapBridge() );
    assertNull( PlatformAccess.get( Runnable.class ) );
    PlatformAccess.reset();
    // This module has no bridge on its test class path, so after reset() the next call fails closed.
    IllegalStateException e = assertThrows( IllegalStateException.class, () -> PlatformAccess.get( Runnable.class ) );
    assertEquals( "No platform bridge: platform-access-bridge isn't on the class path", e.getMessage() );
  }

  @Test
  public void installRefusesNull() {
    assertThrows( IllegalArgumentException.class, () -> PlatformAccess.install( null ) );
  }

  @Test
  public void loadFindsTheOneBridge() throws Exception {
    try ( URLClassLoader loader = withServices( OneBridge.class.getName() ) ) {
      assertEquals( OneBridge.class, PlatformAccess.load( loader ).getClass() );
    }
  }

  @Test
  public void loadRefusesTwoBridges() throws Exception {
    try ( URLClassLoader loader = withServices( OneBridge.class.getName(), TwoBridge.class.getName() ) ) {
      IllegalStateException e = assertThrows( IllegalStateException.class, () -> PlatformAccess.load( loader ) );
      assertTrue( e.getMessage(), e.getMessage().startsWith( "More than one platform bridge on the class path: " ) );
    }
  }

  @Test
  public void loadRefusesABridgeThatCantBeMade() throws Exception {
    try ( URLClassLoader loader = withServices( "com.crosswalkdata.platform.access.NoSuchBridge" ) ) {
      IllegalStateException e = assertThrows( IllegalStateException.class, () -> PlatformAccess.load( loader ) );
      assertTrue( e.getMessage(), e.getMessage().startsWith( "No platform bridge: the one on the class path can't be loaded" ) );
    }
  }

  @Test
  public void mapBridgeKeepsOneSessionPerThread() throws Exception {
    PlatformAccess.install( new MapBridge() );
    IPentahoSession mine = (IPentahoSession) argFor( IPentahoSession.class );
    PlatformAccess.setSession( mine );
    AtomicReference<IPentahoSession> other = new AtomicReference<>( mine );
    Thread t = new Thread( () -> other.set( PlatformAccess.session() ) );
    t.start();
    t.join();
    assertSame( mine, PlatformAccess.session() );
    assertNull( other.get() );
    PlatformAccess.removeSession();
    assertNull( PlatformAccess.session() );
  }

  /** A loader whose only service file lists {@code names}, over this test's class path. */
  private static URLClassLoader withServices( String... names ) throws Exception {
    Path dir = Files.createTempDirectory( "bridges" );
    Path services = dir.resolve( "META-INF/services/" + PlatformBridge.class.getName() );
    Files.createDirectories( services.getParent() );
    Files.write( services, String.join( "\n", names ).getBytes( StandardCharsets.UTF_8 ) );
    dir.toFile().deleteOnExit();
    // Parent: this test's loader, which has no service file for the bridge, so only the one in dir is seen.
    return new URLClassLoader( new URL[] { dir.toUri().toURL() }, PlatformAccessTest.class.getClassLoader() );
  }

  public static class OneBridge extends MapBridge {
  }

  public static class TwoBridge extends MapBridge {
  }
}
