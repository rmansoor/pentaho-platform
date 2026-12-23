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
package org.pentaho.platform.security.sso;

import org.pentaho.platform.security.tokens.RecordSeal;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.DataProperty;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Federated users in the repository, one hidden file per user under {@code /etc/helix-sso/users}
 * (admin-only, like the rest of {@code /etc}; included in repository backups and exports). File
 * names are a hash of the user name, so any user name is safe; the name itself is inside the file.
 * Read and written as the system user: sign-ins and scheduled runs happen without an admin session.
 */
public class RepositoryFederatedUserPersistence implements FederatedUserPersistence {

  private static final Log logger = LogFactory.getLog( RepositoryFederatedUserPersistence.class );

  static final String ETC = "/etc";
  static final String ROOT = ETC + "/helix-sso";
  /** Where helix-sso keeps the key that seals its records (system/helix-sso/record.key). */
  public static final String SYSTEM_FOLDER = "system/helix-sso";
  /** helix-sso's access tokens. */
  public static final String TOKENS = ROOT + "/tokens";
  static final String USERS = ROOT + "/users";

  static final String NODE = "federated-user";
  static final String NAME = "name";
  static final String ROLES = "roles";
  static final String IDP = "idp";
  static final String SUB = "sub";
  static final String TID = "tid";
  static final String OID = "oid";
  static final String EMAIL = "email";
  static final String EMAIL_VERIFIED = "email-verified";
  static final String LAST_SIGN_IN = "last-sign-in";

  /** Runs repository work as the system user (the core interface, kept here under its old name). */
  public interface SystemRunner extends org.pentaho.platform.security.tokens.SystemRunner {
  }

  private final Supplier<IUnifiedRepository> repository;
  private final RecordSeal seal;
  /** Files already reported as refused, so that each is logged once. */
  private final Set<String> refused = ConcurrentHashMap.newKeySet();
  private final SystemRunner system;

