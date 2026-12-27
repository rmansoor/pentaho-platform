/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.pluginmgr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPlatformPlugin;
import org.pentaho.platform.api.engine.PlatformPluginRegistrationException;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A plugin may declare the plugins it requires (CWBA-988). The plugin manager loads required plugins first, refuses
 * plugins with a missing or circular requirement, and makes the required plugin's class loader the parent of the
 * requiring plugin's class loader.
 */
public class PluginRequirementsTest {

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  private final DefaultPluginManager manager = new DefaultPluginManager();

  private static PlatformPlugin plugin( String id, String... requires ) {
    PlatformPlugin plugin = new PlatformPlugin();
    plugin.setId( id );
    for ( String required : requires ) {
      plugin.addRequiredPluginId( required );
    }
    return plugin;
  }

  private static List<String> ids( List<IPlatformPlugin> plugins ) {
    List<String> ids = new ArrayList<>();
    for ( IPlatformPlugin plugin : plugins ) {
      ids.add( plugin.getId() );
    }
    return ids;
  }

  private List<String> order( IPlatformPlugin... plugins ) {
    return ids( manager.orderByRequirements( Arrays.asList( plugins ) ) );
  }

  // ---- declaring requirements

  @Test
  public void requiredPluginIdsAreTrimmedAndNotRepeated() {
    PlatformPlugin plugin = plugin( "designer", " runtime ", "runtime", "", null, "other" );
    assertEquals( Arrays.asList( "runtime", "other" ), plugin.getRequiredPluginIds() );
  }

  @Test
  public void aPluginWithoutRequirementsRequiresNothing() {
    assertTrue( plugin( "runtime" ).getRequiredPluginIds().isEmpty() );
  }

  // ---- load order

  @Test
  public void pluginsWithoutRequirementsKeepTheirOrder() {
    assertEquals( Arrays.asList( "c", "a", "b" ), order( plugin( "c" ), plugin( "a" ), plugin( "b" ) ) );
  }

  @Test
  public void aRequiredPluginLoadsBeforeThePluginThatRequiresIt() {
    assertEquals( Arrays.asList( "runtime", "designer" ), order( plugin( "designer", "runtime" ), plugin( "runtime" ) ) );
  }

  @Test
  public void aChainOfRequirementsLoadsFromTheEndOfTheChain() {
    assertEquals( Arrays.asList( "c", "b", "a" ), order( plugin( "a", "b" ), plugin( "b", "c" ), plugin( "c" ) ) );
  }

  @Test
  public void unrelatedPluginsKeepTheirPlaceAroundTheMovedOnes() {
    assertEquals( Arrays.asList( "x", "runtime", "designer", "y" ),
      order( plugin( "x" ), plugin( "designer", "runtime" ), plugin( "runtime" ), plugin( "y" ) ) );
  }

  @Test
  public void aPluginRequiringTwoPluginsLoadsAfterBoth() {
    assertEquals( Arrays.asList( "one", "two", "both" ), order( plugin( "both", "one", "two" ), plugin( "one" ), plugin( "two" ) ) );
  }

  @Test
  public void twoPluginsMayRequireTheSamePlugin() {
    assertEquals( Arrays.asList( "runtime", "d1", "d2" ), order( plugin( "d1", "runtime" ), plugin( "d2", "runtime" ), plugin( "runtime" ) ) );
  }

  @Test
  public void twoPluginsWithTheSameIdAreBothKeptSoRegistrationReportsTheClash() {
    PlatformPlugin first = plugin( "same" );
    PlatformPlugin second = plugin( "same" );
    List<IPlatformPlugin> ordered = manager.orderByRequirements( Arrays.asList( first, plugin( "other" ), second ) );
    assertEquals( Arrays.asList( "same", "other", "same" ), ids( ordered ) );
    assertSame( first, ordered.get( 0 ) );
    assertSame( second, ordered.get( 2 ) );
  }

  @Test
  public void aPluginWithoutAnIdIsKeptSoRegistrationReportsIt() {
    assertEquals( Arrays.asList( null, "a" ), order( plugin( null ), plugin( "a" ) ) );
  }

  // ---- refusal

  @Test
  public void aPluginWhoseRequiredPluginIsNotInstalledIsRefused() {
    assertEquals( Collections.singletonList( "other" ), order( plugin( "designer", "runtime" ), plugin( "other" ) ) );
  }

  @Test
  public void aPluginRequiringARefusedPluginIsRefusedToo() {
    assertEquals( Collections.singletonList( "d" ),
      order( plugin( "c", "b" ), plugin( "b", "missing" ), plugin( "d" ) ) );
  }

  @Test
  public void pluginsInACycleAreAllRefused() {
    assertEquals( Collections.singletonList( "free" ), order( plugin( "a", "b" ), plugin( "b", "a" ), plugin( "free" ) ) );
  }

  @Test
  public void aPluginRequiringItselfIsRefused() {
    assertEquals( Collections.singletonList( "free" ), order( plugin( "loop", "loop" ), plugin( "free" ) ) );
  }

