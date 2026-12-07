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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/**
 * The users the identity provider has signed in, with the roles mapped at their last sign-in. Lets
 * the repository, schedules and pickers know SSO users while they are signed out.
 * <p>
 * Interim storage: a properties file under the plugin folder ({@code system/helix-sso/data}),
 * written atomically at each sign-in. CWBA-289 moves it into the repository and adds the admin view.
 */
public class FederatedUserStore {

  private static final Log logger = LogFactory.getLog( FederatedUserStore.class );
  private static final String ROLES = ".roles";

  private final Path file;
  private final Properties users = new Properties();

  public FederatedUserStore( String path ) {
    this.file = Path.of( path );
    if ( Files.exists( file ) ) {
      try ( InputStream in = Files.newInputStream( file ) ) {
        users.load( in );
      } catch ( IOException e ) {
        logger.error( "Could not read " + file, e );
      }
    }
  }

  /** The identity provider and subject a federated name is bound to; sub is null for older records. */
  public static final class Binding {
    public final String idp;
    public final String sub;

    Binding( String idp, String sub ) {
      this.idp = idp;
      this.sub = sub;
    }
  }

  /** Records a sign-in; the roles replace those of the previous sign-in. */
  public synchronized void record( String user, Collection<String> roles, String idp, String sub, String email ) {
    users.setProperty( user + ROLES, String.join( "|", roles ) );
    users.setProperty( user + ".idp", idp == null ? "" : idp );
    users.setProperty( user + ".sub", sub == null ? "" : sub );
    users.setProperty( user + ".email", email == null ? "" : email );
    users.setProperty( user + ".last-sign-in", Instant.now().toString() );
    save();
  }

  /** Who a federated name belongs to, or null when the name is not federated. */
  public synchronized Binding binding( String user ) {
    if ( !knows( user ) ) {
      return null;
    }
    String idp = users.getProperty( user + ".idp", "" );
    String sub = users.getProperty( user + ".sub", "" );
    return new Binding( idp.isEmpty() ? null : idp, sub.isEmpty() ? null : sub );
  }

  public synchronized boolean knows( String user ) {
    return user != null && users.containsKey( user + ROLES );
  }

  public synchronized List<String> rolesFor( String user ) {
    String value = user == null ? null : users.getProperty( user + ROLES );
    if ( value == null || value.isEmpty() ) {
      return List.of();
    }
    return Arrays.asList( value.split( "\\|" ) );
  }

  public synchronized List<String> allUsers() {
    Set<String> out = new TreeSet<>();
    for ( String key : users.stringPropertyNames() ) {
      if ( key.endsWith( ROLES ) ) {
        out.add( key.substring( 0, key.length() - ROLES.length() ) );
      }
    }
    return new ArrayList<>( out );
  }

  public synchronized List<String> allRoles() {
    Set<String> out = new LinkedHashSet<>();
    for ( String user : allUsers() ) {
      out.addAll( rolesFor( user ) );
    }
    return new ArrayList<>( out );
  }

  public synchronized List<String> usersInRole( String role ) {
    List<String> out = new ArrayList<>();
    for ( String user : allUsers() ) {
      if ( rolesFor( user ).contains( role ) ) {
        out.add( user );
      }
    }
    return out;
  }

  private void save() {
    try {
      Files.createDirectories( file.getParent() );
      Path tmp = file.resolveSibling( file.getFileName() + ".tmp" );
      try ( OutputStream out = Files.newOutputStream( tmp ) ) {
        users.store( out, "Helix SSO federated users" );
      }
      Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    } catch ( IOException e ) {
      logger.error( "Could not write " + file, e );
    }
  }
}
