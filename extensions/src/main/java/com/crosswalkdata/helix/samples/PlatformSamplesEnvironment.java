/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.pkg.InstalledFiles;
import org.pentaho.helix.plugins.stage.StateFile;
import org.pentaho.metadata.repository.IMetadataDomainRepository;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.plugin.services.importer.ArchiveLoader;
import org.pentaho.platform.plugin.services.metadata.IPentahoMetadataDomainRepositoryExporter;
import com.crosswalkdata.platform.pluginmgr.manager.PluginInventory;
import com.crosswalkdata.platform.pluginmgr.manager.PluginManagerFolders;
import com.crosswalkdata.platform.pluginmgr.manager.PluginParts;
import org.pentaho.platform.repository2.unified.fileio.RepositoryFileInputStream;

/**
 * The server side of {@link SamplePackages}: the Plugin Manager's records for which packages are installed, the
 * repository and the platform's services for what is stored, the importer for the import. Used on the default-content
 * thread, as the system.
 */
public final class PlatformSamplesEnvironment implements SamplePackages.Environment {

  /** The records, one per package: read, listed and written only by administrators and the system (SystemFolders). */
  public static final String RECORDS = "/etc/samples";

  private final Path system;
  private final ArchiveLoader loader;

  public PlatformSamplesEnvironment( Path system, ArchiveLoader loader ) {
    this.system = system;
    this.loader = loader;
  }

  @Override
  public List<SamplePackages.Installed> installed() throws IOException {
    JsonNode state = new StateFile( new PluginManagerFolders( system ).state() ).read().path( "plugins" );
    List<SamplePackages.Installed> out = new ArrayList<>();
    for ( Manifest m : PluginParts.installed( system, Clock.systemUTC() ) ) {
      String id = m.id();
      // only what the Plugin Manager installed (an installed manifest and a state entry): its signature was checked,
      // or the server's own allow-unsigned let it in; a folder dropped into system/ by hand is never taken
      if ( !SamplePackages.validId( id ) || !state.has( id ) ) {
        continue;
      }
      Path folder = system.resolve( id );
      if ( !Files.isDirectory( folder, LinkOption.NOFOLLOW_LINKS )
        || !Files.isRegularFile( folder.resolve( "samples" ).resolve( "samples.json" ), LinkOption.NOFOLLOW_LINKS ) ) {
        continue;                                        // not a samples package
      }
      if ( PluginInventory.SKIP_MARKERS.stream().anyMatch( x -> Files.exists( folder.resolve( x ), LinkOption.NOFOLLOW_LINKS ) ) ) {
        continue;                                        // turned off, or being removed
      }
      out.add( new SamplePackages.Installed( id, m.version().toString(), folder ) );
    }
    return out;
  }

  @Override
  public Optional<Map<String, String>> installedChecksums( Path folder ) throws IOException {
    return InstalledFiles.read( folder );
  }