  @Test
  public void aLongerCycleIsRefusedAndSoIsAPluginThatRequiresIt() {
    assertEquals( Collections.singletonList( "free" ),
      order( plugin( "a", "b" ), plugin( "b", "c" ), plugin( "c", "a" ), plugin( "user", "b" ), plugin( "free" ) ) );
  }

  @Test
  public void aPluginOutsideACycleThatTheCycleDoesNotTouchStillLoads() {
    // d requires a, and a requires nothing: only b and c form the cycle
    assertEquals( Arrays.asList( "a", "d" ),
      order( plugin( "d", "a" ), plugin( "a" ), plugin( "b", "c" ), plugin( "c", "b" ) ) );
  }

  // ---- class loaders

  private File pluginWithClass( String dirName, String className, String source, File... compileAgainst ) throws Exception {
    File dir = temp.newFolder( dirName );
    File src = new File( temp.newFolder( dirName + "-src" ), className.replace( '.', '/' ) + ".java" );
    assertTrue( src.getParentFile().mkdirs() || src.getParentFile().isDirectory() );
    Files.write( src.toPath(), source.getBytes( StandardCharsets.UTF_8 ) );
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    StringBuilder classpath = new StringBuilder( System.getProperty( "java.class.path" ) );
    for ( File extra : compileAgainst ) {
      classpath.append( File.pathSeparator ).append( extra.getAbsolutePath() );
    }
    assertEquals( 0, compiler.run( null, null, null, "-d", dir.getAbsolutePath(), "-cp", classpath.toString(),
      src.getAbsolutePath() ) );
    return dir;
  }

  private PluginClassLoader loaderFor( String id, File dir ) throws PlatformPluginRegistrationException {
    PluginClassLoader loader = new PluginClassLoader( dir, manager.getParentLoaderFor( plugin( id ) ) );
    manager.classLoaderMap.put( id, loader );
    return loader;
  }

  @Test
  public void aPluginWithoutRequirementsGetsTheWebApplicationLoaderAsParent() throws Exception {
    assertSame( DefaultPluginManager.class.getClassLoader(), manager.getParentLoaderFor( plugin( "runtime" ) ) );
  }

  @Test
  public void theRequiredPluginsLoaderIsTheParentOfTheRequiringPlugin() throws Exception {
    PluginClassLoader runtime = loaderFor( "runtime", pluginWithClass( "runtime", "engine.Engine",
      "package engine; public class Engine { public String name() { return \"engine\"; } }" ) );
    assertSame( runtime, manager.getParentLoaderFor( plugin( "designer", "runtime" ) ) );
  }

  @Test
  public void theRequiringPluginSeesTheRequiredPluginsClassesButNotTheOtherWayRound() throws Exception {
    File runtimeDir = pluginWithClass( "runtime", "engine.Engine",
      "package engine; public class Engine { public String name() { return \"engine\"; } }" );
    PluginClassLoader runtime = loaderFor( "runtime", runtimeDir );
    PluginClassLoader designer = new PluginClassLoader( pluginWithClass( "designer", "editor.Editor",
      "package editor; public class Editor { public String run() { return new engine.Engine().name() + \"+editor\"; } }", runtimeDir ),
      manager.getParentLoaderFor( plugin( "designer", "runtime" ) ) );

    // the designer finds the engine class, and it is the runtime plugin's copy
    assertSame( runtime, designer.loadClass( "engine.Engine" ).getClassLoader() );
    // and the designer's own class can call it
    Object editor = designer.loadClass( "editor.Editor" ).getDeclaredConstructor().newInstance();
    assertEquals( "engine+editor", editor.getClass().getMethod( "run" ).invoke( editor ) );
    // the runtime plugin does not see the designer
    try {
      runtime.loadClass( "editor.Editor" );
      fail( "the required plugin must not see the plugin that requires it" );
    } catch ( ClassNotFoundException expected ) {
      // expected
    }
  }

  @Test
  public void theRequiringPluginStillSeesTheWebApplicationsClasses() throws Exception {
    loaderFor( "runtime", pluginWithClass( "runtime", "engine.Engine", "package engine; public class Engine { }" ) );
    PluginClassLoader designer = new PluginClassLoader( temp.newFolder( "designer" ),
      manager.getParentLoaderFor( plugin( "designer", "runtime" ) ) );
    assertSame( PlatformPlugin.class, designer.loadClass( PlatformPlugin.class.getName() ) );
  }

