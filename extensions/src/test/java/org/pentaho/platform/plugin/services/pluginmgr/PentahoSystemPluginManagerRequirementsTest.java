/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPlatformPlugin;
import org.pentaho.platform.api.engine.IPluginLifecycleListener;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IPluginProvider;
import org.pentaho.platform.api.engine.IPluginResourceLoader;
import org.pentaho.platform.plugin.services.pluginmgr.manager.LoadedPlugins;
import org.pentaho.test.platform.engine.core.MicroPlatform;

import javax.tools.JavaCompiler;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import javax.tools.ToolProvider;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * CWBA-988 on the plugin manager the server uses ({@code PentahoSystemPluginManager}): a plugin that requires another
 * loads after it and gets its class loader as parent; missing and circular requirements are refused and counted as
 * failed. Also: every lifecycle listener a plugin declares is called.
 */
public class PentahoSystemPluginManagerRequirementsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private MicroPlatform mp;
  private File system;
  private final List<IPlatformPlugin> provided = new ArrayList<>();
  private PentahoSystemPluginManager pm;

  /** What the two test listeners heard, in order. */
  static final List<String> HEARD = new CopyOnWriteArrayList<>();

  public static class FirstListener implements IPluginLifecycleListener {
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

  public static class SecondListener implements IPluginLifecycleListener {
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

  @Before
  public void setUp() throws Exception {
    HEARD.clear();
    File solution = tmp.newFolder( "solution" );
    system = new File( solution, "system" );
    assertTrue( system.mkdirs() );
    IPluginProvider provider = session -> provided;
    mp = new MicroPlatform( solution.getAbsolutePath() );
    mp.defineInstance( IPluginProvider.class, provider );
    mp.define( IPluginResourceLoader.class, PluginResourceLoader.class );
    mp.start();
    pm = new PentahoSystemPluginManager();
  }

  @After
  public void tearDown() {
    if ( mp != null ) {
      mp.stop();
    }
  }

  /** A plugin folder under system/, optionally with one compiled class. */
  private PlatformPlugin compiledPlugin( String id, String className, String source, File compileAgainst, String... requires )
    throws Exception {
    File dir = new File( system, id );
    assertTrue( dir.mkdirs() );
    if ( className != null ) {
      File src = new File( tmp.newFolder( id + "-src" ), className.replace( '.', '/' ) + ".java" );
      assertTrue( src.getParentFile().mkdirs() );
      Files.write( src.toPath(), source.getBytes( StandardCharsets.UTF_8 ) );
      JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
      String cp = System.getProperty( "java.class.path" )
        + ( compileAgainst == null ? "" : File.pathSeparator + compileAgainst.getAbsolutePath() );
      assertEquals( 0, compiler.run( null, null, null, "-d", dir.getAbsolutePath(), "-cp", cp, src.getAbsolutePath() ) );
    }
    PlatformPlugin p = new PlatformPlugin();
    p.setId( id );
    p.setSourceDescription( id );
    for ( String r : requires ) {
      p.addRequiredPluginId( r );
    }
    return p;
  }

  private PlatformPlugin plugin( String id, String... requires ) throws Exception {
    return compiledPlugin( id, null, null, null, requires );
  }

  @Test
  public void aRequiredPluginLoadsFirstAndItsLoaderIsTheParent() throws Exception {
    PlatformPlugin runtime = compiledPlugin( "runtime", "engine.Engine",
      "package engine; public class Engine { public static String name() { return \"engine\"; } }", null );
    PlatformPlugin designer = compiledPlugin( "designer", "editor.Editor",
      "package editor; public class Editor { public String run() { return engine.Engine.name() + \"+editor\"; } }",
      new File( system, "runtime" ), "runtime" );
    // the designer comes first in the folder order; the listeners record the load order (getRegisteredPlugins has none)
    runtime.addLifecycleListenerClassname( FirstListener.class.getName() );
    designer.addLifecycleListenerClassname( SecondListener.class.getName() );
    provided.add( designer );
    provided.add( runtime );

    assertTrue( pm.reload() );
    assertEquals( Set.of( "runtime", "designer" ), Set.copyOf( LoadedPlugins.of( pm ) ) );
    assertTrue( HEARD.toString(), HEARD.indexOf( "first.init" ) >= 0 && HEARD.indexOf( "first.init" ) < HEARD.indexOf( "second.init" ) );
    ClassLoader runtimeLoader = pm.getClassLoader( "runtime" );
    ClassLoader designerLoader = pm.getClassLoader( "designer" );
    assertSame( runtimeLoader, designerLoader.getParent() );

    Class<?> editor = designerLoader.loadClass( "editor.Editor" );
    Object e = editor.getDeclaredConstructor().newInstance();
    assertEquals( "engine+editor", editor.getMethod( "run" ).invoke( e ) );
    assertSame( runtimeLoader, designerLoader.loadClass( "engine.Engine" ).getClassLoader() );
    try {
      runtimeLoader.loadClass( "editor.Editor" );
      fail( "the required plugin must not see the plugin that requires it" );
    } catch ( ClassNotFoundException expected ) {
      // expected
    }
  }

  @Test
  public void aPluginWithoutItsRequiredPluginIsRefusedAndCountedAsFailed() throws Exception {
    provided.add( plugin( "designer", "runtime" ) );
    provided.add( plugin( "other" ) );

    assertFalse( pm.reload() );
    assertEquals( Set.of( "designer" ), pm.getFailedPlugins() );
    assertEquals( List.of( "other" ), LoadedPlugins.of( pm ) );
  }

  @Test
  public void pluginsInACycleAreRefusedAndCountedAsFailed() throws Exception {
    provided.add( plugin( "a", "b" ) );
    provided.add( plugin( "b", "a" ) );
    provided.add( plugin( "free" ) );

    assertFalse( pm.reload() );
    assertEquals( Set.of( "a", "b" ), pm.getFailedPlugins() );
    assertEquals( List.of( "free" ), LoadedPlugins.of( pm ) );
  }

  @Test
  public void aPluginWhoseRequiredPluginFailedIsRefusedToo() throws Exception {
    PlatformPlugin runtime = plugin( "runtime" );
    runtime.addLifecycleListenerClassname( "org.example.cwba988.DoesNotExist" );
    provided.add( runtime );
    provided.add( plugin( "designer", "runtime" ) );

    assertFalse( pm.reload() );
    assertTrue( pm.getFailedPlugins().toString(), pm.getFailedPlugins().containsAll( Set.of( "runtime", "designer" ) ) );
    assertTrue( LoadedPlugins.of( pm ).isEmpty() );
  }

  // ---- CWBA-1089: optional requirements, on the configured plugin manager

  @Test
  public void aPluginLoadsWithoutAMissingOptionalPluginWithNoFailure() throws Exception {
    PlatformPlugin reporting = plugin( "reporting" );
    reporting.addRequiredPluginId( "analysis", true );
    provided.add( reporting );
    PluginMessageLogger.clear();

    assertTrue( pm.reload() );
    assertTrue( pm.getFailedPlugins().isEmpty() );
    assertEquals( List.of( "reporting" ), LoadedPlugins.of( pm ) );
    assertSame( PentahoSystemPluginManager.class.getClassLoader(), pm.getClassLoader( "reporting" ).getParent() );
    // the Plugins page shows no error about it (it lists the successful registration only)
    assertTrue( PluginMessageLogger.prettyPrint(),
      PluginMessageLogger.getAll().stream().noneMatch( m -> m.contains( "analysis" ) || m.contains( "ERROR" ) ) );
  }

  @Test
  public void anInstalledOptionalPluginLoadsFirstAndItsClassesAreVisible() throws Exception {
    PlatformPlugin analysis = compiledPlugin( "analysis", "olap.Cube",
      "package olap; public class Cube { public static String name() { return \"cube\"; } }", null );
    PlatformPlugin reporting = compiledPlugin( "reporting", "report.Report",
      "package report; public class Report { public String run() { return olap.Cube.name() + \"+report\"; } }",
      new File( system, "analysis" ) );
    reporting.addRequiredPluginId( "analysis", true );
    provided.add( reporting );
    provided.add( analysis );

    assertTrue( pm.reload() );
    ClassLoader reportingLoader = pm.getClassLoader( "reporting" );
    assertSame( pm.getClassLoader( "analysis" ), reportingLoader.getParent() );
    Class<?> report = reportingLoader.loadClass( "report.Report" );
    assertEquals( "cube+report", report.getMethod( "run" ).invoke( report.getDeclaredConstructor().newInstance() ) );
  }

  @Test
  public void aPluginLoadsWithoutAnOptionalPluginThatFailedToLoad() throws Exception {
    PlatformPlugin analysis = plugin( "analysis" );
    analysis.addLifecycleListenerClassname( "org.example.cwba1089.DoesNotExist" );
    PlatformPlugin reporting = plugin( "reporting" );
    reporting.addRequiredPluginId( "analysis", true );
    provided.add( analysis );
    provided.add( reporting );

    assertFalse( pm.reload() );
    assertEquals( Set.of( "analysis" ), pm.getFailedPlugins() );
    assertEquals( List.of( "reporting" ), LoadedPlugins.of( pm ) );
  }

  @Test
  public void aCycleThroughAnOptionalRequirementIsRefused() throws Exception {
    PlatformPlugin reporting = plugin( "reporting" );
    reporting.addRequiredPluginId( "analysis", true );
    provided.add( reporting );
    provided.add( plugin( "analysis", "reporting" ) );
    provided.add( plugin( "free" ) );

    assertFalse( pm.reload() );
    assertEquals( Set.of( "reporting", "analysis" ), pm.getFailedPlugins() );
    assertEquals( List.of( "free" ), LoadedPlugins.of( pm ) );
  }

  @Test
  public void pluginsWithoutRequirementsLoadAsBefore() throws Exception {
    provided.add( plugin( "one" ) );
    provided.add( plugin( "two" ) );
    assertTrue( pm.reload() );
    assertEquals( Set.of( "one", "two" ), Set.copyOf( LoadedPlugins.of( pm ) ) );
    assertSame( PentahoSystemPluginManager.class.getClassLoader(), pm.getClassLoader( "one" ).getParent() );
  }

  @Test
  public void everyLifecycleListenerOfAPluginIsCalledOnLoadAndUnload() throws Exception {
    PlatformPlugin p = plugin( "two-listeners" );
    p.addLifecycleListenerClassname( FirstListener.class.getName() );
    p.addLifecycleListenerClassname( SecondListener.class.getName() );
    provided.add( p );

    assertTrue( pm.reload() );
    assertTrue( HEARD.toString(), HEARD.containsAll( List.of( "first.init", "second.init", "first.loaded", "second.loaded" ) ) );
    pm.unloadAllPlugins();
    assertTrue( HEARD.toString(), HEARD.containsAll( List.of( "first.unLoaded", "second.unLoaded" ) ) );
  }

  /** The server's Spring file, relative to the extensions module. */
  static final File SERVER_SPRING_FILE = new File(
    "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/pentahoObjects.spring.xml" );

  /** The IPluginManager class the server's pentahoObjects.spring.xml configures. */
  static String configuredPluginManagerClass() throws Exception {
    assertTrue( "server Spring file not found: " + SERVER_SPRING_FILE.getAbsolutePath(), SERVER_SPRING_FILE.isFile() );
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    NodeList beans = f.newDocumentBuilder().parse( SERVER_SPRING_FILE ).getElementsByTagName( "bean" );
    for ( int i = 0; i < beans.getLength(); i++ ) {
      Element bean = (Element) beans.item( i );
      if ( "IPluginManager".equals( bean.getAttribute( "id" ) ) ) {
        return bean.getAttribute( "class" );
      }
    }
    throw new AssertionError( "no IPluginManager bean in " + SERVER_SPRING_FILE );
  }

  /**
   * Runs against whatever manager the server is configured with, so a future manager that ignores requires-plugin
   * fails here (the CWBA-988 tests once passed on DefaultPluginManager while the server used another manager).
   */
  @Test
  public void theManagerTheServerIsConfiguredWithHonoursRequiredPlugins() throws Exception {
    IPluginManager configured = (IPluginManager) Class.forName( configuredPluginManagerClass() )
      .getDeclaredConstructor().newInstance();
    PlatformPlugin runtime = compiledPlugin( "runtime", "engine.Engine",
      "package engine; public class Engine { }", null );
    PlatformPlugin designer = compiledPlugin( "designer", "editor.Editor",
      "package editor; public class Editor { engine.Engine e; }", new File( system, "runtime" ), "runtime" );
    runtime.addLifecycleListenerClassname( FirstListener.class.getName() );
    designer.addLifecycleListenerClassname( SecondListener.class.getName() );
    provided.add( designer );
    provided.add( plugin( "orphan", "missing" ) );
    provided.add( runtime );

    assertFalse( "a missing requirement must make reload report an error", configured.reload() );
    List<String> loaded = LoadedPlugins.of( configured );
    assertFalse( loaded.toString(), loaded.contains( "orphan" ) );
    assertTrue( loaded.toString(), loaded.containsAll( List.of( "runtime", "designer" ) ) );
    assertTrue( "load order: " + HEARD, HEARD.indexOf( "first.init" ) >= 0 && HEARD.indexOf( "first.init" ) < HEARD.indexOf( "second.init" ) );
    assertSame( configured.getClassLoader( "runtime" ), configured.getClassLoader( "designer" ).getParent() );
    assertSame( configured.getClassLoader( "runtime" ),
      configured.getClassLoader( "designer" ).loadClass( "engine.Engine" ).getClassLoader() );
  }
}
