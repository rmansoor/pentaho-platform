/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The samples importer's rules (CWBA-1119), one test each, on a package made here and a repository held in memory: the
 * import, the re-import that does nothing, adopting the package's own (or an earlier) version, keeping what a user
 * changed, a deleted sample that stays deleted, a piece the importer dropped, the cap on failed starts, the checksums,
 * and one broken package beside a good one.
 */
public class SamplePackagesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  static final String FOLDER = "/public/Retail";
  private static final String REPORT = FOLDER + "/Reports/Sales.prpt";
  private static final String OTHER_REPORT = FOLDER + "/Reports/Stock.prpt";
  private static final String PIPELINE = FOLDER + "/Pipelines/Monthly.ktr";
  private static final byte[] REPORT_BYTES = "report v2".getBytes( StandardCharsets.UTF_8 );
  private static final byte[] REPORT_V1 = "report v1".getBytes( StandardCharsets.UTF_8 );
  private static final byte[] REPORT_V3 = "report v3".getBytes( StandardCharsets.UTF_8 );
  private static final byte[] OTHER_BYTES = "stock".getBytes( StandardCharsets.UTF_8 );
  private static final byte[] PIPELINE_BYTES = "<transformation/>".getBytes( StandardCharsets.UTF_8 );
  static final byte[] XMI = "<xmi/>".getBytes( StandardCharsets.UTF_8 );
  static final byte[] SCHEMA = "<Schema/>".getBytes( StandardCharsets.UTF_8 );
  // CWBA-1431: what an earlier samples.zip shipped
  static final byte[] SCHEMA_V1 = "<Schema v1/>".getBytes( StandardCharsets.UTF_8 );
  static final byte[] XMI_V1 = "<xmi v1/>".getBytes( StandardCharsets.UTF_8 );

  /** The repository, the records and the importer, in memory. */
  static final class Fake implements SamplePackages.Environment {
    final List<SamplePackages.Installed> installed = new ArrayList<>();
    final Map<String, Map<String, String>> checksums = new LinkedHashMap<>();
    final Map<String, byte[]> files = new TreeMap<>();
    final Map<String, String> nodeVersions = new TreeMap<>();
    final Map<String, byte[]> domains = new TreeMap<>();
    final Map<String, byte[]> catalogs = new TreeMap<>();
    /** Connection name to its identifying fields, as {@link SamplePackages#connectionFields}. */
    final Map<String, String> connections = new TreeMap<>();
    final Set<String> folders = new TreeSet<>();
    /** CWBA-1431: node files nobody saved since their import (the rest count as saved). */
    final Set<String> savedOnlyByImport = new TreeSet<>();
    final Map<String, String> records = new TreeMap<>();
    final List<String> importedZips = new ArrayList<>();
    final List<Set<String>> importedEntries = new ArrayList<>();
    final List<byte[]> importedZipBytes = new ArrayList<>();
    /** Pieces the fake importer drops, as the real one does when one file fails. */
    final Set<String> dropOnImport = new TreeSet<>();
    boolean listFails;
    /** The content types the server serves; both engines by default. */
    final Set<String> served = new TreeSet<>( Set.of( "prpt", "ktr" ) );
    final List<String> deleted = new ArrayList<>();
    final Set<String> scheduled = new TreeSet<>();
    boolean schedulesFail;
    // CWBA-1121
    /** Packages the Plugin Manager still has but that aren't listed as installed (turned off). */
    final Set<String> turnedOff = new TreeSet<>();
    final Map<String, String> fileIds = new TreeMap<>();
    final Set<String> notInPlace = new TreeSet<>();
    final Map<String, String> passwords = new TreeMap<>();
    final List<String> referrers = new ArrayList<>();
    final List<String> deletedModels = new ArrayList<>();
    final List<String> replacedZips = new ArrayList<>();
    private int nextId;

    @Override
    public List<String> recordIds() {
      return new ArrayList<>( records.keySet() );
    }

    @Override
    public boolean isInstalled( String id ) {
      return turnedOff.contains( id ) || installed.stream().anyMatch( i -> i.id().equals( id ) );
    }

    @Override
    public void deleteRecord( String id ) {
      records.remove( id );
    }

    /** As the platform's importer with overwrite: files updated in place, models and catalogs replaced. */
    @Override
    public void replaceZip( String name, byte[] zip ) throws Exception {
      replacedZips.add( name );
      Map<String, byte[]> entries = unzip( zip );
      String manifest = new String( entries.get( "exportManifest.xml" ), StandardCharsets.UTF_8 );
      for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
        String path = "/" + e.getKey();
        if ( e.getKey().endsWith( "/" ) || !e.getKey().startsWith( "public/" ) ) {
          continue;
        }
        if ( path.endsWith( ".ktr" ) ) {
          nodeVersions.put( path, "2.0" );
        } else {
          files.put( path, e.getValue() );
        }
        if ( notInPlace.contains( path ) ) {
          fileIds.put( path, "id" + ( ++nextId ) );   // made again
        }
      }
      if ( manifest.contains( "domainId=\"retail\"" ) ) {
        domains.put( "retail", entries.get( "retail.xmi" ) );
      }
      if ( manifest.contains( "<catalogName>Retail</catalogName>" ) ) {
        catalogs.put( "Retail", entries.get( "Retail.mondrian.xml" ) );
      }
    }

    @Override
    public Optional<String> fileId( String path ) {
      return files.containsKey( path ) || nodeVersions.containsKey( path )
        ? Optional.of( fileIds.computeIfAbsent( path, k -> "id" + ( ++nextId ) ) ) : Optional.empty();
    }

    @Override
    public boolean replacesInPlace( String path ) {
      return !notInPlace.contains( path );
    }

    /** As the legacy samples' scan: a file names it when its text holds the name as a word. */
    @Override
    public Map<String, List<String>> uses( java.util.Collection<String> names, Set<String> except ) {
      Map<String, List<String>> out = new LinkedHashMap<>();
      for ( Map.Entry<String, byte[]> f : files.entrySet() ) {
        if ( except.contains( f.getKey() ) ) {
          continue;
        }
        String text = new String( f.getValue(), StandardCharsets.UTF_8 );
        for ( String n : names ) {
          if ( java.util.regex.Pattern.compile( "(?<![A-Za-z0-9_-])" + java.util.regex.Pattern.quote( n )
            + "(?![A-Za-z0-9_-])" ).matcher( text ).find() ) {
            out.computeIfAbsent( n, k -> new ArrayList<>() ).add( f.getKey() );
          }
        }
      }
      return out;
    }

    /** The package's model and catalog both use its connection, Retail. */
    @Override
    public List<String> modelsUsing( String connection, java.util.Collection<String> exceptCatalogs,
                                     java.util.Collection<String> exceptDomains ) {
      List<String> out = new ArrayList<>();
      if ( connection.equals( "Retail" ) && catalogs.containsKey( "Retail" ) && !exceptCatalogs.contains( "Retail" ) ) {
        out.add( "catalog Retail" );
      }
      if ( connection.equals( "Retail" ) && domains.containsKey( "retail" ) && !exceptDomains.contains( "retail" ) ) {
        out.add( "domain retail" );
      }
      return out;
    }

    @Override
    public List<String> referrers( String connection ) {
      return referrers;
    }

    @Override
    public void deleteCatalog( String name ) {
      catalogs.remove( name );
      deletedModels.add( "catalog:" + name );
    }

    @Override
    public void deleteDomain( String id ) {
      domains.remove( id );
      deletedModels.add( "domain:" + id );
    }

    @Override
    public void deleteConnection( String name ) {
      connections.remove( name );
      passwords.remove( name );
      deletedModels.add( "connection:" + name );
    }

    @Override
    public Optional<String> connectionPasswordHash( String name, String salt ) {
      return connections.containsKey( name ) ? Optional.of( passwordHash( salt, passwords.getOrDefault( name, "" ) ) )
        : Optional.empty();
    }

    @Override
    public String passwordHash( String salt, String password ) {
      return SamplePackages.sha256( ( salt + "\n" + password ).getBytes( StandardCharsets.UTF_8 ) );
    }

    // CWBA-1123
    /** Role name to its permissions. */
    final Map<String, List<String>> roles = new TreeMap<>();
    final Map<String, List<String>> members = new TreeMap<>();
    /** As LDAP, JDBC or single sign-on: roles can't be created. */
    boolean rolesReadOnly;
    final List<String> deletedRoles = new ArrayList<>();
    /** How many zips had been imported when each role was created: the roles come before the models. */
    final Map<String, Integer> zipsBeforeRole = new TreeMap<>();

    @Override
    public Optional<List<String>> rolePermissions( String role ) {
      return roles.containsKey( role ) ? Optional.of( roles.get( role ).stream().sorted().distinct().toList() ) : Optional.empty();
    }

    @Override
    public boolean createRole( String role, List<String> permissions ) {
      if ( rolesReadOnly ) {
        return false;
      }
      zipsBeforeRole.put( role, importedZips.size() );
      roles.put( role, new ArrayList<>( permissions ) );
      return true;
    }

    @Override
    public void setRolePermissions( String role, List<String> permissions ) {
      roles.put( role, new ArrayList<>( permissions ) );
    }

    @Override
    public List<String> roleMembers( String role ) {
      return members.getOrDefault( role, List.of() );
    }

    @Override
    public void deleteRole( String role ) {
      roles.remove( role );
      deletedRoles.add( role );
    }

    // CWBA-1468
    /** Databases of packages that left the Plugin Manager, still served: name to package id. */
    final Map<String, String> retiring = new TreeMap<>();
    /** The decisions, in order: "name kept" or "name renamed". */
    final List<String> decisions = new ArrayList<>();
    /** A decision that fails, as a database that can't be renamed. */
    boolean decisionFails;

    @Override
    public Map<String, String> retiringDatabases() {
      return new TreeMap<>( retiring );
    }

    @Override
    public void decideDatabase( String name, boolean keep ) throws IOException {
      if ( decisionFails ) {
        throw new IOException( "can't rename" );
      }
      retiring.remove( name );
      decisions.add( name + ( keep ? " kept" : " renamed" ) );
    }

    // CWBA-1126
    /** data-access's installer; null while it isn't registered. */
    FakeDatasets datasets;
    /** data-access's old marker, as stored; null when there is none. */
    String oldMarker;

    @Override
    public Optional<SampleDatasetInstaller> datasetInstaller() {
      return Optional.ofNullable( datasets );
    }

    @Override
    public Optional<byte[]> oldDatasetsMarker() {
      return oldMarker == null ? Optional.empty() : Optional.of( oldMarker.getBytes( StandardCharsets.UTF_8 ) );
    }

    @Override
    public Optional<Set<String>> scheduledFiles() {
      return schedulesFail ? Optional.empty() : Optional.of( scheduled );
    }

    @Override
    public Set<String> servedTypes() {
      return served;
    }

    @Override
    public void deleteFile( String path ) {
      deleted.add( path );
      files.remove( path );
      nodeVersions.remove( path );
    }

    @Override
    public boolean deleteFolderIfEmpty( String path ) {
      String prefix = path + "/";
      boolean empty = files.keySet().stream().noneMatch( f -> f.startsWith( prefix ) )
        && nodeVersions.keySet().stream().noneMatch( f -> f.startsWith( prefix ) )
        && folders.stream().noneMatch( f -> f.startsWith( prefix ) );
      if ( empty && folders.remove( path ) ) {
        deleted.add( path + "/" );
        return true;
      }
      return false;
    }

    @Override
    public List<SamplePackages.Installed> installed() throws IOException {
      if ( listFails ) {
        throw new IOException( "state.json is broken" );
      }
      return installed;
    }

    @Override
    public Optional<Map<String, String>> installedChecksums( Path folder ) {
      return Optional.ofNullable( checksums.get( folder.getFileName().toString() ) );
    }

    @Override
    public Optional<String> fileState( String path ) {
      if ( path.endsWith( ".ktr" ) ) {
        return Optional.ofNullable( nodeVersions.get( path ) ).map( v -> "node:" + v + ":0" );
      }
      return Optional.ofNullable( files.get( path ) ).map( b -> "sha256:" + SamplePackages.sha256( b ) );
    }

    @Override
    public boolean savedOnlyByImport( String path ) {
      return savedOnlyByImport.contains( path );
    }

    @Override
    public Optional<String> domainState( String id ) {
      return Optional.ofNullable( domains.get( id ) ).map( b -> "sha256:" + SamplePackages.sha256( b ) );
    }

    @Override
    public Optional<String> catalogState( String name ) {
      return Optional.ofNullable( catalogs.get( name ) ).map( b -> "sha256:" + SamplePackages.sha256( b ) );
    }

    @Override
    public Optional<String> connectionState( String name ) {
      return Optional.ofNullable( connections.get( name ) );
    }

    @Override
    public boolean folderExists( String path ) {
      return folders.contains( path );
    }

    @Override
    public Optional<String> readRecord( String id ) {
      return Optional.ofNullable( records.get( id ) );
    }

    @Override
    public void writeRecord( String id, String json ) {
      records.put( id, json );
    }

    /** As the platform's importer: what the manifest names, never over anything that is there. */
    @Override
    public void importZip( String name, byte[] zip ) throws Exception {
      importedZips.add( name );
      importedZipBytes.add( zip );
      Map<String, byte[]> entries = unzip( zip );
      importedEntries.add( new TreeSet<>( entries.keySet() ) );
      String manifest = new String( entries.get( "exportManifest.xml" ), StandardCharsets.UTF_8 );
      for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
        String path = "/" + e.getKey();
        if ( e.getKey().endsWith( "/" ) && e.getKey().startsWith( "public/" ) ) {
          folders.add( path.substring( 0, path.length() - 1 ) );
          continue;
        }
        if ( e.getKey().equals( "exportManifest.xml" ) || !e.getKey().startsWith( "public/" )
          || dropOnImport.contains( path ) ) {
          continue;
        }
        if ( path.endsWith( ".ktr" ) ) {
          nodeVersions.putIfAbsent( path, "1.0" );
        } else {
          files.putIfAbsent( path, e.getValue() );
        }
      }
      if ( manifest.contains( "domainId=\"retail\"" ) && !dropOnImport.contains( "domain:retail" ) ) {
        domains.putIfAbsent( "retail", entries.get( "retail.xmi" ) );
      }
      if ( manifest.contains( "<catalogName>Retail</catalogName>" ) ) {
        catalogs.putIfAbsent( "Retail", entries.get( "Retail.mondrian.xml" ) );
      }
      if ( manifest.contains( "<name>Retail</name>" ) && !connections.containsKey( "Retail" ) ) {
        connections.put( "Retail", "sha256:" + SamplePackages.packageConnection( zip, "Retail" ) );
        passwords.put( "Retail", SamplePackages.packageConnectionPassword( zip, "Retail" ) );
      }
    }
  }

  /** data-access's dataset service, in memory: a dataset needs its connection, and is stored with fields of its own. */
  static final class FakeDatasets implements SampleDatasetInstaller {
    final Fake env;
    final Map<String, String> stored = new TreeMap<>();
    final List<String> admins = new ArrayList<>( List.of( "Zed", "admin" ) );
    /** "id as user" or "id as user, replacing", in order. */
    final List<String> installs = new ArrayList<>();
    final List<String> deleted = new ArrayList<>();
    /** Reports that use what a dataset published: data-access then refuses to delete it. */
    final Map<String, List<String>> usedBy = new TreeMap<>();

    FakeDatasets( Fake env ) {
      this.env = env;
    }

    @Override
    public Optional<String> firstAdministrator() {
      return admins.stream().min( String.CASE_INSENSITIVE_ORDER );
    }

    @Override
    public Optional<String> state( String id ) {
      return Optional.ofNullable( stored.get( id ) ).map( t -> "sha256:" + SamplePackages.sha256( t.getBytes( StandardCharsets.UTF_8 ) ) );
    }

    @Override
    public Optional<String> install( String id, byte[] definition, String user, boolean replace ) throws IOException {
      String connection = JSON.readTree( definition ).path( "source" ).path( "connection" ).asText();
      if ( !env.connections.containsKey( connection ) ) {
        return Optional.empty();
      }
      if ( !replace && stored.containsKey( id ) ) {
        throw new IOException( "a dataset " + id + " exists" );
      }
      stored.put( id, new String( definition, StandardCharsets.UTF_8 ) + " owner=" + user );
      installs.add( id + " as " + user + ( replace ? ", replacing" : "" ) );
      return state( id );
    }

    @Override
    public List<String> delete( String id ) {
      List<String> users = usedBy.getOrDefault( id, List.of() );
      if ( users.isEmpty() ) {
        stored.remove( id );
        deleted.add( id );
      }
      return users;
    }
  }

  private Fake env;

  @Before
  public void setUp() throws Exception {
    env = new Fake();
    install( "samples-retail", "1.0.0" );
  }

  // ------------------------------------------------------------------------------------------------ a package

  /** Writes system/<id>/samples with a shared, a reports and a pipelines group, and its checksums. */
  private Path install( String id, String version ) throws Exception {
    return install( id, version, REPORT_BYTES, true );
  }

  /** As above, with {@code report} as the package's Sales report, and without the Stock one when {@code withOther} is false. */
  private Path install( String id, String version, byte[] report, boolean withOther ) throws Exception {
    Path folder = tmp.getRoot().toPath().resolve( "system" ).resolve( id );
    Path samples = folder.resolve( "samples" );
    Files.createDirectories( samples );
    Map<String, String> sums = new TreeMap<>();
    write( samples, "shared.zip", zip( manifest( entity( FOLDER, true ) + datasource( "Retail" )
      + "<ExportManifestMetadata domainId=\"retail\" file=\"retail.xmi\"/>"
      + "<ExportManifestMondrian file=\"Retail.mondrian.xml\"><catalogName>Retail</catalogName><parameters><entries>"
      + "<entry key=\"DataSource\" value=\"Retail\"/></entries></parameters></ExportManifestMondrian>" ),
      Map.of( "public/Retail/", new byte[0], "retail.xmi", XMI, "Retail.mondrian.xml", SCHEMA ) ), sums );
    Map<String, byte[]> reportFiles = new TreeMap<>( Map.of( "public/Retail/Reports/", new byte[0], REPORT.substring( 1 ), report ) );
    if ( withOther ) {
      reportFiles.put( OTHER_REPORT.substring( 1 ), OTHER_BYTES );
    }
    write( samples, "reports.zip", zip( manifest( entity( FOLDER + "/Reports", true ) + entity( REPORT, false )
      + ( withOther ? entity( OTHER_REPORT, false ) : "" ) ), reportFiles ), sums );
    write( samples, "pipelines.zip", zip( manifest( entity( FOLDER + "/Pipelines", true ) + entity( PIPELINE, false ) ),
      Map.of( "public/Retail/Pipelines/", new byte[0], PIPELINE.substring( 1 ), PIPELINE_BYTES ) ), sums );
    String index = "{\"formatVersion\":1,\"id\":\"" + id + "\",\"business\":\"Retail\",\"folder\":\"" + FOLDER + "\","
      + "\"groups\":[{\"id\":\"shared\",\"zip\":\"shared.zip\",\"needs\":[]},"
      + "{\"id\":\"reports\",\"zip\":\"reports.zip\",\"needs\":[\"prpt\"]},"
      + "{\"id\":\"pipelines\",\"zip\":\"pipelines.zip\",\"needs\":[\"ktr\"]}],"
      + "\"pieces\":["
      + "{\"group\":\"shared\",\"kind\":\"connection\",\"id\":\"Retail\"},"
      + "{\"group\":\"shared\",\"kind\":\"domain\",\"id\":\"retail\",\"sha256\":\"" + SamplePackages.sha256( XMI ) + "\"},"
      + "{\"group\":\"shared\",\"kind\":\"catalog\",\"id\":\"Retail\",\"sha256\":\"" + SamplePackages.sha256( SCHEMA )
      + "\",\"dataSource\":\"Retail\"},"
      + "{\"group\":\"reports\",\"kind\":\"file\",\"path\":\"" + REPORT + "\",\"sha256\":\"" + SamplePackages.sha256( report ) + "\"},"
      + ( withOther ? "{\"group\":\"reports\",\"kind\":\"file\",\"path\":\"" + OTHER_REPORT + "\",\"sha256\":\"" + SamplePackages.sha256( OTHER_BYTES ) + "\"}," : "" )
      + "{\"group\":\"pipelines\",\"kind\":\"file\",\"path\":\"" + PIPELINE + "\",\"sha256\":\"" + SamplePackages.sha256( PIPELINE_BYTES ) + "\"}],"
      + "\"earlierVersions\":{\"" + REPORT + "\":[\"" + SamplePackages.sha256( REPORT_V1 ) + "\"],"
      + "\"" + PIPELINE + "\":[\"" + SamplePackages.sha256( PIPELINE_BYTES ) + "\"],"
      + "\"catalog:Retail\":[\"" + SamplePackages.sha256( SCHEMA_V1 ) + "\"],"
      + "\"domain:retail\":[\"" + SamplePackages.sha256( XMI_V1 ) + "\"]}}";
    write( samples, "samples.json", index.getBytes( StandardCharsets.UTF_8 ), sums );
    env.checksums.put( id, sums );
    env.installed.removeIf( i -> i.id().equals( id ) );
    env.installed.add( new SamplePackages.Installed( id, version, folder ) );
    return folder;
  }

  static void write( Path samples, String name, byte[] bytes, Map<String, String> sums ) throws IOException {
    Files.write( samples.resolve( name ), bytes );
    sums.put( "samples/" + name, SamplePackages.sha256( bytes ) );
  }

  static String manifest( String body ) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><ns2:ExportManifest xmlns:ns2=\"http://www.pentaho.com/schema/\">"
      + "<ExportManifestInformation exportBy=\"admin\" rootFolder=\"/\"/>" + body + "</ns2:ExportManifest>";
  }

  static String entity( String path, boolean folder ) {
    String p = path.substring( 1 );
    return "<ExportManifestEntity path=\"" + p + "\"><ExportManifestProperty><EntityMetaData name=\""
      + p.substring( p.lastIndexOf( '/' ) + 1 ) + "\" isFolder=\"" + folder + "\" path=\"" + p
      + "\"/></ExportManifestProperty></ExportManifestEntity>";
  }

  static String datasource( String name ) {
    return "<ExportManifestDatasource><name>" + name + "</name><databaseName>retail</databaseName><password>password</password>"
      + "</ExportManifestDatasource>";
  }

  static byte[] zip( String manifest, Map<String, byte[]> files ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out ) ) {
      z.putNextEntry( new ZipEntry( "exportManifest.xml" ) );
      z.write( manifest.getBytes( StandardCharsets.UTF_8 ) );
      for ( Map.Entry<String, byte[]> e : new TreeMap<>( files ).entrySet() ) {
        z.putNextEntry( new ZipEntry( e.getKey() ) );
        z.write( e.getValue() );
      }
    }
    return out.toByteArray();
  }

  static Map<String, byte[]> unzip( byte[] zip ) throws IOException {
    Map<String, byte[]> out = new LinkedHashMap<>();
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( zip ) ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        out.put( e.getName(), in.readAllBytes() );
      }
    }
    return out;
  }

  private JsonNode record() throws IOException {
    return JSON.readTree( env.records.get( "samples-retail" ) );
  }

  private String state( String key ) throws IOException {
    return record().path( "pieces" ).path( key ).path( "state" ).asText( "" );
  }

  // ------------------------------------------------------------------------------------------------ the rules

  @Test
  public void aNewPackageImportsEveryPieceAndRecordsWhatIsStored() throws Exception {
    List<String> lines = SamplePackages.run( env );
    assertEquals( List.of( "samples-retail 1.0.0: imported=6 adopted=0 kept=0" ), lines );
    assertEquals( REPORT_BYTES.length, env.files.get( REPORT ).length );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertTrue( env.domains.containsKey( "retail" ) );
    assertTrue( env.catalogs.containsKey( "Retail" ) );
    assertEquals( "1.0", env.nodeVersions.get( PIPELINE ) );
    for ( String key : List.of( "file:" + REPORT, "file:" + OTHER_REPORT, "file:" + PIPELINE, "domain:retail",
      "catalog:Retail", "connection:Retail" ) ) {
      assertEquals( key, "owned", state( key ) );
    }
    assertEquals( "sha256:" + SamplePackages.sha256( REPORT_BYTES ), record().path( "pieces" ).path( "file:" + REPORT ).path( "stored" ).asText() );
    assertEquals( "node:1.0:0", record().path( "pieces" ).path( "file:" + PIPELINE ).path( "stored" ).asText() );
    assertEquals( "1.0.0", record().path( "version" ).asText() );
    assertEquals( 0, record().path( "failedStarts" ).asInt() );
    // shared first, then each group
    assertEquals( List.of( "samples-retail-shared.zip", "samples-retail-reports.zip", "samples-retail-pipelines.zip" ),
      env.importedZips );
  }

  @Test
  public void theNextStartDoesNothing() throws Exception {
    SamplePackages.run( env );
    env.importedZips.clear();
    String before = env.records.get( "samples-retail" ).replaceAll( "\"lastStart\" : \"[^\"]*\"", "" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( List.of(), env.importedZips );
    assertEquals( before, env.records.get( "samples-retail" ).replaceAll( "\"lastStart\" : \"[^\"]*\"", "" ) );
  }

  @Test
  public void theSamePieceAlreadyThereIsAdoptedNotImported() throws Exception {
    env.files.put( REPORT, REPORT_BYTES.clone() );
    SamplePackages.run( env );
    assertEquals( "owned", state( "file:" + REPORT ) );
    assertEquals( "adopted", record().path( "pieces" ).path( "file:" + REPORT ).path( "how" ).asText() );
    // the reports zip that was imported had only the other report
    Set<String> reports = env.importedEntries.get( 1 );
    assertFalse( reports.contains( REPORT.substring( 1 ) ) );
    assertTrue( reports.contains( OTHER_REPORT.substring( 1 ) ) );
  }

  @Test
  public void anEarlierVersionOfThePackagesFileIsAdoptedToo() throws Exception {
    env.files.put( REPORT, REPORT_V1.clone() );
    SamplePackages.run( env );
    assertEquals( "owned", state( "file:" + REPORT ) );
    assertEquals( "report v1", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );   // not replaced
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1431

  @Test
  public void anEarlierCatalogAndModelAreAdopted() throws Exception {
    env.catalogs.put( "Retail", SCHEMA_V1.clone() );
    env.domains.put( "retail", XMI_V1.clone() );
    SamplePackages.run( env );
    for ( String key : List.of( "catalog:Retail", "domain:retail" ) ) {
      assertEquals( key, "owned", state( key ) );
      assertEquals( key, "adopted", record().path( "pieces" ).path( key ).path( "how" ).asText() );
    }
    assertEquals( "<Schema v1/>", new String( env.catalogs.get( "Retail" ), StandardCharsets.UTF_8 ) );   // not replaced
  }

  @Test
  public void aCatalogNoVersionHadIsKept() throws Exception {
    env.catalogs.put( "Retail", "<Schema mine/>".getBytes( StandardCharsets.UTF_8 ) );
    SamplePackages.run( env );
    assertEquals( "kept", state( "catalog:Retail" ) );
  }

  @Test
  public void aFileVersionDoesNotCountForACatalogOfTheSameName() {
    // keys can't meet: a file's starts with "/"
    SamplePackages.Piece catalog = new SamplePackages.Piece( "shared", "catalog", "Retail", "x", "Retail" );
    assertEquals( "catalog:Retail", SamplePackages.earlierKey( catalog ) );
    assertEquals( null, SamplePackages.earlierKey( new SamplePackages.Piece( "shared", "connection", "Retail", "", "" ) ) );
    assertFalse( SamplePackages.ours( catalog, "sha256:" + SamplePackages.sha256( SCHEMA_V1 ),
      Map.of( "Retail", List.of( SamplePackages.sha256( SCHEMA_V1 ) ) ) ) );
  }

  @Test
  public void anEarlierPipelineNobodySavedIsAdopted() throws Exception {
    env.nodeVersions.put( PIPELINE, "1.0" );
    env.savedOnlyByImport.add( PIPELINE );
    SamplePackages.run( env );
    assertEquals( "owned", state( "file:" + PIPELINE ) );
    assertEquals( "adopted", record().path( "pieces" ).path( "file:" + PIPELINE ).path( "how" ).asText() );
    assertEquals( "1.0", env.nodeVersions.get( PIPELINE ) );                       // not imported again
  }

  @Test
  public void aSavedPipelineIsKept() throws Exception {
    env.nodeVersions.put( PIPELINE, "1.1" );                                       // not in savedOnlyByImport
    SamplePackages.run( env );
    assertEquals( "kept", state( "file:" + PIPELINE ) );
  }

  @Test
  public void anUnsavedPipelineAtAPathNoEarlierVersionShippedIsKept() throws Exception {
    Map<String, List<String>> earlier = Map.of();
    SamplePackages.Piece pipeline = new SamplePackages.Piece( "pipelines", "file", PIPELINE, "x", "" );
    env.savedOnlyByImport.add( PIPELINE );
    assertFalse( SamplePackages.unsavedEarlierNode( env, pipeline, "node:1.0:0", earlier ) );
    assertTrue( SamplePackages.unsavedEarlierNode( env, pipeline, "node:1.0:0", Map.of( PIPELINE, List.of( "x" ) ) ) );
    // only node files: a report's bytes are always compared
    SamplePackages.Piece report = new SamplePackages.Piece( "reports", "file", REPORT, "x", "" );
    env.savedOnlyByImport.add( REPORT );
    assertFalse( SamplePackages.unsavedEarlierNode( env, report, "sha256:00", Map.of( REPORT, List.of( "x" ) ) ) );
  }

  @Test
  public void whatAUserChangedIsKeptAndNeverOverwritten() throws Exception {
    byte[] edited = "my own report".getBytes( StandardCharsets.UTF_8 );
    env.files.put( REPORT, edited );
    env.domains.put( "retail", "<my-model/>".getBytes( StandardCharsets.UTF_8 ) );
    env.connections.put( "Retail", SamplePackages.connectionFields( "MYSQL", "db.example.com", "shop", "me", "NATIVE" ) );
    env.nodeVersions.put( PIPELINE, "3.1" );                 // a pipeline is there: its content can't be compared
    List<String> lines = SamplePackages.run( env );
    assertEquals( List.of( "samples-retail 1.0.0: imported=2 adopted=0 kept=4" ), lines );
    assertEquals( "my own report", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertEquals( "<my-model/>", new String( env.domains.get( "retail" ), StandardCharsets.UTF_8 ) );
    assertEquals( "3.1", env.nodeVersions.get( PIPELINE ) );
    for ( String key : List.of( "file:" + REPORT, "domain:retail", "connection:Retail", "file:" + PIPELINE ) ) {
      assertEquals( key, "kept", state( key ) );
      assertEquals( key, "kept user version", record().path( "pieces" ).path( key ).path( "how" ).asText() );
    }
    // the kept ones were not in what was imported: the shared zip carried only the catalog, and no connection
    String sharedManifest = new String( unzipShared(), StandardCharsets.UTF_8 );
    assertFalse( sharedManifest.contains( "ExportManifestDatasource" ) );
    assertFalse( sharedManifest.contains( "domainId=\"retail\"" ) );
    assertTrue( sharedManifest.contains( "<catalogName>Retail</catalogName>" ) );
  }

  private byte[] unzipShared() throws Exception {
    // run the filter on the package's own shared zip with only the catalog to import, as the run above did
    Path shared = env.installed.get( 0 ).folder().resolve( "samples" ).resolve( "shared.zip" );
    byte[] filtered = SamplePackages.filter( Files.readAllBytes( shared ),
      List.of( new SamplePackages.Piece( "shared", "catalog", "Retail", "", "Retail" ) ) );
    return unzip( filtered ).get( "exportManifest.xml" );
  }

  @Test
  public void aSampleDeletedAfterItsImportStaysDeleted() throws Exception {
    SamplePackages.run( env );
    env.files.remove( REPORT );
    env.importedZips.clear();
    SamplePackages.run( env );
    assertFalse( env.files.containsKey( REPORT ) );
    assertEquals( List.of(), env.importedZips );
    assertEquals( "owned", state( "file:" + REPORT ) );
  }

  @Test
  public void aPieceTheImporterDroppedFailsTheStartAndIsTriedAgain() throws Exception {
    env.dropOnImport.add( REPORT );
    List<String> lines = SamplePackages.run( env );
    assertTrue( lines.toString(), lines.get( 0 ).startsWith( "samples-retail: failed (reports: not in the repository after the import: file:"
      + REPORT ) );
    assertEquals( 1, record().path( "failedStarts" ).asInt() );
    assertEquals( "owned", state( "file:" + OTHER_REPORT ) );    // what was imported is recorded
    assertEquals( "", state( "file:" + REPORT ) );
    assertEquals( "", state( "file:" + PIPELINE ) );             // the groups after the failing one wait
    // the next start: only what is missing
    env.dropOnImport.clear();
    env.importedZips.clear();
    assertEquals( List.of( "samples-retail 1.0.0: imported=2 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( List.of( "samples-retail-reports.zip", "samples-retail-pipelines.zip" ), env.importedZips );
    assertEquals( 0, record().path( "failedStarts" ).asInt() );
    assertFalse( record().has( "lastFailure" ) );
  }

  @Test
  public void afterThreeFailedStartsThePackageIsNotTriedAgainUntilANewVersion() throws Exception {
    env.dropOnImport.add( REPORT );
    for ( int i = 1; i <= SamplePackages.MAX_FAILED_STARTS; i++ ) {
      SamplePackages.run( env );
      assertEquals( i, record().path( "failedStarts" ).asInt() );
    }
    assertTrue( record().path( "stopped" ).asBoolean() );
    env.importedZips.clear();
    assertEquals( List.of( "samples-retail: stopped after 3 failed starts" ), SamplePackages.run( env ) );
    assertEquals( List.of(), env.importedZips );
    // a new version is tried again
    install( "samples-retail", "1.0.1" );
    env.dropOnImport.clear();
    assertEquals( List.of( "samples-retail 1.0.1: imported=2 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertFalse( record().has( "stopped" ) );
  }

  @Test
  public void aFileChangedAfterTheInstallIsNotImported() throws Exception {
    Path folder = env.installed.get( 0 ).folder();
    Files.write( folder.resolve( "samples" ).resolve( "reports.zip" ), "tampered".getBytes( StandardCharsets.UTF_8 ) );
    List<String> lines = SamplePackages.run( env );
    assertTrue( lines.toString(), lines.get( 0 ).contains( "samples/reports.zip was changed after the Plugin Manager installed it" ) );
    assertFalse( env.files.containsKey( REPORT ) );
    assertEquals( 1, record().path( "failedStarts" ).asInt() );
  }

  @Test
  public void withoutTheManagersChecksumsNothingIsImported() throws Exception {
    env.checksums.clear();
    List<String> lines = SamplePackages.run( env );
    assertTrue( lines.toString(), lines.get( 0 ).contains( "checksums of the package are missing" ) );
    assertEquals( List.of(), env.importedZips );
  }

  @Test
  public void aPieceOutsideThePackagesFolderOrAnOddZipNameIsRefused() throws Exception {
    Path index = env.installed.get( 0 ).folder().resolve( "samples" ).resolve( "samples.json" );
    for ( String[] bad : new String[][] {
      { REPORT, "/public/Meridian Health/Reports/x.prpt" }, { "\"reports.zip\"", "\"../reports.zip\"" } } ) {
      install( "samples-retail", "1.0.0" );
      env.records.clear();
      String text = Files.readString( index ).replace( bad[0], bad[1] );
      Files.writeString( index, text );
      env.checksums.get( "samples-retail" ).put( "samples/samples.json",
        SamplePackages.sha256( text.getBytes( StandardCharsets.UTF_8 ) ) );
      env.importedZips.clear();
      List<String> lines = SamplePackages.run( env );
      assertTrue( lines.toString(), lines.get( 0 ).contains( "failed" ) );
      assertEquals( List.of(), env.importedZips );
    }
  }

  @Test
  public void oneBrokenPackageDoesntStopTheOthers() throws Exception {
    Path broken = install( "samples-broken", "1.0.0" );
    Files.delete( broken.resolve( "samples" ).resolve( "samples.json" ) );
    env.installed.add( env.installed.remove( 0 ) );          // the broken one first
    List<String> lines = SamplePackages.run( env );
    assertEquals( 2, lines.size() );
    assertTrue( lines.get( 0 ), lines.get( 0 ).startsWith( "samples-broken: failed" ) );
    assertEquals( "samples-retail 1.0.0: imported=6 adopted=0 kept=0", lines.get( 1 ) );
  }

  @Test
  public void aServerThatCantListItsPackagesStartsAnyway() {
    env.listFails = true;
    assertEquals( List.of(), SamplePackages.run( env ) );
  }

  @Test
  public void anUnreadableRecordStartsAgainWithoutOverwritingAnything() throws Exception {
    env.records.put( "samples-retail", "not json" );
    byte[] edited = "my own report".getBytes( StandardCharsets.UTF_8 );
    env.files.put( REPORT, edited );
    SamplePackages.run( env );
    assertEquals( "my own report", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertEquals( "kept", state( "file:" + REPORT ) );
  }

  @Test
  public void theFilteredZipKeepsTheGroupsFoldersAndOnlyThePiecesToImport() throws Exception {
    Path reports = env.installed.get( 0 ).folder().resolve( "samples" ).resolve( "reports.zip" );
    byte[] filtered = SamplePackages.filter( Files.readAllBytes( reports ),
      List.of( new SamplePackages.Piece( "reports", "file", OTHER_REPORT, "", "" ) ) );
    Map<String, byte[]> entries = unzip( filtered );
    assertEquals( new TreeSet<>( List.of( "exportManifest.xml", "public/Retail/Reports/", OTHER_REPORT.substring( 1 ) ) ),
      new TreeSet<>( entries.keySet() ) );
    String m = new String( entries.get( "exportManifest.xml" ), StandardCharsets.UTF_8 );
    assertTrue( m.contains( "path=\"" + OTHER_REPORT.substring( 1 ) + "\"" ) );
    assertFalse( m.contains( "path=\"" + REPORT.substring( 1 ) + "\"" ) );
    assertTrue( m.contains( "path=\"public/Retail/Reports\"" ) );
    assertTrue( m.contains( "ExportManifestInformation" ) );
  }

  @Test
  public void theSameConnectionAlreadyThereIsAdopted() throws Exception {
    // as the server's samples.zip made it: the same type, host, database, user and access (the port may differ)
    env.connections.put( "Retail", SamplePackages.connectionFields( "", "", "retail", "", "" ) );
    env.passwords.put( "Retail", "password" );                             // samples.zip's, the same as the package's
    SamplePackages.run( env );
    assertEquals( "owned", state( "connection:Retail" ) );
    assertEquals( "adopted", record().path( "pieces" ).path( "connection:Retail" ).path( "how" ).asText() );
    String sharedManifest = new String( unzip( env.importedZipBytes.get( 0 ) ).get( "exportManifest.xml" ), StandardCharsets.UTF_8 );
    assertFalse( sharedManifest.contains( "ExportManifestDatasource" ) );
  }

  @Test
  public void aFolderAlreadyThereIsLeftOutOfTheImport() throws Exception {
    env.folders.add( FOLDER );
    env.folders.add( FOLDER + "/Reports" );
    SamplePackages.run( env );
    Map<String, byte[]> reports = unzip( env.importedZipBytes.get( 1 ) );
    assertFalse( reports.containsKey( "public/Retail/Reports/" ) );
    String m = new String( reports.get( "exportManifest.xml" ), StandardCharsets.UTF_8 );
    assertFalse( m.contains( "path=\"public/Retail/Reports\"" ) );
    assertTrue( m.contains( "path=\"" + REPORT.substring( 1 ) + "\"" ) );
    assertTrue( reports.containsKey( REPORT.substring( 1 ) ) );
    // the pipelines folder isn't there: it stays in its zip
    assertTrue( unzip( env.importedZipBytes.get( 2 ) ).containsKey( "public/Retail/Pipelines/" ) );
  }

  @Test
  public void theConnectionFieldsLeaveOutThePortAndThePassword() throws Exception {
    Path shared = env.installed.get( 0 ).folder().resolve( "samples" ).resolve( "shared.zip" );
    assertEquals( SamplePackages.connectionFields( "", "", "retail", "", "" ),
      "sha256:" + SamplePackages.packageConnection( Files.readAllBytes( shared ), "Retail" ) );
    assertEquals( SamplePackages.connectionFields( "HYPERSONIC", "LocalHost", "retail", "u", "NATIVE" ),
      SamplePackages.connectionFields( "hypersonic", "localhost", "retail", "u", "native" ) );
    assertFalse( SamplePackages.connectionFields( "HYPERSONIC", "localhost", "retail", "u", "NATIVE" ).equals(
      SamplePackages.connectionFields( "HYPERSONIC", "localhost", "retail", "other", "NATIVE" ) ) );
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1120

  @Test
  public void withNoEngineAtAllOnlySharedIsImported() throws Exception {
    env.served.clear();
    assertEquals( List.of( "samples-retail 1.0.0: imported=3 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( List.of( "samples-retail-shared.zip" ), env.importedZips );
    assertFalse( env.files.containsKey( REPORT ) );
    assertFalse( env.nodeVersions.containsKey( PIPELINE ) );
    assertEquals( "[\"prpt\"]", record().path( "waiting" ).path( "reports" ).toString() );
    assertEquals( "[\"ktr\"]", record().path( "waiting" ).path( "pipelines" ).toString() );
    assertFalse( record().path( "pieces" ).has( "file:" + REPORT ) );
  }

  @Test
  public void anEngineThatArrivesLaterIsFilledInAtTheNextStart() throws Exception {
    env.served.remove( "prpt" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=4 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertTrue( record().path( "waiting" ).has( "reports" ) );
    env.served.add( "prpt" );
    env.importedZips.clear();
    assertEquals( List.of( "samples-retail 1.0.0: imported=2 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( List.of( "samples-retail-reports.zip" ), env.importedZips );
    assertEquals( "owned", state( "file:" + REPORT ) );
    assertFalse( record().has( "waiting" ) );
  }

  @Test
  public void anEngineRemovedLaterRemovesWhatIsUnchangedAndKeepsWhatAUserChanged() throws Exception {
    SamplePackages.run( env );
    env.files.put( REPORT, "my own report".getBytes( StandardCharsets.UTF_8 ) );
    env.served.remove( "prpt" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=1 removed=1" ), SamplePackages.run( env ) );
    assertFalse( env.files.containsKey( OTHER_REPORT ) );
    assertFalse( record().path( "pieces" ).has( "file:" + OTHER_REPORT ) );     // comes back with the engine
    assertEquals( "my own report", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertEquals( "kept", state( "file:" + REPORT ) );
    assertTrue( env.folders.contains( FOLDER + "/Reports" ) );                 // not empty: the user's report is in it
    assertEquals( "owned", state( "file:" + PIPELINE ) );                     // its engine is there
    // the engine is back: the removed one returns, the user's stays theirs
    env.served.add( "prpt" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=1 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( OTHER_BYTES.length, env.files.get( OTHER_REPORT ).length );
    assertEquals( "my own report", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
  }

  @Test
  public void anEngineRemovedLaterTakesTheGroupsEmptyFoldersButNotThePackagesFolder() throws Exception {
    SamplePackages.run( env );
    env.served.remove( "ktr" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=0 removed=1" ), SamplePackages.run( env ) );
    assertFalse( env.nodeVersions.containsKey( PIPELINE ) );                  // unchanged: the same node version
    assertFalse( env.folders.contains( FOLDER + "/Pipelines" ) );
    assertTrue( env.folders.contains( FOLDER ) );
    assertTrue( env.files.containsKey( REPORT ) );
  }

  @Test
  public void aPipelineAUserSavedAgainIsKeptWhenItsEngineGoes() throws Exception {
    SamplePackages.run( env );
    env.nodeVersions.put( PIPELINE, "1.1" );                                  // saved again in the designer
    env.served.remove( "ktr" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=1" ), SamplePackages.run( env ) );
    assertEquals( "1.1", env.nodeVersions.get( PIPELINE ) );
    assertEquals( "kept user version", record().path( "pieces" ).path( "file:" + PIPELINE ).path( "how" ).asText() );
  }

  @Test
  public void aSampleDeletedBeforeItsEngineGoesStaysDeletedWhenItComesBack() throws Exception {
    SamplePackages.run( env );
    env.files.remove( REPORT );
    env.served.remove( "prpt" );
    SamplePackages.run( env );
    assertEquals( List.of( OTHER_REPORT ), env.deleted.subList( 0, 1 ) );
    assertEquals( "owned", state( "file:" + REPORT ) );                       // still in the record
    env.served.add( "prpt" );
    env.importedZips.clear();
    SamplePackages.run( env );
    assertFalse( env.files.containsKey( REPORT ) );
    assertTrue( env.files.containsKey( OTHER_REPORT ) );
  }

  @Test
  public void anUnchangedSampleAScheduleRunsIsKeptWhenItsEngineGoes() throws Exception {
    SamplePackages.run( env );
    env.scheduled.add( OTHER_REPORT );
    env.served.remove( "prpt" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=1 removed=1" ), SamplePackages.run( env ) );
    assertTrue( env.files.containsKey( OTHER_REPORT ) );
    assertEquals( "kept", state( "file:" + OTHER_REPORT ) );
    assertEquals( "kept: scheduled", record().path( "pieces" ).path( "file:" + OTHER_REPORT ).path( "how" ).asText() );
    assertFalse( env.files.containsKey( REPORT ) );                           // not scheduled: removed
    assertTrue( env.folders.contains( FOLDER + "/Reports" ) );                // the scheduled one is in it
  }

  @Test
  public void whenTheSchedulesCantBeCheckedNothingIsRemovedUntilTheyCan() throws Exception {
    SamplePackages.run( env );
    env.schedulesFail = true;
    env.served.remove( "prpt" );
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertTrue( env.files.containsKey( REPORT ) );
    assertTrue( env.files.containsKey( OTHER_REPORT ) );
    assertEquals( "owned", state( "file:" + REPORT ) );
    env.schedulesFail = false;
    assertEquals( List.of( "samples-retail 1.0.0: imported=0 adopted=0 kept=0 removed=2" ), SamplePackages.run( env ) );
    assertFalse( env.files.containsKey( REPORT ) );
  }

  @Test
  public void contentTypesAreComparedWithoutCase() throws Exception {
    env.served.clear();
    env.served.addAll( Set.of( "PRPT", "Ktr" ) );
    assertEquals( List.of( "samples-retail 1.0.0: imported=6 adopted=0 kept=0" ), SamplePackages.run( env ) );
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1121: upgrade

  private JsonNode piece( String key ) throws IOException {
    return record().path( "pieces" ).path( key );
  }

  @Test
  public void anUpgradeReplacesAnUnchangedPieceInPlace() throws Exception {
    SamplePackages.run( env );
    String id = env.fileId( REPORT ).orElseThrow();
    install( "samples-retail", "1.1.0", REPORT_V3, true );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0 replaced=1" ), SamplePackages.run( env ) );
    assertEquals( "report v3", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertEquals( id, env.fileId( REPORT ).orElseThrow() );
    assertEquals( "replaced", piece( "file:" + REPORT ).path( "how" ).asText() );
    assertEquals( SamplePackages.sha256( REPORT_V3 ), piece( "file:" + REPORT ).path( "packageSha256" ).asText() );
    // the replacement zip held only that report
    assertEquals( List.of( "samples-retail-reports.zip" ), env.replacedZips );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0" ), SamplePackages.run( env ) );
  }

  @Test
  public void anUpgradeKeepsWhatAUserChanged() throws Exception {
    SamplePackages.run( env );
    env.files.put( REPORT, "my own report".getBytes( StandardCharsets.UTF_8 ) );
    install( "samples-retail", "1.1.0", REPORT_V3, true );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=1" ), SamplePackages.run( env ) );
    assertEquals( "my own report", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertEquals( "kept", piece( "file:" + REPORT ).path( "state" ).asText() );
    assertEquals( List.of(), env.replacedZips );
  }

  @Test
  public void aSampleDeletedBeforeAnUpgradeStaysDeleted() throws Exception {
    SamplePackages.run( env );
    env.files.remove( REPORT );
    install( "samples-retail", "1.1.0", REPORT_V3, true );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertFalse( env.files.containsKey( REPORT ) );
    assertEquals( List.of(), env.importedZips.subList( 3, env.importedZips.size() ) );
  }

  @Test
  public void aPieceTheNewVersionDroppedIsRemovedWhenUnchangedAndKeptWhenEdited() throws Exception {
    SamplePackages.run( env );
    install( "samples-retail", "1.1.0", REPORT_BYTES, false );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0 removed=1" ), SamplePackages.run( env ) );
    assertFalse( env.files.containsKey( OTHER_REPORT ) );
    assertFalse( record().path( "pieces" ).has( "file:" + OTHER_REPORT ) );
    assertTrue( env.folders.contains( FOLDER + "/Reports" ) );                // the other report is still in it
    // the same with the dropped report edited first: kept, and no longer the package's
    setUp();
    SamplePackages.run( env );
    env.files.put( OTHER_REPORT, "my stock".getBytes( StandardCharsets.UTF_8 ) );
    install( "samples-retail", "1.1.0", REPORT_BYTES, false );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=1" ), SamplePackages.run( env ) );
    assertEquals( "my stock", new String( env.files.get( OTHER_REPORT ), StandardCharsets.UTF_8 ) );
    assertFalse( record().path( "pieces" ).has( "file:" + OTHER_REPORT ) );
  }

  @Test
  public void aScheduledPieceIsReplacedOnlyInPlace() throws Exception {
    SamplePackages.run( env );
    env.scheduled.add( REPORT );
    String id = env.fileId( REPORT ).orElseThrow();
    install( "samples-retail", "1.1.0", REPORT_V3, true );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0 replaced=1" ), SamplePackages.run( env ) );
    assertEquals( id, env.fileId( REPORT ).orElseThrow() );
    // one that can't be replaced in place is kept, as the schedule would break
    setUp();
    SamplePackages.run( env );
    env.scheduled.add( REPORT );
    env.notInPlace.add( REPORT );
    install( "samples-retail", "1.1.0", REPORT_V3, true );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=1" ), SamplePackages.run( env ) );
    assertEquals( "report v2", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertEquals( "kept: scheduled", piece( "file:" + REPORT ).path( "how" ).asText() );
  }

  @Test
  public void whenTheSchedulesCantBeCheckedNothingIsReplacedUntilTheyCan() throws Exception {
    SamplePackages.run( env );
    env.schedulesFail = true;
    install( "samples-retail", "1.1.0", REPORT_V3, true );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0" ), SamplePackages.run( env ) );
    assertEquals( "report v2", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    env.schedulesFail = false;
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0 replaced=1" ), SamplePackages.run( env ) );
  }

  @Test
  public void anUpgradeReplacesAnUnchangedModel() throws Exception {
    SamplePackages.run( env );
    byte[] v2 = "<xmi v2/>".getBytes( StandardCharsets.UTF_8 );
    install( "samples-retail", "1.1.0" );
    // the new version's model: rewrite shared.zip and samples.json with it
    Path samples = env.installed.get( 0 ).folder().resolve( "samples" );
    Map<String, byte[]> shared = unzip( Files.readAllBytes( samples.resolve( "shared.zip" ) ) );
    shared.put( "retail.xmi", v2 );
    byte[] sharedZip = rezip( shared );
    Files.write( samples.resolve( "shared.zip" ), sharedZip );
    String index = Files.readString( samples.resolve( "samples.json" ) ).replace( SamplePackages.sha256( XMI ), SamplePackages.sha256( v2 ) );
    Files.writeString( samples.resolve( "samples.json" ), index );
    env.checksums.get( "samples-retail" ).put( "samples/shared.zip", SamplePackages.sha256( sharedZip ) );
    env.checksums.get( "samples-retail" ).put( "samples/samples.json", SamplePackages.sha256( index.getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( List.of( "samples-retail 1.1.0: imported=0 adopted=0 kept=0 replaced=1" ), SamplePackages.run( env ) );
    assertEquals( "<xmi v2/>", new String( env.domains.get( "retail" ), StandardCharsets.UTF_8 ) );
  }

  private static byte[] rezip( Map<String, byte[]> entries ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out ) ) {
      for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
        z.putNextEntry( new ZipEntry( e.getKey() ) );
        z.write( e.getValue() );
      }
    }
    return out.toByteArray();
  }

  @Test
  public void aConnectionWithAPasswordAUserSetIsKeptAsEdited() throws Exception {
    env.connections.put( "Retail", SamplePackages.connectionFields( "", "", "retail", "", "" ) );
    env.passwords.put( "Retail", "a password someone set" );
    SamplePackages.run( env );
    assertEquals( "kept", state( "connection:Retail" ) );                    // not adopted: the password differs
    String json = env.records.get( "samples-retail" );
    assertFalse( json.contains( "a password someone set" ) );
    assertFalse( json.contains( "\"password\"" ) );
  }

  @Test
  public void theRecordHoldsOnlyASaltedHashOfThePackagesPassword() throws Exception {
    SamplePackages.run( env );
    String check = piece( "connection:Retail" ).path( "passwordCheck" ).asText();
    assertTrue( check, check.matches( "[0-9a-f]{32}:[0-9a-f]{64}" ) );
    assertFalse( env.records.get( "samples-retail" ).contains( ":password" ) );
    assertEquals( FOLDER, record().path( "folder" ).asText() );
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1121: removal

  @Test
  public void aRemovedPackagesUnchangedSamplesModelsAndRecordGo() throws Exception {
    SamplePackages.run( env );
    env.installed.clear();
    assertEquals( List.of( "samples-retail 1.0.0: removed (imported=0 adopted=0 kept=0 removed=6)" ), SamplePackages.run( env ) );
    assertTrue( env.files.isEmpty() );
    assertTrue( env.nodeVersions.isEmpty() );
    assertEquals( Set.of(), env.folders );                                     // Reports, Pipelines and Retail
    assertEquals( List.of( "catalog:Retail", "domain:retail", "connection:Retail" ), env.deletedModels );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aRemovalKeepsWhatAUserChangedAndTheModelsItUses() throws Exception {
    SamplePackages.run( env );
    env.files.put( REPORT, "my report on the retail model".getBytes( StandardCharsets.UTF_8 ) );
    env.installed.clear();
    SamplePackages.run( env );
    assertEquals( "my report on the retail model", new String( env.files.get( REPORT ), StandardCharsets.UTF_8 ) );
    assertFalse( env.files.containsKey( OTHER_REPORT ) );
    assertTrue( env.domains.containsKey( "retail" ) );                       // the user's report uses it
    assertTrue( env.connections.containsKey( "Retail" ) );                   // the model that stays uses it
    assertEquals( List.of( "catalog:Retail" ), env.deletedModels );
    assertTrue( env.folders.contains( FOLDER + "/Reports" ) );
    assertFalse( env.folders.contains( FOLDER + "/Pipelines" ) );
    assertFalse( env.records.containsKey( "samples-retail" ) );               // nothing of the package is left
  }

  @Test
  public void aRemovalKeepsAConnectionWhosePasswordAUserChanged() throws Exception {
    SamplePackages.run( env );
    env.passwords.put( "Retail", "the administrator's own" );
    env.installed.clear();
    SamplePackages.run( env );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertEquals( List.of( "catalog:Retail", "domain:retail" ), env.deletedModels );
  }

  @Test
  public void aRemovalKeepsAScheduledSampleAndAConnectionATransformationUses() throws Exception {
    SamplePackages.run( env );
    env.scheduled.add( REPORT );
    env.referrers.add( "/home/admin/My Load.ktr" );
    env.installed.clear();
    SamplePackages.run( env );
    assertTrue( env.files.containsKey( REPORT ) );
    assertTrue( env.connections.containsKey( "Retail" ) );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aTurnedOffPackageIsLeftAlone() throws Exception {
    SamplePackages.run( env );
    env.installed.clear();
    env.turnedOff.add( "samples-retail" );
    assertEquals( List.of(), SamplePackages.run( env ) );
    assertEquals( 2, env.files.size() );
    assertTrue( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void whenTheSchedulesCantBeCheckedTheRemovalWaits() throws Exception {
    SamplePackages.run( env );
    env.schedulesFail = true;
    env.installed.clear();
    SamplePackages.run( env );
    assertTrue( env.files.containsKey( REPORT ) );
    assertTrue( env.catalogs.containsKey( "Retail" ) );
    assertTrue( record().path( "removing" ).asBoolean() );
    env.schedulesFail = false;
    SamplePackages.run( env );
    assertTrue( env.files.isEmpty() );
    assertFalse( env.records.containsKey( "samples-retail" ) );
  }

  @Test
  public void aPackageInstalledAgainBeforeItsRemovalEndedIsNoLongerBeingRemoved() throws Exception {
    SamplePackages.run( env );
    env.schedulesFail = true;
    env.installed.clear();
    SamplePackages.run( env );
    install( "samples-retail", "1.0.0" );
    env.schedulesFail = false;
    SamplePackages.run( env );
    assertFalse( record().has( "removing" ) );
    assertTrue( env.files.containsKey( REPORT ) );
  }

  @Test
  public void auditLinesHoldNoLineBreaks() {
    assertEquals( "a b c", SamplesAudit.clean( "a\nb\rc" ) );
  }
}