  @Test
  public void aPluginFurtherDownAChainSeesEveryPluginAboveIt() throws Exception {
    File baseDir = pluginWithClass( "base", "base.Base", "package base; public class Base { }" );
    PluginClassLoader base = loaderFor( "base", baseDir );
    PluginClassLoader middle = new PluginClassLoader( pluginWithClass( "middle", "middle.Middle",
      "package middle; public class Middle extends base.Base { }", baseDir ), manager.getParentLoaderFor( plugin( "middle", "base" ) ) );
    manager.classLoaderMap.put( "middle", middle );
    PluginClassLoader top = new PluginClassLoader( temp.newFolder( "top" ), manager.getParentLoaderFor( plugin( "top", "middle" ) ) );

    assertSame( base, top.loadClass( "base.Base" ).getClassLoader() );
    assertSame( middle, top.loadClass( "middle.Middle" ).getClassLoader() );
    try {
      base.loadClass( "middle.Middle" );
      fail( "the first plugin must not see a plugin further down the chain" );
    } catch ( ClassNotFoundException expected ) {
      // expected
    }
  }

  @Test
  public void aPluginRequiringTwoPluginsSeesBothAndTheFirstDeclaredWinsAClash() throws Exception {
    PluginClassLoader one = loaderFor( "one", pluginWithClass( "one", "shared.Same",
      "package shared; public class Same { public String toString() { return \"one\"; } }" ) );
    PluginClassLoader two = loaderFor( "two", pluginWithClass( "two", "only.Two", "package only; public class Two { }" ) );
    File twoDir = two.getPluginDir();
    // a second class named shared.Same in the second plugin
    File sameSource = pluginWithClass( "two-same", "shared.Same",
      "package shared; public class Same { public String toString() { return \"two\"; } }" );
    Files.copy( new File( sameSource, "shared/Same.class" ).toPath(), ensureDir( new File( twoDir, "shared" ) ).toPath()
      .resolve( "Same.class" ) );

    ClassLoader parent = manager.getParentLoaderFor( plugin( "both", "one", "two" ) );
    PluginClassLoader both = new PluginClassLoader( temp.newFolder( "both" ), parent );

    assertSame( two, both.loadClass( "only.Two" ).getClassLoader() );
    assertSame( one, both.loadClass( "shared.Same" ).getClassLoader() );
  }

  private static File ensureDir( File dir ) {
    assertTrue( dir.isDirectory() || dir.mkdirs() );
    return dir;
  }

  @Test
  public void resourcesOfRequiredPluginsAreVisibleToTheRequiringPlugin() throws Exception {
    File runtimeDir = pluginWithClass( "runtime", "engine.Engine", "package engine; public class Engine { }" );
    Files.write( new File( runtimeDir, "engine.properties" ).toPath(), "a=1".getBytes( StandardCharsets.UTF_8 ) );
    PluginClassLoader runtime = loaderFor( "runtime", runtimeDir );
    loaderFor( "other", pluginWithClass( "other", "other.Other", "package other; public class Other { }" ) );
    PluginClassLoader both = new PluginClassLoader( temp.newFolder( "both" ), manager.getParentLoaderFor( plugin( "both", "other", "runtime" ) ) );
    assertEquals( runtime.getResource( "engine.properties" ), both.getResource( "engine.properties" ) );
    assertEquals( 1, Collections.list( both.getResources( "engine.properties" ) ).size() );
  }

  @Test
  public void aRequiredPluginWithoutALoaderIsAnError() {
    try {
      manager.getParentLoaderFor( plugin( "designer", "runtime" ) );
      fail( "a plugin cannot get a parent loader from a plugin that was not loaded" );
    } catch ( PlatformPluginRegistrationException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "designer" ) );
      assertTrue( expected.getMessage(), expected.getMessage().contains( "runtime" ) );
    }
  }

  // ---- lifecycle listeners (DefaultPluginManager registered only the last one)

  static final java.util.List<String> HEARD = new java.util.concurrent.CopyOnWriteArrayList<>();

  public static class FirstListener implements org.pentaho.platform.api.engine.IPluginLifecycleListener {
    public void init() {
      HEARD.add( "first.init" );
    }

    public void loaded() {
      HEARD.add( "first.loaded" );
    }

    public void unLoaded() {
      HEARD.add( "first.unLoaded" );
    }
  }

  public static class SecondListener implements org.pentaho.platform.api.engine.IPluginLifecycleListener {
    public void init() {
      HEARD.add( "second.init" );
    }

    public void loaded() {
      HEARD.add( "second.loaded" );
    }

    public void unLoaded() {
      HEARD.add( "second.unLoaded" );
    }
  }

  @Test
  public void defaultPluginManagerRegistersEveryLifecycleListener() throws Exception {
    HEARD.clear();
    PlatformPlugin p = plugin( "two-listeners" );
    p.addLifecycleListenerClassname( FirstListener.class.getName() );
    p.addLifecycleListenerClassname( SecondListener.class.getName() );
    java.lang.reflect.Method boot = DefaultPluginManager.class.getDeclaredMethod( "bootStrapPlugin",
      IPlatformPlugin.class, ClassLoader.class );
    boot.setAccessible( true );
    boot.invoke( null, p, getClass().getClassLoader() );
    p.init();
    p.loaded();
    p.unLoaded();
    assertEquals( Arrays.asList( "first.init", "second.init", "first.loaded", "second.loaded", "first.unLoaded",
      "second.unLoaded" ), HEARD );
  }
}
