/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.services.runtime;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneApplicationContext;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CWBA-877: the legacy Reporting components of an action sequence are in the reporting plugin, not in the web
 * application. {@link RuntimeContext#loadComponentClass} asks the plugins when the web application has no such class.
 */
public class RuntimeContextComponentClassTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  /** RuntimeContext reads the known components from the application context when the class is first used. */
  @BeforeClass
  public static void initialiseRuntimeContext() throws Exception {
    try ( MockedStatic<PentahoSystem> pentahoSystem = Mockito.mockStatic( PentahoSystem.class ) ) {
      pentahoSystem.when( PentahoSystem::getApplicationContext )
        .thenReturn( new StandaloneApplicationContext( ".", "" ) );
      Class.forName( RuntimeContext.class.getName(), true, RuntimeContext.class.getClassLoader() );
    }
  }

  /** A loader with one class, {@code legacy.report.Component}, that the web application doesn't have. */
  private ClassLoader loaderWithTheComponent() throws Exception {
    File dir = tmp.newFolder( "plugin-classes" );
    File src = new File( tmp.newFolder( "src" ), "legacy/report/Component.java" );
    assertTrue( src.getParentFile().mkdirs() );
    Files.write( src.toPath(),
      "package legacy.report; public class Component { }".getBytes( StandardCharsets.UTF_8 ) );
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertEquals( 0, compiler.run( null, null, null, "-d", dir.getAbsolutePath(), src.getAbsolutePath() ) );
    return new URLClassLoader( new URL[] { dir.toURI().toURL() }, getClass().getClassLoader() );
  }

  @Test
  public void aClassOfTheWebApplicationIsFoundWithoutAskingThePlugins() throws Exception {
    IPluginManager pm = mock( IPluginManager.class );
    assertSame( String.class, RuntimeContext.loadComponentClass( "java.lang.String", pm ) );
    org.mockito.Mockito.verifyNoInteractions( pm );
  }

  @Test
  public void aClassOnlyAPluginHasIsFound() throws Exception {
    ClassLoader plugin = loaderWithTheComponent();
    IPluginManager pm = mock( IPluginManager.class );
    when( pm.getRegisteredPlugins() ).thenReturn( List.of( "other", "broken", "reporting" ) );
    when( pm.getClassLoader( "other" ) ).thenReturn( new URLClassLoader( new URL[ 0 ], getClass().getClassLoader() ) );
    when( pm.getClassLoader( "broken" ) ).thenReturn( null );
    when( pm.getClassLoader( "reporting" ) ).thenReturn( plugin );

    Class<?> c = RuntimeContext.loadComponentClass( "legacy.report.Component", pm );

    assertEquals( "legacy.report.Component", c.getName() );
    assertSame( plugin, c.getClassLoader() );
  }

  @Test
  public void withoutAPluginThatHasTheClassTheOriginalExceptionIsThrown() throws Exception {
    IPluginManager pm = mock( IPluginManager.class );
    when( pm.getRegisteredPlugins() ).thenReturn( List.of( "a", "b" ) );
    when( pm.getClassLoader( "a" ) ).thenReturn( new URLClassLoader( new URL[ 0 ], getClass().getClassLoader() ) );
    when( pm.getClassLoader( "b" ) ).thenThrow( new IllegalStateException( "not loaded" ) );

    try {
      RuntimeContext.loadComponentClass( "legacy.report.Component", pm );
      fail( "no plugin has the class" );
    } catch ( ClassNotFoundException expected ) {
      assertEquals( "legacy.report.Component", expected.getMessage() );
    } catch ( IllegalStateException unexpected ) {
      fail( "a plugin that can't answer must not hide the real error: " + unexpected );
    }
  }

  @Test
  public void withoutAPluginManagerTheOriginalExceptionIsThrown() {
    try {
      RuntimeContext.loadComponentClass( "legacy.report.Component", null );
      fail( "no class" );
    } catch ( ClassNotFoundException expected ) {
      assertEquals( "legacy.report.Component", expected.getMessage() );
    }
  }
}
