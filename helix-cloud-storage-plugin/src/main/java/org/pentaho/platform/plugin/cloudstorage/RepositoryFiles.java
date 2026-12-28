/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.cloudstorage;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * A plugin settings file in the repository that counts only while it and its folder are administrators-only: owned by
 * an administrator, nothing inherited, no entries but the administrator role's. The same rules as Studio Pipelines'
 * file roots and data-access's SecureFiles (CWBA-206), so a non-administrator who made the folder first can't plant
 * settings of their own. For settings without secrets; secrets go through {@code ISecureSettings}.
 */
final class RepositoryFiles {

  private static final Log LOG = LogFactory.getLog( RepositoryFiles.class );

  private RepositoryFiles() {
  }

  static <T> T runAsSystem( Callable<T> work ) throws Exception {
    return SecurityHelper.getInstance().runAsSystem( work );
  }

  /** The file's content; empty when there is none, or when it or its folder isn't administrators-only. */
  static Optional<byte[]> readAdminOnly( String folderPath, String path ) throws Exception {
    IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
    RepositoryFile f = repo.getFile( path );
    if ( f == null ) {
      return Optional.empty();
    }
    RepositoryFile folder = repo.getFile( folderPath );
    String role = CloudStorageRegistrar.adminRole();
    if ( folder == null || !isAdminOnly( repo.getAcl( f.getId() ), role ) || !isAdminOnly( repo.getAcl( folder.getId() ), role ) ) {
      LOG.warn( path + " or its folder isn't administrators-only, so it is ignored. Save it again as an administrator." );
      return Optional.empty();
    }
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      return Optional.of( in.readAllBytes() );
    }
  }

  /** Writes the file, making it and its folder administrators-only. */
  static void writeAdminOnly( String folderPath, String path, byte[] content, String comment ) {
    IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
    String role = CloudStorageRegistrar.adminRole();
    RepositoryFile folder = repo.getFile( folderPath );
    if ( folder == null ) {
      String name = folderPath.substring( folderPath.lastIndexOf( '/' ) + 1 );
      String parent = folderPath.substring( 0, folderPath.lastIndexOf( '/' ) );
      folder = repo.createFolder( repo.getFile( parent ).getId(), new RepositoryFile.Builder( name ).folder( true ).build(), comment );
    }
    lockDown( repo, folder, role );
    SimpleRepositoryFileData data = new SimpleRepositoryFileData( new ByteArrayInputStream( content ),
      StandardCharsets.UTF_8.name(), "application/json" );
    RepositoryFile f = repo.getFile( path );
    if ( f == null ) {
      f = repo.createFile( folder.getId(), new RepositoryFile.Builder( path.substring( path.lastIndexOf( '/' ) + 1 ) )
        .versioned( false ).build(), data, comment );
    } else {
      f = repo.updateFile( f, data, comment );
    }
    lockDown( repo, f, role );
  }

  private static void lockDown( IUnifiedRepository repo, RepositoryFile f, String role ) {
    RepositoryFileAcl acl = repo.getAcl( f.getId() );
    if ( !isAdminOnly( acl, role ) ) {
      RepositoryFileSid owner = adminOwner( acl.getOwner() ) ? acl.getOwner()
        : new RepositoryFileSid( adminUser(), RepositoryFileSid.Type.USER );
      repo.updateAcl( new RepositoryFileAcl.Builder( acl.getId(), owner ).entriesInheriting( false )
        .ace( new RepositoryFileSid( role, RepositoryFileSid.Type.ROLE ), EnumSet.of( RepositoryFilePermission.ALL ) ).build() );
    }
  }

  static boolean isAdminOnly( RepositoryFileAcl acl, String role ) {
    if ( acl == null || acl.isEntriesInheriting() || !adminOwner( acl.getOwner() ) ) {
      return false;
    }
    for ( RepositoryFileAce ace : acl.getAces() ) {
      RepositoryFileSid sid = ace.getSid();
      if ( sid.getType() != RepositoryFileSid.Type.ROLE || !role.equals( sid.getName() ) ) {
        return false;
      }
    }
    return true;
  }

  private static boolean adminOwner( RepositoryFileSid owner ) {
    if ( owner == null || owner.getName() == null ) {
      return false;
    }
    String role = CloudStorageRegistrar.adminRole();
    if ( owner.getType() == RepositoryFileSid.Type.ROLE ) {
      return role.equals( owner.getName() );
    }
    if ( owner.getName().equals( adminUser() ) || owner.getName().equals( bean( "repositoryAdminUsername", "pentahoRepoAdmin" ) ) ) {
      return true;
    }
    try {
      IUserRoleListService users = PentahoSystem.get( IUserRoleListService.class );
      List<String> roles = users == null ? null : users.getRolesForUser( null, owner.getName() );
      return roles != null && roles.contains( role );
    } catch ( RuntimeException e ) {
      LOG.warn( "Couldn't look up the roles of " + owner.getName() + ", who owns a settings file: it isn't trusted", e );
      return false;
    }
  }

  private static String adminUser() {
    return bean( "singleTenantAdminUserName", "admin" );
  }

  private static String bean( String name, String fallback ) {
    try {
      String v = PentahoSystem.get( String.class, name, null );
      return v == null || v.isBlank() ? fallback : v;
    } catch ( RuntimeException e ) {
      return fallback;
    }
  }
}