  public RepositoryFederatedUserPersistence() {
    this( () -> PentahoSystem.get( IUnifiedRepository.class ), new SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        ISecurityHelper helper = SecurityHelper.getInstance();
        return helper.runAsSystem( work );
      }
    }, RecordSeal.forPlatform( SYSTEM_FOLDER ) );
  }

  RepositoryFederatedUserPersistence( Supplier<IUnifiedRepository> repository, SystemRunner system, RecordSeal seal ) {
    this.repository = repository;
    this.system = system;
    this.seal = seal;
  }

  @Override
  public List<FederatedUser> loadAll() throws Exception {
    return system.run( () -> {
      IUnifiedRepository repo = repo();
      List<FederatedUser> out = new ArrayList<>();
      RepositoryFile folder = repo.getFile( USERS );
      if ( folder == null ) {
        return out;
      }
      // The user files are hidden: ask for hidden files explicitly (the plain call skips them).
      for ( RepositoryFile file : repo.getChildren( folder.getId(), "*", Boolean.TRUE ) ) {
        if ( file.isFolder() ) {
          continue;
        }
        NodeRepositoryFileData data = repo.getDataForRead( file.getId(), NodeRepositoryFileData.class );
        FederatedUser user = data == null ? null : accepted( file, data.getNode() );
        if ( user != null ) {
          out.add( user );
        }
      }
      return out;
    } );
  }

  /** Reads only this user's file: its name comes from the user's name. */
  @Override
  public FederatedUser load( String name ) throws Exception {
    return system.run( () -> {
      IUnifiedRepository repo = repo();
      RepositoryFile file = repo.getFile( USERS + RepositoryFile.SEPARATOR + fileName( name ) );
      if ( file == null || file.isFolder() ) {
        return null;
      }
      NodeRepositoryFileData data = repo.getDataForRead( file.getId(), NodeRepositoryFileData.class );
      FederatedUser user = data == null ? null : accepted( file, data.getNode() );
      return user != null && name.equals( user.getName() ) ? user : null;
    } );
  }

  /**
   * The record in a file, used only when it carries this server's seal ({@link RecordSeal}). Anything else is
   * refused and logged once.
   */
  private FederatedUser accepted( RepositoryFile file, DataNode node ) {
    if ( !seal.holds( node ) ) {
      return refuse( file, "it is not sealed by this server" );
    }
    FederatedUser record = fromNode( node );
    return record;
  }

  private FederatedUser refuse( RepositoryFile file, String why ) {
    if ( refused.add( String.valueOf( file.getId() ) ) ) {
      logger.warn( "Ignored the user file " + file.getPath() + " (" + file.getId() + "): " + why );
    }
    return null;
  }

  /** The ids of the files refused so far. */
  Set<String> refused() {
    return Set.copyOf( refused );
  }

  @Override
  public void save( FederatedUser user ) throws Exception {
    system.run( () -> {
      IUnifiedRepository repo = repo();
      NodeRepositoryFileData data = new NodeRepositoryFileData( seal.seal( toNode( user ) ) );
      RepositoryFile existing = repo.getFile( USERS + RepositoryFile.SEPARATOR + fileName( user.getName() ) );
      if ( existing == null ) {
        RepositoryFile folder = folder( repo );
        repo.createFile( folder.getId(),
          new RepositoryFile.Builder( fileName( user.getName() ) ).hidden( true ).build(), data, null );
      } else {
        repo.updateFile( existing, data, null );
      }
      return null;
    } );
  }

  @Override
  public void delete( String name ) throws Exception {
    system.run( () -> {
      IUnifiedRepository repo = repo();
      RepositoryFile existing = repo.getFile( USERS + RepositoryFile.SEPARATOR + fileName( name ) );
      if ( existing != null ) {
        repo.deleteFile( existing.getId(), true, null );
      }
      return null;
    } );
  }

  private IUnifiedRepository repo() {
    IUnifiedRepository repo = repository.get();
    if ( repo == null ) {
      throw new IllegalStateException( "The repository is not available yet" );
    }
    return repo;
  }

  /** /etc/helix-sso/users, made (hidden) on first use. */
  private static RepositoryFile folder( IUnifiedRepository repo ) {
    RepositoryFile users = repo.getFile( USERS );
    if ( users != null ) {
      return users;
    }
    RepositoryFile root = repo.getFile( ROOT );
    if ( root == null ) {
      RepositoryFile etc = repo.getFile( ETC );
      if ( etc == null ) {
        throw new IllegalStateException( ETC + " is missing from the repository" );
      }
      root = repo.createFolder( etc.getId(), new RepositoryFile.Builder( "helix-sso" ).folder( true ).hidden( true ).build(), null );
    }
    return repo.createFolder( root.getId(), new RepositoryFile.Builder( "users" ).folder( true ).hidden( true ).build(), null );
  }

  static String fileName( String userName ) {
    try {
      byte[] hash = MessageDigest.getInstance( "SHA-256" ).digest( userName.getBytes( StandardCharsets.UTF_8 ) );
      return "user-" + HexFormat.of().formatHex( hash );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  static DataNode toNode( FederatedUser user ) {
    DataNode node = new DataNode( NODE );
    node.setProperty( NAME, user.getName() );
    node.setProperty( ROLES, String.join( "\n", user.getRoles() ) );
    if ( user.getIdp() != null ) {
      node.setProperty( IDP, user.getIdp() );
    }
    if ( user.getSub() != null ) {
      node.setProperty( SUB, user.getSub() );
    }
    if ( user.getOid() != null ) {
      node.setProperty( TID, user.getTid() );
      node.setProperty( OID, user.getOid() );
    }
    if ( user.getEmail() != null ) {
      node.setProperty( EMAIL, user.getEmail() );
      node.setProperty( EMAIL_VERIFIED, user.isEmailVerified() );
    }
    if ( user.getLastSignIn() != null ) {
      node.setProperty( LAST_SIGN_IN, Date.from( user.getLastSignIn() ) );
    }
    return node;
  }

  static FederatedUser fromNode( DataNode node ) {
    String name = string( node, NAME );
    if ( name == null || name.isEmpty() ) {
      return null;
    }
    String roles = string( node, ROLES );
    List<String> roleList = roles == null || roles.isEmpty() ? List.of() : Arrays.asList( roles.split( "\n" ) );
    DataProperty last = node.getProperty( LAST_SIGN_IN );
    return new FederatedUser( name, roleList, string( node, IDP ), string( node, SUB ), string( node, TID ),
      string( node, OID ), string( node, EMAIL ), verified( node ),
      last == null || last.getDate() == null ? null : last.getDate().toInstant() );
  }

  /** Records saved before CWBA-810 have no such property: not verified. */
  private static boolean verified( DataNode node ) {
    DataProperty p = node.getProperty( EMAIL_VERIFIED );
    return p != null && p.getBoolean();
  }

  private static String string( DataNode node, String property ) {
    DataProperty p = node.getProperty( property );
    return p == null ? null : p.getString();
  }
}
