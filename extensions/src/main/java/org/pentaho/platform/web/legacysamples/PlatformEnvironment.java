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

package org.pentaho.platform.web.legacysamples;

import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.IPhysicalModel;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.repository.IMetadataDomainRepository;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.DataProperty;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.TenantUtils;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalog;
import org.pentaho.platform.repository2.userroledao.jackrabbit.security.DefaultPentahoPasswordEncoder;
import org.pentaho.platform.web.hsqldb.BundledHsqldb;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * {@link LegacySamples.Environment} on this server: the repository, the analysis catalogs, the metadata domains, the
 * connections, the scheduler, the users (as the signed-in administrator), and the bundled HSQLDB's legacy database
 * (web.xml {@code hsqldb-legacy-databases}).
 */
public class PlatformEnvironment implements LegacySamples.Environment {

  static final String AUDIT = "org.pentaho.helix.audit.legacy-samples";
  private static final Logger audit = LoggerFactory.getLogger( AUDIT );
  private static final Logger log = LoggerFactory.getLogger( PlatformEnvironment.class );

  /** The password the old sample users were shipped with: compared on the server only, never logged or returned. */
  private static final String SHIPPED = "password";
  /** Files the repository keeps in its own form (not as bytes): transformations and jobs. */
  private static final Set<String> NODE_FILES = Set.of( "ktr", "kjb" );
  /** Kinds of file that can name a connection, catalog or domain. */
  private static final Set<String> SEARCHED = Set.of( "prpt", "prpti", "ktr", "kjb", "xaction", "xanalyzer", "xview",
    "xtable", "xboard", "cda", "cdfde", "wcdf", "xcdf", "json", "xml", "properties" );
  /**
   * The models' own storage, asked through their services instead, and data-access's lineage index: a list derived
   * from the files it scanned (rebuilt by the next scan), not a user of anything.
   */
  // /etc/samples: the samples packages' records name what the packages wrote; they never use it (CWBA-1121)
  private static final List<String> NOT_SEARCHED = List.of( "/etc/samples", "/etc/metadata", "/etc/mondrian", "/etc/pdi",
    "/etc/olap-servers", "/etc/metastore", "/etc/datasets/lineage.json" );
  private static final long LARGEST = 32L * 1024 * 1024;

  private final IPentahoSession session = PentahoSessionHolder.getSession();

  private IUnifiedRepository repo() {
    return PentahoSystem.get( IUnifiedRepository.class, session );
  }

  @Override
  public Optional<LegacySamples.Entry> entry( String path ) {
    RepositoryFile f = repo().getFile( path );
    return f == null ? Optional.empty() : Optional.of( entry( f ) );
  }

  private LegacySamples.Entry entry( RepositoryFile f ) {
    return new LegacySamples.Entry( f.getPath(), f.isFolder(), owner( f ),
      f.getCreatedDate() == null ? 0 : f.getCreatedDate().getTime(),
      f.getLastModifiedDate() == null ? 0 : f.getLastModifiedDate().getTime() );
  }

