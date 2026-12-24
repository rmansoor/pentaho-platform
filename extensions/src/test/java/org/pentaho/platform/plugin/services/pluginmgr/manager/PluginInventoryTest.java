/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PluginInventoryTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  Path system;
  List<String> running;
  List<String> messages;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    running = List.of( "cda", "studio-reporting" );
    messages = List.of();
  }

  Path plugin( String folder, String xml ) throws Exception {
    Path dir = Files.createDirectories( system.resolve( folder ) );
    Files.writeString( dir.resolve( "plugin.xml" ), xml );
    return dir;
  }

  Map<String, InstalledPlugin> list() throws Exception {
    return new PluginInventory( system, () -> running, () -> messages ).list().stream()
      .collect( Collectors.toMap( InstalledPlugin::id, Function.identity() ) );
  }

  static final String MANIFEST = "{\"manifestVersion\":1,\"id\":\"studio-reporting\",\"name\":\"Studio Reporting\","
    + "\"version\":\"0.2.0\",\"vendor\":\"Helix\",\"kind\":\"server\",\"license\":\"helix.studio-reporting\","
    + "\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"}}";

  @Test
  public void listsBuiltInPluginsWithTheirVersionXml() throws Exception {
    Path cda = plugin( "cda", "<plugin name=\"cda\" title=\"Community Data Access\"/>" );
    Files.writeString( cda.resolve( "version.xml" ), "<!-- c -->\n<version branch=\"x\">11.1.0.0-SNAPSHOT</version>" );
    Files.createDirectories( system.resolve( "kettle" ) ); // not a plugin: no plugin.xml
    Files.writeString( system.resolve( "pentaho.xml" ), "<x/>" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( List.of( "cda" ), List.copyOf( all.keySet() ) );
    InstalledPlugin p = all.get( "cda" );
    assertTrue( p.builtIn() );
    assertEquals( "Community Data Access", p.name() );
    assertEquals( "11.1.0.0-SNAPSHOT", p.version() );
    assertEquals( InstalledPlugin.Status.RUNNING, p.status() );
    assertNull( p.vendor() );
    assertNull( p.sha256() );
  }

  @Test
  public void listsManagerInstalledPluginsFromTheirManifestAndState() throws Exception {
    plugin( "studio-reporting", "<plugin name=\"studio-reporting\"/>" );
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.manifest( "studio-reporting" ).getParent() );
    Files.writeString( f.manifest( "studio-reporting" ), MANIFEST );
    Files.writeString( f.state(), "{\"version\":1,\"plugins\":{\"studio-reporting\":{\"source\":\"upload:studio-reporting-0.2.0.hpk\","
      + "\"sha256\":\"" + "a".repeat( 64 ) + "\",\"installedAt\":\"2026-12-22T10:00:00Z\",\"installedBy\":\"admin\"}}}" );
    InstalledPlugin p = list().get( "studio-reporting" );
    assertFalse( p.builtIn() );
    assertEquals( "Studio Reporting", p.name() );
    assertEquals( "0.2.0", p.version() );
    assertEquals( "server", p.kind() );
    assertEquals( "helix.studio-reporting", p.license() );
    assertEquals( "upload:studio-reporting-0.2.0.hpk", p.source() );
    assertEquals( "a".repeat( 64 ), p.sha256() );
    assertEquals( "admin", p.installedBy() );
  }

  @Test
  public void aBrokenManifestIsListedAsBuiltInNotAsAnError() throws Exception {
    plugin( "studio-reporting", "<plugin name=\"studio-reporting\"/>" );
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.manifest( "studio-reporting" ).getParent() );
    Files.writeString( f.manifest( "studio-reporting" ), "{not json" );
    Files.writeString( f.state(), "also not json" );
    InstalledPlugin p = list().get( "studio-reporting" );
    assertTrue( p.builtIn() );
    assertEquals( InstalledPlugin.Status.RUNNING, p.status() );
  }

  @Test
  public void aPluginThatDidNotLoadIsFailedWithTheReason() throws Exception {
    Path dir = plugin( "broken", "<plugin name=\"broken\"/>" );
    plugin( "quiet", "<plugin name=\"quiet\"/>" );
    messages = List.of( "Plugin other loaded", "Failed to process plugin in folder " + dir.toAbsolutePath(),
      "PluginManager.ERROR_0011 broken: class org.example.Missing not found" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( InstalledPlugin.Status.FAILED, all.get( "broken" ).status() );
    assertEquals( "PluginManager.ERROR_0011 broken: class org.example.Missing not found", all.get( "broken" ).reason() );
    assertEquals( FailureReason.NOT_REGISTERED, all.get( "broken" ).reasonCode() );
    assertEquals( InstalledPlugin.Status.FAILED, all.get( "quiet" ).status() );
    assertTrue( all.get( "quiet" ).reason().contains( "server log" ) );
    assertEquals( FailureReason.UNKNOWN, all.get( "quiet" ).reasonCode() );
    assertNull( all.get( "quiet" ).reasonSubject() );
    assertNull( "only failed plugins have a reason", all.get( "other" ) == null ? null : all.get( "other" ).reasonCode() );
  }

  /** CWBA-843: the kind of reason is told apart, and the server's install folder is not shown. */
  @Test
  public void theReasonIsToldApartAndTheInstallFolderIsShortened() throws Exception {
    Path badXml = plugin( "bad-xml", "<plugin name=\"bad-xml\"/>" );
    plugin( "no-class", "<plugin name=\"no-class\"/>" );
    plugin( "no-listener", "<plugin name=\"no-listener\"/>" );
    String root = system.toAbsolutePath().toString();
    messages = List.of(
      "SystemPathXmlPluginProvider.ERROR_0001 - Failed to process plugin in " + badXml.toAbsolutePath()
        + " (caused by org.xml.sax.SAXParseException: Content is not allowed in prolog.)",
      "PluginManager.ERROR_0011 - Failed to register plugin no-class (caused by java.lang.ClassNotFoundException: "
        + "org.example.Listener)",
      "PluginManager.ERROR_0011 - Failed to register plugin no-listener (caused by java.lang.IllegalStateException: "
        + "bean init failed in " + root + "/no-listener/plugin.spring.xml)" );
    Map<String, InstalledPlugin> all = list();

    InstalledPlugin xml = all.get( "bad-xml" );
    assertEquals( FailureReason.PLUGIN_XML, xml.reasonCode() );
    assertEquals( "org.xml.sax.SAXParseException: Content is not allowed in prolog.", xml.reasonSubject() );
    assertEquals( "SystemPathXmlPluginProvider.ERROR_0001 - Failed to process plugin in system/bad-xml (caused by "
      + "org.xml.sax.SAXParseException: Content is not allowed in prolog.)", xml.reason() );

    InstalledPlugin cls = all.get( "no-class" );
    assertEquals( FailureReason.CLASS_MISSING, cls.reasonCode() );
    assertEquals( "org.example.Listener", cls.reasonSubject() );

    InstalledPlugin reg = all.get( "no-listener" );
    assertEquals( FailureReason.NOT_REGISTERED, reg.reasonCode() );
    assertEquals( "java.lang.IllegalStateException: bean init failed in system/no-listener/plugin.spring.xml",
      reg.reasonSubject() );
    for ( InstalledPlugin p : all.values() ) {
      assertFalse( p.id(), String.valueOf( p.reason() ).contains( root ) );
    }
  }

  @Test
  public void theRootCauseIsAddedToTheLoadMessage() {
    Exception t = new RuntimeException( "outer", new IllegalStateException( "x", new NoClassDefFoundError(
      "org/example/Gone" ) ) );
    String m = FailureReason.withCause( "PluginManager.ERROR_0011 - Failed to register plugin p", t );
    assertEquals( "PluginManager.ERROR_0011 - Failed to register plugin p (caused by java.lang.NoClassDefFoundError: "
      + "org/example/Gone)", m );
    FailureReason r = FailureReason.of( m, null );
    assertEquals( FailureReason.CLASS_MISSING, r.code() );
    assertEquals( "org.example.Gone", r.subject() );
    // a path anywhere under some pentaho-solutions/system is shortened too
    assertEquals( "in system/p (caused by x)", FailureReason.shorten( "in /opt/x/pentaho-solutions/system/p (caused by x)",
      null ) );
    assertEquals( "msg (caused by java.lang.IllegalStateException: a [b])",
      FailureReason.withCause( "msg", new IllegalStateException( "a (b)" ) ) );
  }

  @Test
  public void theIdComesFromPluginXmlAndAnIdInsideAnotherWordDoesNotCount() throws Exception {
    plugin( "cda-folder", "<plugin name=\"cda\"/>" );
    plugin( "da", "<plugin name=\"da\"/>" );
    messages = List.of( "something about cda failed" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( InstalledPlugin.Status.RUNNING, all.get( "cda-folder" ).status() );
    assertTrue( all.get( "da" ).reason().contains( "server log" ) );
  }

  @Test
  public void aPluginXmlWithoutANameIsLoadedUnderItsTitle() throws Exception {
    // default-plugin: the platform uses the title as the id when there is no name (CWBA-687)
    plugin( "default-plugin", "<plugin title=\"BI Server default plugin\"/>" );
    running = List.of( "BI Server default plugin" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( InstalledPlugin.Status.RUNNING, all.get( "default-plugin" ).status() );
    assertEquals( "BI Server default plugin", all.get( "default-plugin" ).name() );
  }

  @Test
  public void skippedFoldersAreDisabledAndStagedOnesNeedARestart() throws Exception {
    Path off = plugin( "old-plugin", "<plugin name=\"old-plugin\"/>" );
    Files.writeString( off.resolve( ".kettle-ignore" ), "" );
    plugin( "studio-reporting", "<plugin name=\"studio-reporting\"/>" );
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.pending().resolve( "studio-reporting" ) );
    Files.createDirectories( f.pending().resolve( "brand-new" ) );
    PluginInventory inv = new PluginInventory( system, () -> running, () -> messages );
    Map<String, InstalledPlugin> all = inv.list().stream()
      .collect( Collectors.toMap( InstalledPlugin::id, Function.identity() ) );
    assertEquals( InstalledPlugin.Status.DISABLED, all.get( "old-plugin" ).status() );
    assertEquals( InstalledPlugin.Status.RESTART_NEEDED, all.get( "studio-reporting" ).status() );
    assertEquals( InstalledPlugin.Status.RESTART_NEEDED, all.get( "brand-new" ).status() );
    assertTrue( inv.restartNeeded() );
  }

  @Test
  public void noPendingFolderMeansNoRestart() throws Exception {
    plugin( "cda", "<plugin name=\"cda\"/>" );
    assertFalse( new PluginInventory( system, () -> running, () -> messages ).restartNeeded() );
  }

  @Test
  public void theManagersOwnFolderIsNeverAPlugin() throws Exception {
    Path pm = Files.createDirectories( system.resolve( ".plugin-manager" ) );
    Files.writeString( pm.resolve( "plugin.xml" ), "<plugin name=\"x\"/>" );
    assertTrue( list().isEmpty() );
  }

  @Test
  public void pluginXmlWithADoctypeIsNotParsed() throws Exception {
    plugin( "evil", "<?xml version=\"1.0\"?><!DOCTYPE p [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
      + "<plugin name=\"evil\" title=\"&x;\"/>" );
    InstalledPlugin p = list().get( "evil" );
    assertEquals( "evil", p.name() );
  }

  /** The plugins provides.json names come with Helix; others copied in are added; an older provides.json falls back. */
  @Test
  public void pluginsNamedInProvidesComeWithHelix() throws Exception {
    plugin( "helix-prompt-libs", "<plugin name=\"helix-prompt-libs\" title=\"Report prompt libraries\"/>" );
    plugin( "new-shipped", "<plugin name=\"new-shipped\"/>" );
    plugin( "copied-in", "<plugin name=\"copied-in\"/>" );
    // an older provides.json, without a plugins list: the built-in list still knows helix-prompt-libs
    Path provides = Files.createDirectories( system.resolve( ".plugin-manager" ) ).resolve( "provides.json" );
    Files.writeString( provides, "{\"schema\": 1, \"product\": \"helix-server\"}" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( InstalledPlugin.FROM_HELIX, all.get( "helix-prompt-libs" ).origin() );
    assertEquals( InstalledPlugin.FROM_ADDED, all.get( "new-shipped" ).origin() );

    Files.writeString( provides, "{\"schema\": 1, \"product\": \"helix-server\", "
      + "\"plugins\": [\"helix-prompt-libs\", \"new-shipped\"]}" );
    all = list();
    assertEquals( InstalledPlugin.FROM_HELIX, all.get( "helix-prompt-libs" ).origin() );
    assertEquals( InstalledPlugin.FROM_HELIX, all.get( "new-shipped" ).origin() );
    assertEquals( InstalledPlugin.FROM_ADDED, all.get( "copied-in" ).origin() );
  }

  @Test
  public void platformPartsAreMarkedAndLegacyDashboardsCopiedInAreAddedPlugins() throws Exception {
    plugin( "data-access", "<plugin name=\"data-access\"/>" );
    plugin( "cda", "<plugin name=\"cda\" title=\"Community Data Access\"/>" );
    plugin( "pentaho-cdf-dd", "<plugin name=\"pentaho-cdf-dd\"/>" );
    plugin( "monitoring-eventbus-plugin", "<plugin name=\"monitoring-eventbus-plugin\"/>" );
    plugin( "studio-reporting", "<plugin name=\"studio-reporting\"/>" );
    Map<String, InstalledPlugin> all = list();
    assertTrue( all.get( "data-access" ).part() );
    assertEquals( InstalledPlugin.FROM_HELIX, all.get( "data-access" ).origin() );
    // CWBA-773: CDE and CDA are the Legacy dashboards packages; copied in by hand (an upgraded Pentaho) they are
    // plugins added outside the manager, like a Studio plugin copied in
    for ( String id : List.of( "cda", "pentaho-cdf-dd", "studio-reporting" ) ) {
      assertFalse( id, all.get( id ).part() );
      assertEquals( id, InstalledPlugin.FROM_ADDED, all.get( id ).origin() );
      assertNull( id, all.get( id ).neededBy() );
    }
    assertEquals( InstalledPlugin.FROM_HELIX, all.get( "monitoring-eventbus-plugin" ).origin() );
  }

  @Test
  public void aPackageInstalledByThePluginManagerIsAPluginEvenWithAPartsName() throws Exception {
    plugin( "cgg", "<plugin name=\"cgg\"/>" );
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.manifest( "cgg" ).getParent() );
    Files.writeString( f.manifest( "cgg" ), MANIFEST.replace( "studio-reporting", "cgg" ) );
    InstalledPlugin p = list().get( "cgg" );
    assertFalse( p.part() );
    assertEquals( InstalledPlugin.FROM_PACKAGE, p.origin() );
    assertEquals( "0.2.0", p.version() );
  }

  @Test
  public void aTitleKeyIsLookedUpInThePluginsMessagesOrMadeReadable() throws Exception {
    Path da = plugin( "data-access", "<plugin name=\"data-access\" title=\"${title-data-access}\"/>" );
    Files.createDirectories( da.resolve( "resources/messages" ) );
    Files.writeString( da.resolve( "resources/messages/messages.properties" ), "title-data-access=Pentaho Data Access\n" );
    Files.writeString( da.resolve( "resources/messages/messages_de.properties" ), "title-data-access=Pentaho-Datenzugriff\n" );
    plugin( "pentaho-pdi-platform-plugin", "<plugin name=\"pentaho-pdi-platform-plugin\" title=\"${title-pdi-platform-plugin}\"/>" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( "Pentaho Data Access", all.get( "data-access" ).name() );
    assertEquals( "Pentaho pdi platform plugin", all.get( "pentaho-pdi-platform-plugin" ).name() );
    assertEquals( "Pentaho-Datenzugriff", PluginInventory.message( da, "title-data-access", java.util.Locale.GERMANY ) );
    assertEquals( "Pentaho Data Access", PluginInventory.message( da, "title-data-access", java.util.Locale.FRENCH ) );
  }

  @Test
  public void withoutVersionXmlTheVersionComesFromThePluginsOwnJar() throws Exception {
    Path sso = plugin( "helix-sso", "<plugin name=\"helix-sso\"/>" );
    Files.createDirectories( sso.resolve( "lib" ) );
    java.util.jar.Manifest m = new java.util.jar.Manifest();
    m.getMainAttributes().put( java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0" );
    m.getMainAttributes().put( java.util.jar.Attributes.Name.IMPLEMENTATION_VERSION, "1.2.3" );
    try ( java.util.jar.JarOutputStream j = new java.util.jar.JarOutputStream(
      Files.newOutputStream( sso.resolve( "lib/helix-sso-plugin.jar" ) ), m ) ) {
      j.flush();
    }
    Files.writeString( sso.resolve( "lib/other-9.9.jar" ), "" );
    Path tray = plugin( "helix-tray", "<plugin name=\"helix-tray\"/>" );
    Files.createDirectories( tray.resolve( "lib" ) );
    Files.writeString( tray.resolve( "lib/helix-tray-0.4.1.jar" ), "not a jar" );
    Map<String, InstalledPlugin> all = list();
    assertEquals( "1.2.3", all.get( "helix-sso" ).version() );
    assertEquals( "0.4.1", all.get( "helix-tray" ).version() );
  }
}