  @Override
  public Optional<String> fileState( String path ) throws IOException {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      return Optional.empty();
    }
    String ext = path.substring( path.lastIndexOf( '.' ) + 1 ).toLowerCase( java.util.Locale.ROOT );
    if ( SamplePackages.NODE_FILES.contains( ext ) ) {
      long modified = f.getLastModifiedDate() == null ? 0 : f.getLastModifiedDate().getTime();
      return Optional.of( "node:" + f.getVersionId() + ":" + modified );
    }
    return Optional.of( "sha256:" + HASHES.sha256( f,
      () -> repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) );
  }

  @Override
  public boolean savedOnlyByImport( String path ) {
    RepositoryFile f = repo().getFile( path );
    if ( f == null || f.isFolder() || f.getCreatedDate() == null || f.getLastModifiedDate() == null ) {
      return false;
    }
    return f.getLastModifiedDate().getTime() - f.getCreatedDate().getTime() <= SamplePackages.IMPORT_SLACK_MS;
  }

  @Override
  public Optional<String> domainState( String domainId ) throws IOException {
    IMetadataDomainRepository domains = PentahoSystem.get( IMetadataDomainRepository.class );
    if ( !( domains instanceof IPentahoMetadataDomainRepositoryExporter ) ) {
      throw new IOException( "the metadata repository can't give a model's stored file" );
    }
    // not getDomainIds(): the server's repository (SessionCachingMetadataDomainRepository) caches the ids per session,
    // so a model imported a moment ago isn't listed; getDomainFilesData reads the repository. The importer stores a
    // model as <id>.xmi (SolutionImportHandler); an older one may be stored without it
    IPentahoMetadataDomainRepositoryExporter exporter = (IPentahoMetadataDomainRepositoryExporter) domains;
    String stored = null;
    Map<String, InputStream> files = null;
    for ( String id : domainId.endsWith( ".xmi" ) ? List.of( domainId ) : List.of( domainId + ".xmi", domainId ) ) {
      files = exporter.getDomainFilesData( id );
      if ( files != null && !files.isEmpty() ) {
        stored = id;
        break;
      }
    }
    if ( stored == null ) {
      return Optional.empty();
    }
    InputStream xmi = files.get( stored.endsWith( ".xmi" ) ? stored : stored + ".xmi" );
    if ( xmi == null ) {
      return Optional.empty();
    }
    try {
      return Optional.of( "sha256:" + cached( xmi ) );
    } finally {
      xmi.close();
      for ( InputStream other : files.values() ) {
        if ( other != xmi ) {
          other.close();
        }
      }
    }
  }

  @Override
  public Optional<String> catalogState( String catalog ) throws IOException {
    IPentahoSession session = PentahoSessionHolder.getSession();
    IMondrianCatalogService mondrian = PentahoSystem.get( IMondrianCatalogService.class, "IMondrianCatalogService", session );
    if ( mondrian == null ) {
      throw new IOException( "no Mondrian catalog service" );
    }
    if ( mondrian.getCatalog( catalog, session ) == null ) {
      return Optional.empty();
    }
    InputStream in = mondrian.getCatalogSchemaAsStream( catalog, false );
    if ( in == null ) {
      return Optional.empty();
    }
    try {
      return Optional.of( "sha256:" + cached( in ) );
    } finally {
      in.close();
    }
  }

  @Override
  public Optional<String> connectionState( String name ) throws IOException {
    IDatasourceMgmtService connections = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( connections == null ) {
      throw new IOException( "no connection service" );
    }
    IDatabaseConnection c;
    try {
      c = connections.getDatasourceByName( name );
    } catch ( Exception e ) {
      throw new IOException( "can't look up the connection " + name + ": " + e.getMessage(), e );
    }
    if ( c == null ) {
      return Optional.empty();
    }
    String type = c.getDatabaseType() == null ? "" : c.getDatabaseType().getShortName();
    String access = c.getAccessType() == null ? "" : c.getAccessType().name();
    return Optional.of( SamplePackages.connectionFields( type, c.getHostname(), c.getDatabaseName(), c.getUsername(),
      access ) );
  }

  @Override
  public boolean folderExists( String path ) {
    RepositoryFile f = repo().getFile( path );
    return f != null && f.isFolder();
  }

  @Override
  public java.util.Set<String> servedTypes() throws IOException {
    IPluginManager plugins = PentahoSystem.get( IPluginManager.class );
    if ( plugins == null ) {
      throw new IOException( "no plugin manager" );
    }
    java.util.Set<String> types = plugins.getContentTypes();
    return types == null ? java.util.Set.of() : types;
  }

  @Override
  public Optional<java.util.Set<String>> scheduledFiles() {
    IScheduler scheduler = PentahoSystem.get( IScheduler.class, "IScheduler2", PentahoSessionHolder.getSession() );
    if ( scheduler == null ) {
      return Optional.empty();
    }
    try {
      java.util.Set<String> out = new java.util.HashSet<>();
      for ( IJob j : scheduler.getJobs( null ) ) {
        // as the legacy samples' check (LegacySamples): the file a schedule runs is its stream provider's input
        Object input = j.getJobParams() == null ? null
          : j.getJobParams().get( "ActionAdapterQuartzJob-StreamProvider-InputFile" );
        if ( input != null ) {
          out.add( input.toString() );
        }
      }
      return Optional.of( out );
    } catch ( Exception e ) {
      org.slf4j.LoggerFactory.getLogger( PlatformSamplesEnvironment.class )
        .warn( "Samples packages: the schedules can't be listed: {}", e.toString() );
      return Optional.empty();
    }
  }

  @Override
  public void deleteFile( String path ) {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( path );
    if ( f != null && !f.isFolder() ) {
      repo.deleteFile( f.getId(), true, "Samples package: its engine is gone" );
    }
  }

  @Override
  public boolean deleteFolderIfEmpty( String path ) {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( path );
    if ( f == null || !f.isFolder() || !children( repo, path ).isEmpty() ) {
      return false;
    }
    repo.deleteFile( f.getId(), true, "Samples package: its engine is gone" );
    return true;
  }

  @Override
  public Optional<String> readRecord( String id ) throws IOException {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( RECORDS + "/" + id + ".json" );
    if ( f == null ) {
      return Optional.empty();
    }
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      return Optional.of( new String( in.readAllBytes(), StandardCharsets.UTF_8 ) );
    }
  }

  @Override
  public void writeRecord( String id, String json ) {
    IUnifiedRepository repo = repo();
    SimpleRepositoryFileData data = new SimpleRepositoryFileData(
      new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ), StandardCharsets.UTF_8.name(), "application/json" );
    RepositoryFile f = repo.getFile( RECORDS + "/" + id + ".json" );
    if ( f != null ) {
      repo.updateFile( f, data, "Samples package " + id );
      return;
    }
    RepositoryFile folder = repo.getFile( RECORDS );
    if ( folder == null ) {
      folder = repo.createFolder( repo.getFile( "/etc" ).getId(),
        new RepositoryFile.Builder( "samples" ).folder( true ).hidden( true ).build(), "The samples packages' records" );
    }
    repo.createFile( folder.getId(), new RepositoryFile.Builder( id + ".json" ).hidden( true ).build(), data,
      "Samples package " + id );
  }

  @Override
  public void importZip( String name, byte[] zip ) throws Exception {
    loader.loadNew( name, zip );
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1121

  /** The legacy samples' clean-up's lookups (CWBA-525), reused: who uses a name, and the deletions of models. */
  private com.crosswalkdata.platform.web.legacysamples.PlatformEnvironment legacy;

  private com.crosswalkdata.platform.web.legacysamples.PlatformEnvironment legacy() {
    if ( legacy == null ) {
      legacy = new com.crosswalkdata.platform.web.legacysamples.PlatformEnvironment();
    }
    return legacy;
  }

  @Override
  public List<String> recordIds() {
    IUnifiedRepository repo = repo();
    RepositoryFile folder = repo.getFile( RECORDS );
    List<String> out = new ArrayList<>();
    if ( folder == null ) {
      return out;
    }
    for ( RepositoryFile f : children( repo, RECORDS ) ) {
      String name = f.getName();
      if ( !f.isFolder() && name.endsWith( ".json" ) ) {
        String id = name.substring( 0, name.length() - ".json".length() );
        if ( SamplePackages.validId( id ) ) {
          out.add( id );
        }
      }
    }
    return out;
  }

  @Override
  public boolean isInstalled( String id ) throws IOException {
    // the manager's state, or the plugin's folder: a turned-off package is still installed
    JsonNode state = new StateFile( new PluginManagerFolders( system ).state() ).read().path( "plugins" );
    return state.has( id ) || Files.isDirectory( system.resolve( id ), LinkOption.NOFOLLOW_LINKS );
  }

  @Override
  public void deleteRecord( String id ) {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( RECORDS + "/" + id + ".json" );
    if ( f != null ) {
      repo.deleteFile( f.getId(), true, "Samples package " + id + " removed" );
    }
  }

  @Override
  public void replaceZip( String name, byte[] zip ) throws Exception {
    loader.loadReplacing( name, zip );
  }

  @Override
  public Optional<String> fileId( String path ) {
    RepositoryFile f = repo().getFile( path );
    return f == null || f.getId() == null ? Optional.empty() : Optional.of( f.getId().toString() );
  }

  @Override
  public boolean replacesInPlace( String path ) {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      return false;
    }
    String ext = path.substring( path.lastIndexOf( '.' ) + 1 ).toLowerCase( java.util.Locale.ROOT );
    if ( !SamplePackages.NODE_FILES.contains( ext ) ) {
      return true;                                     // RepositoryFileImportFileHandler updates the file
    }
    // PDIImportFileHandler updates a transformation or job kept as nodes; one kept otherwise is deleted and made again
    try {
      repo.getDataForRead( f.getId(), org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData.class );
      return true;
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  @Override
  public Map<String, List<String>> uses( java.util.Collection<String> names, java.util.Set<String> except ) {
    return legacy().uses( names, except );
  }

  @Override
  public List<String> modelsUsing( String connection, java.util.Collection<String> exceptCatalogs,
                                   java.util.Collection<String> exceptDomains ) {
    return legacy().modelsUsing( connection, exceptCatalogs, exceptDomains );
  }

  @Override
  public List<String> referrers( String connection ) {
    return legacy().referrers( connection );
  }

  @Override
  public void deleteCatalog( String name ) {
    legacy().deleteCatalog( name );
  }

  @Override
  public void deleteDomain( String id ) {
    // stored as <id>.xmi by the importer (see domainState)
    String xmi = id.endsWith( ".xmi" ) ? id : id + ".xmi";
    legacy().deleteDomain( legacy().domain( xmi ) ? xmi : id );
  }

  @Override
  public void deleteConnection( String name ) {
    legacy().deleteConnection( name );
  }

  @Override
  public Optional<String> connectionPasswordHash( String name, String salt ) throws IOException {
    IDatasourceMgmtService connections = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( connections == null ) {
      throw new IOException( "no connection service" );
    }
    IDatabaseConnection c;
    try {
      c = connections.getDatasourceByName( name );
    } catch ( Exception e ) {
      throw new IOException( "can't look up the connection " + name, e );
    }
    // DatabaseHelper gives the password decrypted; it is hashed here and never kept, logged or returned
    return c == null ? Optional.empty() : Optional.of( passwordHash( salt, c.getPassword() ) );
  }

  @Override
  public String passwordHash( String salt, String password ) {
    String plain = password == null ? "" : org.pentaho.di.core.encryption.Encr.decryptPasswordOptionallyEncrypted( password );
    return SamplePackages.sha256( ( salt + "\n" + ( plain == null ? "" : plain ) ).getBytes( StandardCharsets.UTF_8 ) );
  }

  // ---------------------------------------------------------------------------------------------- CWBA-1123

  /** The default tenant, given by hand: the default-content thread has no user session to take it from. */
  private static org.pentaho.platform.api.mt.ITenant tenant() {
    return new org.pentaho.platform.core.mt.Tenant( "/pentaho/"
      + org.pentaho.platform.engine.core.system.TenantUtils.getDefaultTenant(), true );
  }

  private static org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao roles() {
    org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao dao =
      PentahoSystem.get( org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao.class );
    if ( dao == null ) {
      throw new IllegalStateException( "no user and role store" );
    }
    return dao;
  }

  private static org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao bindings() {
    org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao dao = PentahoSystem.get(
      org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao.class );
    if ( dao == null ) {
      throw new IllegalStateException( "no role permissions store" );
    }
    return dao;
  }

  /**
   * True when the server's own (repository) user store is in use: the console offers the user pages then, and only
   * then can roles be created here ({@code security.properties} provider {@code jackrabbit}).
   */
  static boolean rolesEditable() {
    org.pentaho.platform.api.engine.ISystemConfig config = PentahoSystem.get( org.pentaho.platform.api.engine.ISystemConfig.class );
    if ( config == null || config.getConfiguration( "security" ) == null ) {
      return true;                                     // as the console takes it: no answer is the default store
    }
    String provider;
    try {
      provider = config.getConfiguration( "security" ).getProperties().getProperty( "provider" );
    } catch ( IOException e ) {
      return true;
    }
    return provider == null || provider.isBlank() || provider.trim().equals( "jackrabbit" );
  }

  @Override
  public Optional<List<String>> rolePermissions( String role ) throws IOException {
    org.pentaho.platform.api.mt.ITenant t = tenant();
    if ( roles().getRole( t, role ) == null ) {
      return Optional.empty();
    }
    List<String> p = bindings().getRoleBindingStruct( t, null ).bindingMap.get( role );
    return Optional.of( p == null ? List.of() : p.stream().sorted().distinct().toList() );
  }

  @Override
  public boolean createRole( String role, List<String> permissions ) throws IOException {
    if ( !rolesEditable() ) {
      return false;
    }
    org.pentaho.platform.api.mt.ITenant t = tenant();
    try {
      roles().createRole( t, role, null, new String[ 0 ] );
    } catch ( UnsupportedOperationException e ) {
      return false;
    }
    bindings().setRoleBindings( t, role, new ArrayList<>( permissions ) );
    return true;
  }

  @Override
  public void setRolePermissions( String role, List<String> permissions ) throws IOException {
    bindings().setRoleBindings( tenant(), role, new ArrayList<>( permissions ) );
  }

  @Override
  public List<String> roleMembers( String role ) throws IOException {
    List<org.pentaho.platform.api.engine.security.userroledao.IPentahoUser> members = roles().getRoleMembers( tenant(), role );
    return members == null ? List.of()
      : members.stream().map( org.pentaho.platform.api.engine.security.userroledao.IPentahoUser::getUsername ).toList();
  }

  @Override
  public void deleteRole( String role ) throws IOException {
    org.pentaho.platform.api.engine.security.userroledao.IPentahoRole r = roles().getRole( tenant(), role );
    if ( r != null ) {
      roles().deleteRole( r );                       // as the console's delete: its permission bindings stay
    }
  }

  // ---------------------------------------------------------------------------------------------- CWBA-1126

  /** data-access's old installer kept here which sample datasets it installed (read once, to adopt them). */
  static final String OLD_DATASETS_MARKER = "/etc/datasets/samples-installed.json";

  @Override
  public Optional<SampleDatasetInstaller> datasetInstaller() {
    return Optional.ofNullable( PentahoSystem.get( SampleDatasetInstaller.class ) );
  }

  @Override
  public Optional<byte[]> oldDatasetsMarker() throws IOException {
    IUnifiedRepository repo = repo();
    RepositoryFile f = repo.getFile( OLD_DATASETS_MARKER );
    if ( f == null || f.isFolder() ) {
      return Optional.empty();
    }
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      return Optional.of( in.readAllBytes() );
    }
  }

  /** A folder's children, hidden ones too: the records are hidden, and a folder holding only hidden files isn't empty. */
  private static List<RepositoryFile> children( IUnifiedRepository repo, String path ) {
    RepositoryFile folder = repo.getFile( path );
    if ( folder == null ) {
      return List.of();
    }
    // RepositoryRequest's "path" is the folder's id for getChildren (JcrRepositoryFileDao)
    return repo.getChildren( new org.pentaho.platform.api.repository2.unified.RepositoryRequest(
      folder.getId().toString(), true, 1, null ) );
  }

  private static IUnifiedRepository repo() {
    IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
    if ( repo == null ) {
      throw new IllegalStateException( "no repository" );
    }
    return repo;
  }

  /** CWBA-1429: hashes already worked out, for every environment of this server. */
  static final PieceHashes HASHES = new PieceHashes();

  /**
   * The hash of a stream the platform opened, from {@link #HASHES} when it is a repository file's stream (opened lazily:
   * nothing is read for a known version), else read now. A repository file is read through the repository's own
   * stream: RepositoryFileInputStream reads one byte per call, which for a model of several MB is most of the time.
   */
  static String cached( InputStream in ) throws IOException {
    if ( in instanceof RepositoryFileInputStream r && r.getFile() != null && r.getRepository() != null ) {
      RepositoryFile f = r.getFile();
      return HASHES.sha256( f,
        () -> r.getRepository().getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() );
    }
    return sha256( in );
  }

  static String sha256( InputStream in ) throws IOException {
    try {
      MessageDigest md = MessageDigest.getInstance( "SHA-256" );
      try ( DigestInputStream d = new DigestInputStream( in, md ) ) {
        d.transferTo( java.io.OutputStream.nullOutputStream() );
      }
      return HexFormat.of().formatHex( md.digest() );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1468

  @Override
  public Map<String, String> retiringDatabases() {
    return SampleDatabases.retiringIn( SampleDatabases.dataFolder() );
  }

  @Override
  public void decideDatabase( String name, boolean keep ) throws IOException {
    SampleDatabases.decide( SampleDatabases.dataFolder(), name, keep, Clock.systemUTC(), this::stopDatabase );
  }

  /** Stops the bundled HSQLDB server serving the database, so no file is written after it is renamed. */
  private void stopDatabase( String database ) {
    String url = String.format( "jdbc:hsqldb:hsql://localhost:%d/%s", org.pentaho.platform.web.hsqldb.BundledHsqldb.port(),
      database );
    try ( java.sql.Connection c = java.sql.DriverManager.getConnection( url, "sa", "" );
          java.sql.Statement st = c.createStatement() ) {
      st.execute( "SHUTDOWN" );
    } catch ( java.sql.SQLException e ) {
      org.slf4j.LoggerFactory.getLogger( PlatformSamplesEnvironment.class )
        .info( "Samples packages: the sample database {} was not running ({})", database, e.getMessage() );
    }
  }
}
