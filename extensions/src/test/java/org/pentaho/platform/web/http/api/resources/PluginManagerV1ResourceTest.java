/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Rule;
import org.junit.Test;
import org.pentaho.platform.plugin.services.pluginmgr.manager.InstalledPlugin;
import org.junit.rules.TemporaryFolder;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginInventory;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginManagerFolders;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginStager;
import org.pentaho.platform.plugin.services.pluginmgr.manager.TestHpk;
import org.pentaho.platform.plugin.services.connectors.Connectors;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PluginManagerV1ResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  @org.junit.Before
  @org.junit.After
  public void freshStart() {
    org.pentaho.platform.plugin.services.pluginmgr.manager.SignInSafetyTestAccess.reset();
  }

  PluginManagerV1Resource uploader( java.nio.file.Path system ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return true;
      }

      @Override
      protected String user() {
        return "admin";
      }

      @Override
      protected PluginManagerFolders folders() {
        return new PluginManagerFolders( system );
      }
    };
  }

  static FormDataContentDisposition file( String name ) {
    return FormDataContentDisposition.name( "file" ).fileName( name ).build();
  }

  @Test
  public void theLegacyDashboardsCheckListsFilesAsJsonOrCsvForPluginManagersOnly() throws Exception {
    org.pentaho.platform.plugin.services.pluginmgr.manager.LegacyDashboardFiles.Source repo =
      new org.pentaho.platform.plugin.services.pluginmgr.manager.LegacyDashboardFiles.Source() {
        @Override
        public List<org.pentaho.platform.api.repository2.unified.RepositoryFile> children( String folder ) {
          return "/public".equals( folder ) ? List.of(
            new org.pentaho.platform.api.repository2.unified.RepositoryFile.Builder( "1", "board.wcdf" )
              .path( "/public/board.wcdf" ).build() ) : List.of();
        }

        @Override
        public String text( org.pentaho.platform.api.repository2.unified.RepositoryFile file, int max ) {
          return "";
        }

        @Override
        public String owner( org.pentaho.platform.api.repository2.unified.RepositoryFile file ) {
          return "suzy";
        }
      };
    java.util.function.Function<Boolean, PluginManagerV1Resource> make = ok -> new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return ok;
      }

      @Override
      protected org.pentaho.platform.plugin.services.pluginmgr.manager.LegacyDashboardFiles.Source legacySource() {
        return repo;
      }

      @Override
      protected List<String> registeredPlugins() {
        return List.of( "common-ui" );
      }
    };
    assertEquals( 403, make.apply( false ).legacyDashboards( null ).getStatus() );
    Response json = make.apply( true ).legacyDashboards( null );
    assertEquals( 200, json.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) json.getEntity() );
    assertFalse( body.get( "installed" ).asBoolean() );
    assertEquals( "/public/board.wcdf", body.get( "files" ).get( 0 ).get( "path" ).asText() );
    assertEquals( "suzy", body.get( "files" ).get( 0 ).get( "owner" ).asText() );
    Response csv = make.apply( true ).legacyDashboards( "csv" );
    assertEquals( "path,kind,owner,lastModified\n/public/board.wcdf,wcdf,suzy,\n", csv.getEntity() );
  }

  @Test
  public void onlyAdministratorsMayInstall() {
    Response r = resource( false, null ).stage( new ByteArrayInputStream( new byte[ 0 ] ), file( "a-1.0.0.hpk" ),
      PluginStager.Action.INSTALL );
    assertEquals( 403, r.getStatus() );
  }

  @Test
  public void aRefusalAnswers422WithTheReasonsAndLeavesNoUploadBehind() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system2" ).toPath();
    Response r = uploader( system ).install( new ByteArrayInputStream( "not a zip".getBytes() ),
      file( "../../sales-1.0.0.hpk" ) );
    assertEquals( 422, r.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) r.getEntity() );
    assertEquals( "NOT_A_PACKAGE", body.get( "refusals" ).get( 0 ).get( "reason" ).asText() );
    try ( var left = Files.list( new PluginManagerFolders( system ).uploads() ) ) {
      assertEquals( 0, left.count() );
    }
  }

  /** A package whose manifest names it, but that is refused all the same (no checksums, no signature). */
  static byte[] refusedPackage( String id, String version ) throws java.io.IOException {
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    try ( java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream( bytes ) ) {
      zip.putNextEntry( new java.util.zip.ZipEntry( "helix-plugin.json" ) );
      zip.write( ( "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"version\":\"" + version
        + "\",\"requires\":{\"helix\":\">=9.0.0\"}}" ).getBytes( java.nio.charset.StandardCharsets.UTF_8 ) );
      zip.closeEntry();
    }
    return bytes.toByteArray();
  }

  @Test
  public void aRefusedCheckIsLoggedWithIdVersionAndReasonAndListedUntilCleared() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system-refused" ).toPath();
    PluginManagerV1Resource r = uploader( system );
    List<String> lines = new java.util.ArrayList<>();
    org.apache.logging.log4j.core.LoggerContext ctx =
      (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext( false );
    org.apache.logging.log4j.core.config.LoggerConfig lc = ctx.getConfiguration()
      .getLoggerConfig( org.pentaho.platform.plugin.services.pluginmgr.manager.PluginAudit.LOGGER );
    org.apache.logging.log4j.Level level = lc.getLevel();
    org.apache.logging.log4j.core.appender.AbstractAppender appender =
      new org.apache.logging.log4j.core.appender.AbstractAppender( "CWBA-1223", null, null, true,
        org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY ) {
        @Override
        public void append( org.apache.logging.log4j.core.LogEvent event ) {
          if ( org.pentaho.platform.plugin.services.pluginmgr.manager.PluginAudit.LOGGER.equals( event.getLoggerName() ) ) {
            lines.add( event.getLevel() + " " + event.getMessage().getFormattedMessage() );
          }
        }
      };
    appender.start();
    lc.addAppender( appender, org.apache.logging.log4j.Level.INFO, null );
    lc.setLevel( org.apache.logging.log4j.Level.INFO );
    ctx.updateLoggers();
    try {
      Response refused = r.check( new ByteArrayInputStream( refusedPackage( "connector-duckdb", "2.0.0" ) ),
        file( "connector-duckdb-2.0.0.hpk" ) );
      assertEquals( 422, refused.getStatus() );
      String reason = new ObjectMapper().readTree( (String) refused.getEntity() ).get( "refusals" ).get( 0 )
        .get( "reason" ).asText();

      assertEquals( lines.toString(), 1, lines.size() );
      String line = lines.get( 0 );
      assertTrue( line, line.startsWith( "INFO action=refuse-check plugin=connector-duckdb version=2.0.0 user=admin " ) );
      assertTrue( line, line.contains( "reason=" + reason ) );
      assertTrue( line, line.contains( "file=\"connector-duckdb-2.0.0.hpk\"" ) );
    } finally {
      lc.removeAppender( appender.getName() );
      lc.setLevel( level );
      ctx.updateLoggers();
      appender.stop();
    }

    // and the Plugins page lists it until an administrator clears the list
    JsonNode listed = new ObjectMapper().readTree( (String) r.installed().getEntity() ).get( "refusals" );
    assertEquals( 1, listed.size() );
    assertEquals( "connector-duckdb", listed.get( 0 ).get( "id" ).asText() );
    assertEquals( "2.0.0", listed.get( 0 ).get( "version" ).asText() );
    assertEquals( "check", listed.get( 0 ).get( "what" ).asText() );
    assertEquals( "admin", listed.get( 0 ).get( "user" ).asText() );
    assertFalse( listed.get( 0 ).get( "message" ).asText().isEmpty() );
    assertEquals( 204, r.clearRefusals().getStatus() );
    assertEquals( 0, new ObjectMapper().readTree( (String) r.installed().getEntity() ).get( "refusals" ).size() );
    assertEquals( "nothing left to clear", 404, r.clearRefusals().getStatus() );
  }

  @Test
  public void aPackageThatIsNotAZipIsLoggedByItsFileName() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system-notzip" ).toPath();
    PluginManagerV1Resource r = uploader( system );
    assertEquals( 422, r.install( new ByteArrayInputStream( "not a zip".getBytes() ), file( "odd file.hpk" ) )
      .getStatus() );
    JsonNode listed = new ObjectMapper().readTree( (String) r.installed().getEntity() ).get( "refusals" );
    assertEquals( "odd file.hpk", listed.get( 0 ).get( "id" ).asText() );
    assertEquals( "install", listed.get( 0 ).get( "what" ).asText() );
    assertTrue( listed.get( 0 ).get( "version" ).isNull() );
  }

  @Test
  public void noFileIsARefusal() throws Exception {
    Response r = uploader( tmp.newFolder( "system3" ).toPath() ).upgrade( null, null );
    assertEquals( 422, r.getStatus() );
  }

  @Test
  public void rollbackAndCancelRefuseIdsThatArentPluginIds() throws Exception {
    PluginManagerV1Resource r = uploader( tmp.newFolder( "system4" ).toPath() );
    assertEquals( 404, r.rollback( "../etc" ).getStatus() );
    assertEquals( 404, r.rollback( "A" ).getStatus() );
    assertEquals( 404, r.cancel( "x/y" ).getStatus() );
  }

  @Test
  public void rollbackWithoutAKeptVersionIsRefusedAndCancelWithoutAChangeIs404() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system5" ).toPath();
    Files.createDirectories( system.resolve( ".plugin-manager" ) );
    PluginManagerV1Resource r = uploader( system );
    Response rb = r.rollback( "sales" );
    assertEquals( 422, rb.getStatus() );
    assertTrue( ( (String) rb.getEntity() ).contains( "MISSING_PLUGIN" ) );
    assertEquals( 404, r.cancel( "sales" ).getStatus() );
  }

  @Test
  public void aStagedRollbackCanBeCancelled() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system6" ).toPath();
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.previous().resolve( "sales" ) );
    Files.createDirectories( system.resolve( "sales" ) );
    PluginManagerV1Resource r = uploader( system );
    assertEquals( 200, r.rollback( "sales" ).getStatus() );
    assertTrue( Files.exists( f.action( "sales" ) ) );
    assertEquals( 422, r.rollback( "sales" ).getStatus() ); // one change at a time
    assertEquals( 204, r.cancel( "sales" ).getStatus() );
    assertFalse( Files.exists( f.action( "sales" ) ) );
  }

  /** CWBA-839: the list says which change failed at the last start, and the administrator can dismiss it. */
  @Test
  public void aFailedChangeIsListedAndCanBeDismissed() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system839" ).toPath();
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.root() );
    Files.writeString( f.state(), """
      {"version":1,"history":[
        {"at":"2026-12-23T21:00:00Z","action":"apply-failed","id":"sales","version":"1.0.0","change":"install",
         "message":"step 1 (move) failed"}]}
      """ );
    PluginManagerV1Resource r = new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return true;
      }

      @Override
      protected String user() {
        return "admin";
      }

      @Override
      protected PluginManagerFolders folders() {
        return f;
      }

      @Override
      protected PluginInventory inventory() {
        return new PluginInventory( system, List::of, List::of );
      }
    };
    JsonNode failed = new ObjectMapper().readTree( (String) r.installed().getEntity() ).get( "failedChanges" );
    assertEquals( 1, failed.size() );
    assertEquals( "sales", failed.get( 0 ).get( "id" ).asText() );
    assertEquals( "install", failed.get( 0 ).get( "action" ).asText() );
    assertEquals( "step 1 (move) failed", failed.get( 0 ).get( "message" ).asText() );

    assertEquals( 404, r.dismissFailed( "other" ).getStatus() );
    assertEquals( 404, r.dismissFailed( "../x" ).getStatus() );
    assertEquals( 204, r.dismissFailed( "sales" ).getStatus() );
    assertEquals( 0, new ObjectMapper().readTree( (String) r.installed().getEntity() ).get( "failedChanges" ).size() );
    assertEquals( 403, resource( false, null ).dismissFailed( "sales" ).getStatus() );
  }

  // --- CWBA-576: the plugins' license answers ----------------------------------------------------------------------

  private static InstalledPlugin plugin( String id, String license, boolean builtIn ) {
    return new InstalledPlugin( id, id + " name", "1.0.0", "Helix", "server", license, builtIn,
      InstalledPlugin.Status.RUNNING, null, null, null, null, null, List.of(), false, false, false, null,
      builtIn ? InstalledPlugin.FROM_HELIX : InstalledPlugin.FROM_PACKAGE );
  }

  private static PluginManagerV1Resource licensesResource( boolean admin,
                                                           java.util.function.Function<String, java.util.Map<String, Object>> answers ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return admin;
      }

      @Override
      protected List<InstalledPlugin> installedPlugins() {
        return List.of( plugin( "studio-reporting", "helix.studio-reporting", false ),
          plugin( "connector-vertica", "none", false ), plugin( "legacy", null, true ),
          plugin( "studio-dashboards", "helix.studio-dashboards", false ) );
      }

      @Override
      protected java.util.function.Function<String, java.util.Map<String, Object>> licenseAnswers() {
        return answers;
      }
    };
  }

  private static java.util.Map<String, Object> fakeAnswer( String id ) {
    java.util.Map<String, Object> a = new java.util.LinkedHashMap<>();
    a.put( "licenseId", id );
    a.put( "state", id.endsWith( "reporting" ) ? "LICENSED" : "NOT_LICENSED" );
    a.put( "usable", id.endsWith( "reporting" ) );
    a.put( "reason", "No license is installed (/srv/pentaho-solutions/system/helix-license/.helix-license)" );
    a.put( "reasonCode", "NO_LICENSE" );
    a.put( "endsAt", id.endsWith( "reporting" ) ? "2027-06-30" : null );
    return a;
  }

  @Test
  public void licensesListsThePluginsThatNameALicenseWithTheirAnswer() throws Exception {
    Response r = licensesResource( true, PluginManagerV1ResourceTest::fakeAnswer ).licenses();
    assertEquals( 200, r.getStatus() );
    assertTrue( r.getHeaderString( "Cache-Control" ) == null || r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    JsonNode list = new ObjectMapper().readTree( (String) r.getEntity() ).get( "licenses" );
    assertEquals( "not the one that needs none, not the built-in one", 2, list.size() );
    assertEquals( "studio-reporting", list.get( 0 ).get( "pluginId" ).asText() );
    assertEquals( "helix.studio-reporting", list.get( 0 ).get( "licenseId" ).asText() );
    assertEquals( "LICENSED", list.get( 0 ).get( "state" ).asText() );
    assertTrue( list.get( 0 ).get( "usable" ).asBoolean() );
    assertEquals( "2027-06-30", list.get( 0 ).get( "endsAt" ).asText() );
    assertEquals( "NOT_LICENSED", list.get( 1 ).get( "state" ).asText() );
    assertTrue( "administrators see why", list.get( 1 ).get( "reason" ).asText().contains( "No license" ) );
    for ( JsonNode row : list ) {
      assertEquals( List.of( "pluginId", "name", "licenseId", "state", "usable", "reason", "reasonCode", "endsAt" ),
        fields( row ) );
    }
  }

  private static List<String> fields( JsonNode row ) {
    List<String> names = new java.util.ArrayList<>();
    row.fieldNames().forEachRemaining( names::add );
    return names;
  }

  @Test
  public void usersWhoMayNotManagePluginsSeeTheStatesWithoutTheReasons() throws Exception {
    Response r = licensesResource( false, PluginManagerV1ResourceTest::fakeAnswer ).licenses();
    assertEquals( "the console's menus need it for every user", 200, r.getStatus() );
    JsonNode list = new ObjectMapper().readTree( (String) r.getEntity() ).get( "licenses" );
    assertEquals( 2, list.size() );
    assertEquals( "NOT_LICENSED", list.get( 1 ).get( "state" ).asText() );
    for ( JsonNode row : list ) {
      assertEquals( "no reason, which can name a path of the server", List.of( "pluginId", "name", "licenseId",
        "state", "usable", "endsAt" ), fields( row ) );
      assertFalse( row.has( "reason" ) );
      assertFalse( "nor its code (CWBA-1278)", row.has( "reasonCode" ) );
    }
    assertFalse( "nothing of the reason anywhere", r.getEntity().toString().contains( "helix-license" ) );
  }

  @Test
  public void licensesWithoutTheServiceIs503() {
    assertEquals( 503, licensesResource( true, null ).licenses().getStatus() );
  }

  @Test
  public void onlyAdministratorsMayRollBackOrCancel() {
    assertEquals( 403, resource( false, null ).rollback( "sales" ).getStatus() );
    assertEquals( 403, resource( false, null ).cancel( "sales" ).getStatus() );
  }

  @Test
  public void removeKeepsDataUnlessConfirmedWithTheId() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system7" ).toPath();
    Files.createDirectories( system.resolve( "sales" ) );
    Files.writeString( system.resolve( "sales/plugin.xml" ), "<plugin name=\"sales\"/>" );
    PluginManagerFolders f = new PluginManagerFolders( system );
    PluginManagerV1Resource r = uploader( system );
    assertEquals( "CONFIRM", reason( r.remove( "sales", "{\"removeData\":true,\"confirm\":\"sale\"}" ) ) );
    assertFalse( Files.exists( f.action( "sales" ) ) );
    Response ok = r.remove( "sales", "{\"removeData\":true,\"confirm\":\"sales\"}" );
    assertEquals( 200, ok.getStatus() );
    JsonNode a = new ObjectMapper().readTree( f.action( "sales" ).toFile() );
    assertEquals( "remove", a.get( "action" ).asText() );
    assertTrue( a.get( "removeData" ).asBoolean() );
    assertEquals( 204, r.cancel( "sales" ).getStatus() );
    assertEquals( 200, r.remove( "sales", "" ).getStatus() );
    assertFalse( new ObjectMapper().readTree( f.action( "sales" ).toFile() ).get( "removeData" ).asBoolean() );
    assertTrue( Files.exists( system.resolve( "sales/plugin.xml" ) ) ); // nothing moves before the restart
  }

  PluginManagerV1Resource withConnections( java.nio.file.Path system, List<String[]> saved, boolean[] asked ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return true;
      }

      @Override
      protected String user() {
        return "admin";
      }

      @Override
      protected PluginManagerFolders folders() {
        return new PluginManagerFolders( system );
      }

      @Override
      protected List<org.pentaho.database.model.IDatabaseConnection> connections() {
        // the caller can't read connections whose names start with "secret"
        return allConnections().stream().filter( c -> !c.getName().startsWith( "secret" ) ).toList();
      }

      @Override
      protected List<org.pentaho.database.model.IDatabaseConnection> allConnections() {
        asked[ 0 ] = true;
        List<org.pentaho.database.model.IDatabaseConnection> out = new java.util.ArrayList<>();
        for ( String[] c : saved ) {
          org.pentaho.database.model.DatabaseConnection d = new org.pentaho.database.model.DatabaseConnection();
          d.setName( c[ 0 ] );
          d.setDatabaseType( new org.pentaho.database.model.DatabaseType( c[ 1 ], c[ 1 ], List.of(), -1, null ) );
          out.add( d );
        }
        return out;
      }
    };
  }

  static void connectorPlugin( java.nio.file.Path system, String plugin, String connector ) throws Exception {
    java.nio.file.Path c = Files.createDirectories( system.resolve( plugin + "/connectors/" + connector ) );
    Files.writeString( system.resolve( plugin + "/plugin.xml" ), "<plugin name=\"" + plugin + "\"/>" );
    Files.writeString( c.resolve( "connector.json" ), "{\"descriptorVersion\":1,\"id\":\"" + connector + "\"}" );
  }

  /** CWBA-632: a plugin whose connectors connections use isn't removed; the answer names them. */
  @Test
  public void aConnectorPluginInUseIsNotRemoved() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system-cwba632" ).toPath();
    connectorPlugin( system, "connector-acme", "acme-db" );
    List<String[]> saved = new java.util.ArrayList<>();
    saved.add( new String[] { "Sales", "CONNECTOR_ACME_DB" } );
    saved.add( new String[] { "hr", "CONNECTOR_ACME_DB" } );
    saved.add( new String[] { "Other", "POSTGRESQL" } );
    for ( int i = 0; i < 25; i++ ) {
      saved.add( new String[] { "bulk" + ( 100 + i ), "CONNECTOR_ACME_DB" } );
    }
    boolean[] asked = { false };
    PluginManagerV1Resource r = withConnections( system, saved, asked );
    PluginManagerFolders f = new PluginManagerFolders( system );

    Response no = r.remove( "connector-acme", null );
    assertEquals( 409, no.getStatus() );
    assertEquals( "IN_USE", reason( no ) );
    JsonNode body = new ObjectMapper().readTree( (String) no.getEntity() );
    String message = body.get( "refusals" ).get( 0 ).get( "message" ).asText();
    assertTrue( message, message.contains( "27 connections: bulk100, bulk101" ) );
    assertTrue( message, message.contains( " and 7 more" ) );
    assertTrue( message, message.contains( "turn the plugin off instead" ) );
    assertFalse( message, message.contains( "Other" ) );
    assertEquals( 27, body.get( "connections" ).size() );
    assertFalse( "nothing staged", Files.exists( f.action( "connector-acme" ) ) );
    // removing never touches the connections: the resource only lists them
    assertEquals( 28, saved.size() );

    // once no connection uses it, it is removed as before
    saved.removeIf( c -> c[ 1 ].startsWith( "CONNECTOR_" ) );
    assertEquals( 200, r.remove( "connector-acme", null ).getStatus() );
    assertTrue( Files.exists( f.action( "connector-acme" ) ) );
  }

  /** CWBA-704: connections the caller can't read still count, but aren't named. */
  @Test
  public void connectionsTheCallerCantReadCountButArentNamed() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system-cwba704" ).toPath();
    connectorPlugin( system, "connector-acme", "acme-db" );
    List<String[]> saved = new java.util.ArrayList<>();
    saved.add( new String[] { "secret-payroll", "CONNECTOR_ACME_DB" } );
    saved.add( new String[] { "secret-hr", "CONNECTOR_ACME_DB" } );
    boolean[] asked = { false };
    PluginManagerV1Resource r = withConnections( system, saved, asked );

    Response onlyHidden = r.remove( "connector-acme", null );
    assertEquals( 409, onlyHidden.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) onlyHidden.getEntity() );
    String message = body.get( "refusals" ).get( 0 ).get( "message" ).asText();
    assertTrue( message, message.contains( "used by 2 connections: 2 connections you can't see." ) );
    assertFalse( message, message.contains( "secret" ) );
    assertEquals( 0, body.get( "connections" ).size() );
    assertEquals( 2, body.get( "hiddenConnections" ).asInt() );

    saved.add( new String[] { "Sales", "CONNECTOR_ACME_DB" } );
    message = new ObjectMapper().readTree( (String) r.remove( "connector-acme", null ).getEntity() )
      .get( "refusals" ).get( 0 ).get( "message" ).asText();
    assertTrue( message, message.contains( "used by 3 connections: Sales and 2 connections you can't see." ) );
    assertFalse( Files.exists( new PluginManagerFolders( system ).action( "connector-acme" ) ) );
  }

  @Test
  public void aPluginWithoutConnectorsIsRemovedWithoutListingConnections() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system-cwba632b" ).toPath();
    Files.createDirectories( system.resolve( "sales" ) );
    Files.writeString( system.resolve( "sales/plugin.xml" ), "<plugin name=\"sales\"/>" );
    boolean[] asked = { false };
    List<String[]> saved = new java.util.ArrayList<>();
    saved.add( new String[] { "x", "CONNECTOR_SALES" } );
    assertEquals( 200, withConnections( system, saved, asked ).remove( "sales", null ).getStatus() );
    assertFalse( asked[ 0 ] );
  }

  @Test
  public void removeOrToggleOfWhatIsNotInstalledIs404Or422() throws Exception {
    PluginManagerV1Resource r = uploader( tmp.newFolder( "system8" ).toPath() );
    assertEquals( 422, r.remove( "nothing", null ).getStatus() );
    assertEquals( 404, r.disable( "nothing" ).getStatus() );
    assertEquals( 404, r.enable( "../x" ).getStatus() );
    assertEquals( 403, resource( false, null ).disable( "sales" ).getStatus() );
    assertEquals( 403, resource( false, null ).remove( "sales", null ).getStatus() );
  }

  @Test
  public void everyChangingEndpointNeedsManagePlugins() {
    PluginManagerV1Resource r = resource( false, null );
    for ( Response res : List.of( r.installed(),
      r.check( new ByteArrayInputStream( new byte[ 0 ] ), file( "a-1.0.0.hpk" ) ),
      r.signInCheck( "{}" ),
      r.install( new ByteArrayInputStream( new byte[ 0 ] ), file( "a-1.0.0.hpk" ) ),
      r.upgrade( new ByteArrayInputStream( new byte[ 0 ] ), file( "a-1.0.0.hpk" ) ),
      r.rollback( "sales" ), r.cancel( "sales" ), r.disable( "sales" ), r.enable( "sales" ),
      r.remove( "sales", null ), r.dismissFailed( "sales" ) ) ) {
      assertEquals( 403, res.getStatus() );
    }
  }

  @Test
  public void thePermissionIsManagePlugins() throws Exception {
    assertEquals( "org.pentaho.helix.plugins.manage",
      org.pentaho.platform.security.policy.rolebased.actions.ManagePluginsAction.NAME );
  }

  /** A resource whose local administrator check accepts admin/right, and that sends {@code ticket[0]}. */
  PluginManagerV1Resource guarded( java.nio.file.Path system, String[] ticket ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return true;
      }

      @Override
      protected String user() {
        return "admin";
      }

      @Override
      protected PluginManagerFolders folders() {
        return new PluginManagerFolders( system );
      }

      @Override
      protected String signInTicket() {
        return ticket[ 0 ];
      }

      @Override
      protected LocalAdministratorCheck localAdministratorCheck() {
        return new LocalAdministratorCheck() {
          @Override
          public boolean passes( String user, String password ) {
            return "admin".equals( user ) && "right".equals( password );
          }
        };
      }
    };
  }

  static String reason( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() ).get( "refusals" ).get( 0 ).get( "reason" ).asText();
  }

  @Test
  public void helixSsoIsRemovedOrTurnedOffOnlyAfterALocalAdministratorCheck() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system9" ).toPath();
    Files.createDirectories( system.resolve( "helix-sso" ) );
    Files.writeString( system.resolve( "helix-sso/plugin.xml" ), "<plugin name=\"helix-sso\"/>" );
    String[] ticket = { null };
    PluginManagerV1Resource r = guarded( system, ticket );

    Response no = r.remove( "helix-sso", null );
    assertEquals( 422, no.getStatus() );
    assertEquals( "SIGN_IN_SAFETY", reason( no ) );
    assertEquals( "SIGN_IN_SAFETY", reason( r.disable( "helix-sso" ) ) );
    assertEquals( "SIGN_IN_SAFETY", reason( r.rollback( "helix-sso" ) ) );
    assertFalse( Files.exists( new PluginManagerFolders( system ).action( "helix-sso" ) ) );

    Response wrong = r.signInCheck( "{\"user\":\"admin\",\"password\":\"wrong\"}" );
    assertEquals( "SIGN_IN_CHECK", reason( wrong ) );
    assertFalse( ( (String) wrong.getEntity() ).contains( "wrong\"" ) );

    Response ok = r.signInCheck( "{\"user\":\"admin\",\"password\":\"right\"}" );
    assertEquals( 200, ok.getStatus() );
    ticket[ 0 ] = new ObjectMapper().readTree( (String) ok.getEntity() ).get( "ticket" ).asText();
    assertEquals( 200, r.disable( "helix-sso" ).getStatus() );
    // one use: turning it on again needs no check, turning it off again does
    assertEquals( 200, r.enable( "helix-sso" ).getStatus() );
    assertEquals( "SIGN_IN_SAFETY", reason( r.disable( "helix-sso" ) ) );

    ok = r.signInCheck( "{\"user\":\"admin\",\"password\":\"right\"}" );
    ticket[ 0 ] = new ObjectMapper().readTree( (String) ok.getEntity() ).get( "ticket" ).asText();
    assertEquals( 200, r.remove( "helix-sso", null ).getStatus() );
  }

  @Test
  public void otherPluginsNeedNoCheck() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system10" ).toPath();
    Files.createDirectories( system.resolve( "sales" ) );
    Files.writeString( system.resolve( "sales/plugin.xml" ), "<plugin name=\"sales\"/>" );
    PluginManagerV1Resource r = guarded( system, new String[] { null } );
    assertEquals( 200, r.disable( "sales" ).getStatus() );
    assertEquals( 200, r.remove( "sales", null ).getStatus() );
  }

  @Test
  public void fiveWrongChecksStopTheCheck() throws Exception {
    PluginManagerV1Resource r = guarded( tmp.newFolder( "system11" ).toPath(), new String[] { null } );
    for ( int i = 0; i < 5; i++ ) {
      assertEquals( 422, r.signInCheck( "{\"user\":\"admin\",\"password\":\"x\"}" ).getStatus() );
    }
    assertEquals( 429, r.signInCheck( "{\"user\":\"admin\",\"password\":\"right\"}" ).getStatus() );
    assertEquals( 403, resource( false, null ).signInCheck( "{}" ).getStatus() );
  }

  @Test
  public void receiveStopsAtTheLimit() throws Exception {
    java.nio.file.Path to = tmp.newFile().toPath();
    assertTrue( PluginManagerV1Resource.receive( new ByteArrayInputStream( new byte[ 10 ] ), to, 10 ) );
    assertFalse( PluginManagerV1Resource.receive( new ByteArrayInputStream( new byte[ 11 ] ), to, 10 ) );
  }

  PluginManagerV1Resource resource( boolean admin, PluginInventory inventory ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return admin;
      }

      @Override
      protected PluginInventory inventory() {
        return inventory;
      }
    };
  }

  @Test
  public void onlyAdministratorsMayList() {
    Response r = resource( false, null ).installed();
    assertEquals( 403, r.getStatus() );
  }

  @Test
  public void listsThePluginsAsJson() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system" ).toPath();
    Files.createDirectories( system.resolve( "cda" ) );
    Files.writeString( system.resolve( "cda/plugin.xml" ), "<plugin name=\"cda\"/>" );
    Response r = resource( true, new PluginInventory( system, () -> List.of( "cda" ), List::of ) ).installed();
    assertEquals( 200, r.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) r.getEntity() );
    assertFalse( body.get( "restartNeeded" ).asBoolean() );
    JsonNode cda = body.get( "plugins" ).get( 0 );
    assertEquals( "cda", cda.get( "id" ).asText() );
    assertEquals( "running", cda.get( "status" ).asText() );
    assertTrue( cda.get( "builtIn" ).asBoolean() );
    assertTrue( cda.has( "sha256" ) );
    assertFalse( cda.get( "samples" ).asBoolean() );      // CWBA-1127: no samples/samples.json
  }

  @Test
  public void theOlderPluginManagerPathsAreLeftToTheirResource() throws Exception {
    assertEquals( "/plugin-manager/", PluginManagerResource.class.getAnnotation( Path.class ).value() );
    assertEquals( "/plugin-manager/v1", PluginManagerV1Resource.class.getAnnotation( Path.class ).value() );
    for ( String m : List.of( "getOverlays", "getPluginPerpectives", "getPluginIds", "getPluginSetting", "getPluginSettings" ) ) {
      assertTrue( m, java.util.Arrays.stream( PluginManagerResource.class.getMethods() ).anyMatch( x -> x.getName().equals( m ) ) );
    }
  }

  // ---- CWBA-633: a connector added at once passes exactly the checks of a staged install ----

  PluginManagerV1Resource asCaller( java.nio.file.Path system, boolean mayManagePlugins ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return mayManagePlugins;
      }

      @Override
      protected String user() {
        return "someone";
      }

      @Override
      protected PluginManagerFolders folders() {
        return new PluginManagerFolders( system );
      }
    };
  }

  java.nio.file.Path liveSystem( String name, java.security.KeyPair trusted ) throws Exception {
    java.nio.file.Path system = tmp.newFolder( name ).toPath();
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( f.root() );
    Files.writeString( f.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
    Files.writeString( f.trustedKeys(), TestHpk.trustedKeysJson( "test-key", trusted ) );
    // allow-unsigned is off: no plugin-manager.properties
    Connectors.start( system );
    return system;
  }

  TestHpk h2Connector( String id, String connectorId ) throws Exception {
    byte[] h2 = Files.readAllBytes( java.nio.file.Paths.get( org.h2.Driver.class.getProtectionDomain().getCodeSource()
      .getLocation().toURI() ) );
    return TestHpk.connector( id, "1.0.0", connectorId, h2 );
  }

  Response install( PluginManagerV1Resource r, TestHpk p ) throws Exception {
    java.nio.file.Path file = p.write( tmp.newFolder().toPath() );
    try ( var in = Files.newInputStream( file ) ) {
      return r.install( in, file( p.fileName() ) );
    }
  }

  void nothingApplied( java.nio.file.Path system, String id, String connectorId ) {
    assertFalse( "not put in place", Files.exists( system.resolve( id ) ) );
    assertFalse( "not staged", Files.exists( new PluginManagerFolders( system ).action( id ) ) );
    assertTrue( "not loaded", Connectors.registry().orElseThrow().connector( connectorId ).isEmpty() );
  }

  /** CWBA-840: the check says whether the install will be added at once, so the question can say so. */
  @Test
  public void theCheckSaysWhenAnInstallAppliesAtOnce() throws Exception {
    try {
      java.security.KeyPair key = TestHpk.newKey();
      java.nio.file.Path system = liveSystem( "live-check", key );
      PluginManagerV1Resource r = asCaller( system, true );
      assertTrue( checked( r, h2Connector( "connector-check", "h2check" ).signedBy( key ) ).get( "appliesNow" )
        .asBoolean() );
      assertFalse( "nothing staged", Files.exists( new PluginManagerFolders( system ).action( "connector-check" ) ) );
      // more than connectors: waits for the next start
      assertFalse( checked( r, h2Connector( "connector-lib", "h2lib" ).text( "server/lib/extra.jar", "x" ).signedBy( key ) )
        .get( "appliesNow" ).asBoolean() );
    } finally {
      Connectors.stop();
    }
  }

  JsonNode checked( PluginManagerV1Resource r, TestHpk p ) throws Exception {
    java.nio.file.Path file = p.write( tmp.newFolder().toPath() );
    try ( var in = Files.newInputStream( file ) ) {
      Response res = r.check( in, file( p.fileName() ) );
      assertEquals( String.valueOf( res.getEntity() ), 200, res.getStatus() );
      return new ObjectMapper().readTree( (String) res.getEntity() );
    }
  }

  @Test
  public void anUnsignedConnectorPluginNeverAppliesAtOnce() throws Exception {
    try {
      java.nio.file.Path system = liveSystem( "live-unsigned", TestHpk.newKey() );
      Response r = install( asCaller( system, true ), h2Connector( "connector-unsigned", "h2unsigned" ) );
      assertEquals( 422, r.getStatus() );
      assertTrue( (String) r.getEntity(), ( (String) r.getEntity() ).contains( "UNSIGNED" ) );
      nothingApplied( system, "connector-unsigned", "h2unsigned" );

      // signed by a key that isn't trusted: refused the same way
      Response other = install( asCaller( system, true ), h2Connector( "connector-other", "h2other" )
        .signedBy( TestHpk.newKey() ) );
      assertEquals( 422, other.getStatus() );
      nothingApplied( system, "connector-other", "h2other" );
    } finally {
      Connectors.stop();
    }
  }

  @Test
  public void anInstallWithoutManagePluginsNeverAppliesAtOnce() throws Exception {
    try {
      java.security.KeyPair key = TestHpk.newKey();
      java.nio.file.Path system = liveSystem( "live-denied", key );
      Response r = install( asCaller( system, false ), h2Connector( "connector-denied", "h2denied" ).signedBy( key ) );
      assertEquals( 403, r.getStatus() );
      nothingApplied( system, "connector-denied", "h2denied" );
    } finally {
      Connectors.stop();
    }
  }

  @Test
  public void aSignedConnectorPluginFromAnAdministratorAppliesAtOnce() throws Exception {
    try {
      java.security.KeyPair key = TestHpk.newKey();
      java.nio.file.Path system = liveSystem( "live-ok", key );
      Response r = install( asCaller( system, true ), h2Connector( "connector-ok", "h2ok" ).signedBy( key ) );
      assertEquals( (String) r.getEntity(), 200, r.getStatus() );
      JsonNode body = new ObjectMapper().readTree( (String) r.getEntity() );
      assertEquals( "test-key", body.get( "signedBy" ).asText() );
      assertTrue( body.get( "appliedNow" ).asBoolean() );
      assertFalse( body.get( "restartNeeded" ).asBoolean() );
      assertTrue( Connectors.registry().orElseThrow().connector( "h2ok" ).isPresent() );
      // the install was recorded like any staged one: staged by the caller, then applied
      String state = Files.readString( new PluginManagerFolders( system ).state() );
      assertTrue( state, state.contains( "stage-install" ) && state.contains( "someone" ) );
    } finally {
      Connectors.stop();
    }
  }
}
