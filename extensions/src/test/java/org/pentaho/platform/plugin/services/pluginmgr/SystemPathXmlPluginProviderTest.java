/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2025 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/


package org.pentaho.platform.plugin.services.pluginmgr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.pentaho.platform.api.engine.IPlatformPlugin;
import org.pentaho.platform.engine.services.actionsequence.ActionSequenceResource;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class SystemPathXmlPluginProviderTest {

  SystemPathXmlPluginProvider systemPathXmlPluginProvider;

  @Before
  public void setup() {
    systemPathXmlPluginProvider = new SystemPathXmlPluginProvider();
  }

  @Rule
  public TemporaryFolder tempFolder = new TemporaryFolder();

  private List<IPlatformPlugin> readPlugin( String pluginXmlText ) throws Exception {
    File pluginDir = tempFolder.newFolder( "readPlugin" + System.nanoTime() );
    new File( pluginDir, "plugin.xml" ).createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    IPentahoSession session = Mockito.mock( IPentahoSession.class );
    try ( MockedStatic<ActionSequenceResource> mockedStatic = Mockito.mockStatic( ActionSequenceResource.class ) ) {
      mockedStatic.when( () -> ActionSequenceResource.getInputStream( anyString(), any() ) )
        .thenReturn( new ByteArrayInputStream( pluginXmlText.getBytes() ) );
      systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, session );
    }
    return plugins;
  }

  @Test
  public void testRequiresPlugin_listsTheRequiredPluginsInOrderWithoutRepeats() throws Exception {
    List<IPlatformPlugin> plugins = readPlugin( "<plugin title=\"designer\" name=\"designer\">"
      + "<requires-plugin id=\"reporting\"/><requires-plugin id=\" other \"/><requires-plugin id=\"reporting\"/></plugin>" );
    assertEquals( 1, plugins.size() );
    assertEquals( java.util.Arrays.asList( "reporting", "other" ), ( (PlatformPlugin) plugins.get( 0 ) ).getRequiredPluginIds() );
  }

  @Test
  public void testRequiresPlugin_isEmptyWhenNothingIsDeclared() throws Exception {
    List<IPlatformPlugin> plugins = readPlugin( "<plugin title=\"runtime\" name=\"runtime\"></plugin>" );
    assertTrue( ( (PlatformPlugin) plugins.get( 0 ) ).getRequiredPluginIds().isEmpty() );
  }

  @Test
  public void testRequiresPlugin_readsOptionalRequirements() throws Exception {
    // CWBA-1089
    List<IPlatformPlugin> plugins = readPlugin( "<plugin title=\"reporting\" name=\"reporting\">"
      + "<requires-plugin id=\"analysis\" optional=\"true\"/><requires-plugin id=\"base\"/>"
      + "<requires-plugin id=\"pipelines\" optional=\"TRUE\"/><requires-plugin id=\"other\" optional=\"no\"/></plugin>" );
    PlatformPlugin plugin = (PlatformPlugin) plugins.get( 0 );
    assertEquals( java.util.Arrays.asList( "analysis", "base", "pipelines", "other" ), plugin.getRequiredPluginIds() );
    assertTrue( plugin.isOptionalRequiredPlugin( "analysis" ) );
    assertTrue( plugin.isOptionalRequiredPlugin( "pipelines" ) );
    assertFalse( plugin.isOptionalRequiredPlugin( "base" ) );
    assertFalse( plugin.isOptionalRequiredPlugin( "other" ) );
  }

  @Test
  public void testRequiresPlugin_ignoresAnElementWithoutAnId() throws Exception {
    List<IPlatformPlugin> plugins = readPlugin( "<plugin title=\"d\" name=\"d\"><requires-plugin/></plugin>" );
    assertTrue( ( (PlatformPlugin) plugins.get( 0 ) ).getRequiredPluginIds().isEmpty() );
  }

  @Test
  public void testProcessDirectory_withPluginXml() throws Exception {
    File pluginDir = tempFolder.newFolder( "testPlugin" );
    File pluginXml = new File( pluginDir, "plugin.xml" );
    pluginXml.createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    IPentahoSession session = Mockito.mock( IPentahoSession.class );
    // statically mock the ActionSequenceResource to always return an inputStream to the plugin.xml file
    try ( MockedStatic<ActionSequenceResource> mockedStatic =
      Mockito.mockStatic( ActionSequenceResource.class ) ) {
      String pluginXmlText = "<plugin title=\"testPlugin\" name=\"testPlugin\"></plugin>";
      // create an input stream from the pluginXmlText
      mockedStatic.when( () -> ActionSequenceResource.getInputStream( anyString(), any() ) )
        .thenReturn( new ByteArrayInputStream( pluginXmlText.getBytes() ) );
      systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, session );
      // Verify that the plugin was added
      assertFalse( plugins.isEmpty() );
      assertEquals( 1, plugins.size() );
    }
  }

  @Test
  public void anOldMarketplaceDeleteMarkerNoLongerDeletesTheFolder() throws Exception {
    File pluginDir = tempFolder.newFolder( "deletePlugin" );
    new File( pluginDir, "plugin.xml" ).createNewFile();
    new File( pluginDir, ".plugin-manager-delete" ).createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, Mockito.mock( IPentahoSession.class ) );
    // [helix] the folder stays and is skipped (CWBA-558)
    assertTrue( pluginDir.exists() );
    assertTrue( plugins.isEmpty() );
  }

  @Test
  public void aFolderNamedLikeADateStampIsNotRenamed() throws Exception {
    File pluginDir = tempFolder.newFolder( "sales-2026-12-10" );
    new File( pluginDir, "plugin.xml" ).createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    try ( MockedStatic<ActionSequenceResource> mockedStatic = Mockito.mockStatic( ActionSequenceResource.class ) ) {
      mockedStatic.when( () -> ActionSequenceResource.getInputStream( anyString(), any() ) )
        .thenReturn( new ByteArrayInputStream( "<plugin title=\"sales\" name=\"sales\"></plugin>".getBytes() ) );
      systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, Mockito.mock( IPentahoSession.class ) );
    }
    assertTrue( pluginDir.exists() );
    assertFalse( new File( tempFolder.getRoot(), "sales" ).exists() );
    assertEquals( 1, plugins.size() );
  }

  @Test
  public void aPluginTurnedOffWithThePluginManagerIsSkipped() throws Exception {
    File pluginDir = tempFolder.newFolder( "offPlugin" );
    new File( pluginDir, "plugin.xml" ).createNewFile();
    new File( pluginDir, ".helix-disabled" ).createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, Mockito.mock( IPentahoSession.class ) );
    assertTrue( pluginDir.exists() );
    assertTrue( plugins.isEmpty() );
  }

  @Test
  public void testProcessDirectory_withIgnoreMarker() throws Exception {
    File pluginDir = tempFolder.newFolder( "ignorePlugin" );
    File pluginXml = new File( pluginDir, "plugin.xml" );
    pluginXml.createNewFile();
    File ignoreMarker = new File( pluginDir, ".kettle-ignore" );
    ignoreMarker.createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    IPentahoSession session = Mockito.mock( IPentahoSession.class );
    systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, session );
    // pluginDir should still exist
    assertTrue( pluginDir.exists() );
    // Should not add plugin
    assertTrue( plugins.isEmpty() );
  }

  /*
   * This test forces the condition where a plugin with a given ID already exists in the plugins list.
   * It verifies that the plugin manager does not add a duplicate plugin and logs an appropriate message.
   */
  @Test
  public void testProcessDirectory_duplicatePluginId() throws Exception {
    File pluginDir = tempFolder.newFolder( "duplicatePlugin" );
    File pluginXml = new File( pluginDir, "plugin.xml" );
    pluginXml.createNewFile();
    List<IPlatformPlugin> plugins = new ArrayList<>();
    IPentahoSession session = Mockito.mock( IPentahoSession.class );
    // Add a plugin with the same ID to the list
    IPlatformPlugin existingPlugin = Mockito.mock( IPlatformPlugin.class );
    Mockito.when( existingPlugin.getId() ).thenReturn( "duplicatePlugin" );
    plugins.add( existingPlugin );
    // statically mock the ActionSequenceResource to always return an inputStream to the plugin.xml file
    try ( MockedStatic<ActionSequenceResource> mockedStatic =
      Mockito.mockStatic( ActionSequenceResource.class ) ) {
      String pluginXmlText = "<plugin title=\"duplicatePlugin\" name=\"duplicatePlugin\"></plugin>";
      // create an input stream from the pluginXmlText
      mockedStatic.when( () -> ActionSequenceResource.getInputStream( anyString(), any() ) )
        .thenReturn( new ByteArrayInputStream( pluginXmlText.getBytes() ) );
      systemPathXmlPluginProvider.processDirectory( plugins, pluginDir, session );
      // Verify that the plugin was not added again
      assertEquals( 1, plugins.size() );
      assertTrue( PluginMessageLogger.getAll().stream().anyMatch( msg -> msg.contains( "A plugin has already been registered by name duplicatePlugin" ) ) );
    }
  }
}