  private String owner( RepositoryFile f ) {
    try {
      RepositoryFileAcl acl = repo().getAcl( f.getId() );
      return acl == null || acl.getOwner() == null ? null : acl.getOwner().getName();
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  @Override
  public List<String> children( String folder ) {
    RepositoryFile f = repo().getFile( folder );
    if ( f == null ) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for ( RepositoryFile c : repo().getChildren( f.getId(), null, true ) ) {
      out.add( c.getPath() );
    }
    return out;
  }

  @Override
  public Optional<String> sha256( String path ) {
    if ( NODE_FILES.contains( extension( path ) ) ) {
      return Optional.empty();
    }
    RepositoryFile f = repo().getFile( path );
    if ( f == null ) {
      return Optional.empty();
    }
    try ( InputStream in = repo().getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      MessageDigest md = MessageDigest.getInstance( "SHA-256" );
      byte[] buf = new byte[ 65536 ];
      for ( int n; ( n = in.read( buf ) ) > 0; ) {
        md.update( buf, 0, n );
      }
      return Optional.of( HexFormat.of().formatHex( md.digest() ) );
    } catch ( IOException | NoSuchAlgorithmException | RuntimeException e ) {
      // can't read it as bytes: treated like a file kept in the repository's own form
      log.debug( "legacy samples: {} can't be read as bytes: {}", path, e.toString() );
      return Optional.empty();
    }
  }

  @Override
  public Map<String, List<String>> uses( Collection<String> names, Set<String> except ) {
    Map<String, Pattern> patterns = new LinkedHashMap<>();
    for ( String n : names ) {
      patterns.put( n, Pattern.compile( "(?<![A-Za-z0-9_-])" + Pattern.quote( n ) + "(?![A-Za-z0-9_-])" ) );
    }
    Map<String, List<String>> out = new LinkedHashMap<>();
    eachFile( except, f -> {
      if ( !SEARCHED.contains( extension( f.getPath() ) ) || f.getFileSize() > LARGEST ) {
        return;
      }
      String text = text( f );
      if ( text == null ) {
        return;
      }
      patterns.forEach( ( name, p ) -> {
        if ( p.matcher( text ).find() ) {
          out.computeIfAbsent( name, k -> new ArrayList<>() ).add( f.getPath() );
        }
      } );
    } );
    return out;
  }

  /** A file's text: its bytes, the entries of a .prpt, or the properties of a file kept in the repository's form. */
  private String text( RepositoryFile f ) {
    String ext = extension( f.getPath() );
    try {
      if ( NODE_FILES.contains( ext ) ) {
        StringBuilder sb = new StringBuilder();
        collect( repo().getDataForRead( f.getId(), NodeRepositoryFileData.class ).getNode(), sb );
        return sb.toString();
      }
      byte[] bytes;
      try ( InputStream in = repo().getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        bytes = in.readAllBytes();
      }
      if ( ext.equals( "prpt" ) || ext.equals( "prpti" ) ) {
        StringBuilder sb = new StringBuilder();
        try ( ZipInputStream z = new ZipInputStream( new ByteArrayInputStream( bytes ) ) ) {
          for ( ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
            if ( e.getName().endsWith( ".xml" ) || e.getName().endsWith( ".json" ) ) {
              sb.append( new String( z.readAllBytes(), StandardCharsets.UTF_8 ) ).append( '\n' );
            }
          }
        }
        return sb.toString();
      }
      return new String( bytes, StandardCharsets.UTF_8 );
    } catch ( IOException | RuntimeException e ) {
      log.debug( "legacy samples: {} can't be read: {}", f.getPath(), e.toString() );
      return null;
    }
  }

  private static void collect( DataNode node, StringBuilder sb ) {
    for ( DataProperty p : node.getProperties() ) {
      String s = p.getString();
      if ( s != null ) {
        sb.append( s ).append( '\n' );
      }
    }
    for ( DataNode c : node.getNodes() ) {
      collect( c, sb );
    }
  }

  /** Every file in the repository, outside {@code except} and the models' own storage. */
  private void eachFile( Set<String> except, Consumer<RepositoryFile> each ) {
    RepositoryFileTree tree = repo().getTree( new RepositoryRequest( "/", true, -1, null ) );
    walk( tree, except, each );
  }

  private static void walk( RepositoryFileTree t, Set<String> except, Consumer<RepositoryFile> each ) {
    if ( t == null || t.getFile() == null ) {
      return;
    }
    String path = t.getFile().getPath();
    for ( String n : NOT_SEARCHED ) {
      if ( path.equals( n ) || path.startsWith( n + "/" ) ) {
        return;
      }
    }
    if ( !t.getFile().isFolder() ) {
      if ( !except.contains( path ) ) {
        each.accept( t.getFile() );
      }
      return;
    }
    if ( t.getChildren() != null ) {
      for ( RepositoryFileTree c : t.getChildren() ) {
        walk( c, except, each );
      }
    }
  }

  @Override
  public Optional<List<LegacySamples.Schedule>> schedules() {
    IScheduler scheduler = PentahoSystem.get( IScheduler.class, "IScheduler2", session );
    if ( scheduler == null ) {
      return Optional.empty();
    }
    try {
      List<LegacySamples.Schedule> out = new ArrayList<>();
      for ( IJob j : scheduler.getJobs( null ) ) {
        Object input = j.getJobParams() == null ? null
          : j.getJobParams().get( "ActionAdapterQuartzJob-StreamProvider-InputFile" );
        out.add( new LegacySamples.Schedule( input == null ? null : input.toString(), j.getUserName() ) );
      }
      return Optional.of( out );
    } catch ( Exception e ) {
      log.warn( "legacy samples: the schedules can't be listed: {}", e.toString() );
      return Optional.empty();
    }
  }

  @Override
  public Map<String, Integer> owned( Collection<String> users, Set<String> except ) {
    Map<String, Integer> out = new LinkedHashMap<>();
    eachFile( except, f -> {
      String o = owner( f );
      if ( o != null && users.contains( o ) ) {
        out.merge( o, 1, Integer::sum );
      }
    } );
    return out;
  }

  private IMondrianCatalogService catalogs() {
    return PentahoSystem.get( IMondrianCatalogService.class, "IMondrianCatalogService", session );
  }

  @Override
  public boolean catalog( String name ) {
    IMondrianCatalogService s = catalogs();
    return s != null && s.listCatalogs( session, false ).stream().anyMatch( c -> name.equals( c.getName() ) );
  }

  @Override
  public List<String> modelsUsing( String connection, Collection<String> exceptCatalogs,
                                   Collection<String> exceptDomains ) {
    List<String> out = new ArrayList<>();
    Pattern named = Pattern.compile( "(?i)(?:^|;)\\s*DataSource\\s*=\\s*\"?" + Pattern.quote( connection ) + "\"?\\s*(?:;|$)" );
    IMondrianCatalogService s = catalogs();
    if ( s != null ) {
      for ( MondrianCatalog c : s.listCatalogs( session, false ) ) {
        if ( !exceptCatalogs.contains( c.getName() ) && c.getDataSourceInfo() != null
          && named.matcher( c.getDataSourceInfo() ).find() ) {
          out.add( "catalog " + c.getName() );
        }
      }
    }
    IMetadataDomainRepository domains = PentahoSystem.get( IMetadataDomainRepository.class, session );
    if ( domains != null ) {
      for ( String id : domains.getDomainIds() ) {
        if ( exceptDomains.contains( id ) ) {
          continue;
        }
        Domain d = domains.getDomain( id );
        if ( d == null ) {
          continue;
        }
        for ( IPhysicalModel pm : d.getPhysicalModels() ) {
          if ( pm instanceof SqlPhysicalModel sql && sql.getDatasource() != null
            && connection.equals( sql.getDatasource().getDatabaseName() ) ) {
            out.add( "domain " + id );
            break;
          }
        }
      }
    }
    return out;
  }

  @Override
  public boolean domain( String id ) {
    IMetadataDomainRepository domains = PentahoSystem.get( IMetadataDomainRepository.class, session );
    return domains != null && domains.getDomainIds().contains( id );
  }

  private IDatasourceMgmtService connections() {
    return PentahoSystem.get( IDatasourceMgmtService.class, session );
  }

  @Override
  public boolean connection( String name ) {
    try {
      return connections() != null && connections().getDatasourceByName( name ) != null;
    } catch ( Exception e ) {
      return false;
    }
  }

  @Override
  public List<String> referrers( String connection ) {
    RepositoryFile kdb = repo().getFile( "/etc/pdi/databases/" + connection + ".kdb" );
    if ( kdb == null ) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    try {
      for ( RepositoryFile f : repo().getReferrers( kdb.getId() ) ) {
        out.add( f.getPath() );
      }
    } catch ( RuntimeException e ) {
      log.debug( "legacy samples: who refers to {} can't be listed: {}", connection, e.toString() );
    }
    return out;
  }

  @Override
  public List<String> databaseFiles( String database ) {
    String url = BundledHsqldb.legacyDatabase( database );
    if ( url == null || !url.startsWith( "file:" ) ) {
      return List.of();
    }
    File base = new File( url.substring( "file:".length() ) );
    File dir = base.getAbsoluteFile().getParentFile();
    String prefix = base.getName() + ".";
    File[] files = dir == null ? null : dir.listFiles( ( d, n ) -> n.startsWith( prefix ) && !n.endsWith( ".removed" ) );
    List<String> out = new ArrayList<>();
    if ( files != null ) {
      for ( File f : files ) {
        out.add( f.getPath() );
      }
    }
    return out;
  }

  private IUserRoleDao users() {
    return PentahoSystem.get( IUserRoleDao.class, "userRoleDaoProxy", session );
  }

  private IPentahoUser user0( String name ) {
    IUserRoleDao dao = users();
    return dao == null ? null : dao.getUser( TenantUtils.getCurrentTenant(), name );
  }

  @Override
  public boolean user( String name ) {
    try {
      return user0( name ) != null;
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  @Override
  public Optional<Boolean> shippedPassword( String name ) {
    try {
      IPentahoUser u = user0( name );
      String stored = u == null ? null : u.getPassword();
      if ( stored == null || stored.isEmpty() ) {
        return Optional.empty();
      }
      return Optional.of( new DefaultPentahoPasswordEncoder().matches( SHIPPED, stored ) );
    } catch ( RuntimeException e ) {
      return Optional.empty();
    }
  }

  @Override
  public void deleteFile( String path ) {
    RepositoryFile f = repo().getFile( path );
    if ( f == null ) {
      return;
    }
    if ( NODE_FILES.contains( extension( path ) ) ) {
      // a shipped transformation or job: in the trash it would still refer to the connection, which then can't go
      repo().deleteFile( f.getId(), true, "Old samples clean-up (CWBA-525)" );
    } else {
      // to the trash, not permanently: an administrator can still restore it
      repo().deleteFile( f.getId(), "Old samples clean-up (CWBA-525)" );
    }
  }

  @Override
  public void deleteFolder( String path ) {
    deleteFile( path );
  }

  @Override
  public void deleteCatalog( String name ) {
    catalogs().removeCatalog( name, session );
  }

  @Override
  public void deleteDomain( String id ) {
    PentahoSystem.get( IMetadataDomainRepository.class, session ).removeDomain( id );
  }

  @Override
  public void deleteConnection( String name ) {
    try {
      connections().deleteDatasourceByName( name );
    } catch ( Exception e ) {
      throw new IllegalStateException( "the connection " + name + " can't be deleted: " + e.getMessage(), e );
    }
  }

  @Override
  public void retireDatabase( String database ) {
    // stop serving it first, so no file is written after it is renamed
    String url = String.format( "jdbc:hsqldb:hsql://localhost:%d/%s", BundledHsqldb.port(), database );
    try ( Connection c = DriverManager.getConnection( url, "sa", "" ); Statement s = c.createStatement() ) {
      s.execute( "SHUTDOWN" );
    } catch ( Exception e ) {
      log.info( "legacy samples: database {} was not running ({})", database, e.getMessage() );
    }
    for ( String path : databaseFiles( database ) ) {
      File f = new File( path );
      try {
        Files.move( f.toPath(), new File( path + ".removed" ).toPath(), StandardCopyOption.ATOMIC_MOVE );
      } catch ( IOException e ) {
        throw new IllegalStateException( "can't rename " + f.getName() + ": " + e.getMessage(), e );
      }
    }
    BundledHsqldb.legacyDatabaseRetired( database );
  }

  @Override
  public void deleteUser( String name ) {
    IPentahoUser u = user0( name );
    if ( u != null ) {
      users().deleteUser( u );
    }
  }

  @Override
  public void audit( String line ) {
    String who = session == null ? "?" : session.getName();
    audit.info( "{} by={}", line, who );
  }

  private static String extension( String path ) {
    int dot = path.lastIndexOf( '.' );
    return dot < 0 ? "" : path.substring( dot + 1 ).toLowerCase( Locale.ROOT );
  }
}
