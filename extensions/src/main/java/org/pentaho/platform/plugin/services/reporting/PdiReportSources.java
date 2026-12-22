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

package org.pentaho.platform.plugin.services.reporting;

import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Whether a report run on this server may run the Pentaho Data Integration transformation of one of its data
 * sources. The report engine asks this class by name before it starts a transformation (classic-extensions-kettle's
 * {@code KettleRunPolicy}); a transformation runs inside the server, with the server's rights, so:
 * <ol>
 * <li>a transformation an administrator put on the allow list runs: {@value #ALLOW_LIST} under the solution folder,
 * one SHA-256 per line (the refusal in the audit log names it), empty by default;</li>
 * <li>otherwise, for a report that is a file in the repository: only when everyone who can change that file (its
 * owner and every user or role with write permission, inherited ones included) has Administer Security, that is,
 * an administrator published it and no one else can replace it;</li>
 * <li>otherwise (a report that isn't a repository file, such as an upload or an unsaved preview): only when the user
 * running it has Administer Security.</li>
 * </ol>
 * Every refusal is written to the audit log {@value #AUDIT}.
 */
public final class PdiReportSources {
  public static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";
  /** RepositoryResourceLoader's schema: the identifier is the file's repository path. */
  public static final String REPOSITORY_SCHEMA = "pentaho2";
  public static final String ALLOW_LIST = "system/pdi-report-transformations-allowed.txt";
  public static final String AUDIT = "org.pentaho.helix.audit.reports";

  private static final Logger audit = LoggerFactory.getLogger( AUDIT );
  private static final Pattern SHA256 = Pattern.compile( "[0-9a-f]{64}" );

  /** Where the allow list is; replaced by tests. */
  static volatile Supplier<Path> allowListFile = PdiReportSources::defaultAllowListFile;
  /** The repository's view of who can change a file; replaced by tests. */
  static volatile Writers writers = PdiReportSources::repositoryWriters;
  /** Whether the signed-in user has Administer Security; replaced by tests. */
  static volatile Supplier<Boolean> callerIsAdministrator = PdiReportSources::sessionIsAdministrator;
  /** Whether a user or role has Administer Security; replaced by tests. */
  static volatile Administrators administrators = PdiReportSources::hasAdministerSecurity;

  private static volatile Path cachedPath;
  private static volatile FileTime cachedTime;
  private static volatile Set<String> cachedList = Collections.emptySet();

  private PdiReportSources() {
  }

  /** Who can change a repository file: its owner and the recipients of write permission, or null when there is no file. */
  interface Writers {
    List<RepositoryFileSid> of( String path ) throws Exception;
  }

  interface Administrators {
    boolean test( RepositoryFileSid sid );
  }

  /**
   * Called by the report engine, by name, before a transformation of a report's data source runs.
   *
   * @param schema         the schema of the report's outermost resource key
   * @param identifier     that key's identifier (for a repository file, its path)
   * @param transformation the transformation's name, for the log
   * @param sha256         the SHA-256 (hex) of the transformation as it will run
   * @return null to run it, or why it may not run
   */
  public static String refusal( String schema, String identifier, String transformation, String sha256 ) {
    String why;
    try {
      why = reason( schema, identifier, sha256 );
    } catch ( Exception | LinkageError e ) {
      why = "the server could not check who can change the report";
      audit.warn( "PDI report source check failed for report {}: {}", describe( schema, identifier ), e.toString() );
    }
    if ( why != null ) {
      audit.warn( "Refused to run transformation '{}' (sha256 {}) for report {}, user {}: {}", clean( transformation ),
        sha256, describe( schema, identifier ), user(), why );
    }
    return why;
  }

  static String reason( String schema, String identifier, String sha256 ) throws Exception {
    if ( sha256 != null && allowList().contains( sha256.toLowerCase( Locale.ROOT ) ) ) {
      return null;
    }
    String allow = "add its SHA-256 " + sha256 + " as a line to pentaho-solutions/" + ALLOW_LIST
      + " (read without a restart)";
    if ( REPOSITORY_SCHEMA.equals( schema ) && identifier != null && !identifier.isEmpty() ) {
      List<RepositoryFileSid> who = writers.of( identifier );
      if ( who == null ) {
        return "the report is not a file in the repository. To let it run anyway, an administrator can " + allow + ".";
      }
      Set<String> others = new LinkedHashSet<>();
      for ( RepositoryFileSid sid : who ) {
        if ( !administrators.test( sid ) ) {
          others.add( ( sid.getType() == RepositoryFileSid.Type.ROLE ? "role " : "user " ) + sid.getName() );
        }
      }
      if ( others.isEmpty() ) {
        return null;
      }
      return "a report's PDI transformation runs on this server only when everyone who can change the report has"
        + " Administer Security, and " + String.join( ", ", others ) + " can change " + identifier + ". To let it run,"
        + " an administrator can either remove write permission for them on the report (and its folders, if it"
        + " inherits), or " + allow + ".";
    }
    if ( Boolean.TRUE.equals( callerIsAdministrator.get() ) ) {
      return null;
    }
    return "the report is not a repository file, so its PDI transformation runs only for administrators. To let it"
      + " run, save the report in the repository where only administrators can change it, or an administrator can "
      + allow + ".";
  }

  /** The allow list's entries, read again when the file changes. */
  static Set<String> allowList() {
    Path file = allowListFile.get();
    if ( file == null || !Files.isRegularFile( file ) ) {
      return Collections.emptySet();
    }
    try {
      FileTime time = Files.getLastModifiedTime( file );
      if ( file.equals( cachedPath ) && time.equals( cachedTime ) ) {
        return cachedList;
      }
      Set<String> entries = new HashSet<>();
      for ( String line : Files.readAllLines( file, StandardCharsets.UTF_8 ) ) {
        int hash = line.indexOf( '#' );
        String value = ( hash >= 0 ? line.substring( 0, hash ) : line ).trim().toLowerCase( Locale.ROOT );
        if ( SHA256.matcher( value ).matches() ) {
          entries.add( value );
        }
      }
      cachedList = Collections.unmodifiableSet( entries );
      cachedTime = time;
      cachedPath = file;
      return cachedList;
    } catch ( IOException e ) {
      audit.warn( "Can't read the PDI transformation allow list {}: {}", file, e.toString() );
      return Collections.emptySet();
    }
  }

  private static Path defaultAllowListFile() {
    String path = PentahoSystem.getApplicationContext() == null ? null
      : PentahoSystem.getApplicationContext().getSolutionPath( ALLOW_LIST );
    return path == null ? null : Paths.get( path );
  }

  private static List<RepositoryFileSid> repositoryWriters( String path ) throws Exception {
    return SecurityHelper.getInstance().runAsSystem( () -> {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
      RepositoryFile file = repo == null ? null : repo.getFile( path );
      if ( file == null || file.isFolder() ) {
        return null;
      }
      List<RepositoryFileSid> out = new ArrayList<>();
      RepositoryFileAcl acl = repo.getAcl( file.getId() );
      if ( acl != null && acl.getOwner() != null ) {
        out.add( acl.getOwner() );
      }
      List<RepositoryFileAce> aces = repo.getEffectiveAces( file.getId() );
      if ( aces != null ) {
        for ( RepositoryFileAce ace : aces ) {
          if ( ace.getPermissions().contains( RepositoryFilePermission.WRITE )
            || ace.getPermissions().contains( RepositoryFilePermission.ALL ) ) {
            out.add( ace.getSid() );
          }
        }
      }
      return out;
    } );
  }

  private static boolean hasAdministerSecurity( RepositoryFileSid sid ) {
    IRoleAuthorizationPolicyRoleBindingDao bindings = PentahoSystem.get( IRoleAuthorizationPolicyRoleBindingDao.class );
    if ( bindings == null || sid == null || sid.getName() == null ) {
      return false;
    }
    List<String> roles;
    if ( sid.getType() == RepositoryFileSid.Type.ROLE ) {
      roles = Collections.singletonList( sid.getName() );
    } else {
      IUserRoleListService users = PentahoSystem.get( IUserRoleListService.class );
      roles = users == null ? null : users.getRolesForUser( null, sid.getName() );
    }
    if ( roles == null || roles.isEmpty() ) {
      return false;
    }
    List<String> logical = bindings.getBoundLogicalRoleNames( roles );
    return logical != null && logical.contains( ADMINISTER_SECURITY );
  }

  private static Boolean sessionIsAdministrator() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
  }

  private static String user() {
    return PentahoSessionHolder.getSession() == null ? "(none)" : clean( PentahoSessionHolder.getSession().getName() );
  }

  private static String describe( String schema, String identifier ) {
    return clean( schema ) + ":" + clean( identifier );
  }

  private static String clean( String s ) {
    return s == null ? "" : s.replaceAll( "\\p{Cntrl}", " " );
  }
}
