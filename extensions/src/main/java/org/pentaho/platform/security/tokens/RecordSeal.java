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
package org.pentaho.platform.security.tokens;


import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.DataProperty;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * A seal on records kept in the repository (access tokens, SSO users): an HMAC-SHA256 over the record, under a key
 * that lives only on the server, in {@code <system folder>/record.key} (helix-sso: {@code system/helix-sso}), never in
 * the repository. Each kind of record has its own key, so a record sealed for one is not accepted by another. A record that
 * someone wrote without the key, or changed afterwards, doesn't hold, whatever the repository's permissions allowed.
 * Servers that share a repository need the same key file.
 */
public final class RecordSeal {
  static final String PROPERTY = "seal";
  static final String KEY_FILE = "record.key";

  private static final Log logger = LogFactory.getLog( RecordSeal.class );
  private static final String ALGORITHM = "HmacSHA256";

  /** Where the key comes from. */
  public interface KeySource {
    byte[] key() throws IOException;
  }

  private final KeySource source;
  private volatile byte[] key;

  public RecordSeal( KeySource source ) {
    this.source = source;
  }

  /** The server's own key file in a folder of pentaho-solutions (e.g. {@code system/helix-sso}), made at first use. */
  public static RecordSeal forPlatform( String systemFolder ) {
    return new RecordSeal( () -> {
      IApplicationContext context = PentahoSystem.getApplicationContext();
      String folder = context == null ? null : context.getSolutionPath( systemFolder );
      if ( folder == null || folder.isBlank() ) {
        throw new IOException( "The server's system folder is not known yet" );
      }
      return keyFile( Path.of( folder, KEY_FILE ) ).key();
    } );
  }

  /** A key file: read if it is there, else made, for its owner only. Never logged. */
  public static KeySource keyFile( Path file ) {
    return () -> {
      if ( !Files.exists( file ) ) {
        byte[] fresh = new byte[ 32 ];
        new SecureRandom().nextBytes( fresh );
        try {
          Files.createDirectories( file.getParent() );
          Files.write( createForOwner( file ), Base64.getEncoder().encode( fresh ) );
          logger.info( "Made the key that seals records in the repository: " + file
            + ". Servers that share this repository need a copy of it." );
        } catch ( FileAlreadyExistsException e ) {
          // another start made it first: use that one
        }
      }
      checkOwnerOnly( file );
      byte[] key = Base64.getDecoder().decode( new String( Files.readAllBytes( file ), StandardCharsets.US_ASCII ).trim() );
      if ( key.length < 32 ) {
        throw new IOException( "The key in " + file + " is too short" );
      }
      return key;
    };
  }

  private static Path createForOwner( Path file ) throws IOException {
    try {
      return Files.createFile( file, PosixFilePermissions.asFileAttribute( PosixFilePermissions.fromString( "rw-------" ) ) );
    } catch ( UnsupportedOperationException e ) {
      return Files.createFile( file ); // Windows: the folder's permissions decide
    }
  }

  private static void checkOwnerOnly( Path file ) throws IOException {
    Set<PosixFilePermission> permissions;
    try {
      permissions = Files.getPosixFilePermissions( file );
    } catch ( UnsupportedOperationException e ) {
      return;
    }
    if ( !Collections.disjoint( permissions, Set.of( PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE,
      PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE ) ) ) {
      throw new IOException( "Others may read or change " + file + ": allow only its owner (chmod 600)" );
    }
  }

  /** Seals a record: adds the seal to it and returns it. */
  public DataNode seal( DataNode node ) {
    byte[] k = key();
    if ( k == null ) {
      throw new IllegalStateException( "No key to seal records with; see the log" );
    }
    node.setProperty( PROPERTY, Base64.getEncoder().encodeToString( mac( k, node ) ) );
    return node;
  }

  /** Whether the record carries a seal that this server's key made for exactly what it holds. */
  public boolean holds( DataNode node ) {
    DataProperty seal = node == null ? null : node.getProperty( PROPERTY );
    String text = seal == null ? null : seal.getString();
    byte[] k = text == null || text.isEmpty() ? null : key();
    if ( k == null ) {
      return false;
    }
    try {
      return MessageDigest.isEqual( mac( k, node ), Base64.getDecoder().decode( text ) );
    } catch ( IllegalArgumentException e ) {
      return false;
    }
  }

  private byte[] key() {
    byte[] k = key;
    if ( k == null ) {
      synchronized ( this ) {
        if ( key == null ) {
          try {
            key = source.key();
          } catch ( IOException | RuntimeException e ) {
            logger.error( "Can't use the key that seals access tokens and SSO users: " + e.getMessage() );
            return null; // tried again next time
          }
        }
        k = key;
      }
    }
    return k;
  }

  private static String text( DataProperty p ) {
    if ( p.getType() == DataNode.DataPropertyType.DATE ) {
      try {
        return p.getDate() == null ? "null" : Long.toString( p.getDate().getTime() );
      } catch ( IllegalArgumentException e ) {
        return "?" + p.getString(); // not a date after all: never what a sealed date gives
      }
    }
    return String.valueOf( p.getString() );
  }

  /** Over the kind of record and each of its properties but the seal, by name, each part with its length. */
  private static byte[] mac( byte[] key, DataNode node ) {
    List<String> parts = new ArrayList<>();
    parts.add( node.getName() );
    List<DataProperty> properties = new ArrayList<>();
    node.getProperties().forEach( properties::add );
    properties.sort( ( a, b ) -> a.getName().compareTo( b.getName() ) );
    for ( DataProperty p : properties ) {
      if ( PROPERTY.equals( p.getName() ) ) {
        continue;
      }
      parts.add( p.getName() );
      parts.add( p.getType().name() );
      parts.add( text( p ) );
    }
    try {
      Mac mac = Mac.getInstance( ALGORITHM );
      mac.init( new SecretKeySpec( key, ALGORITHM ) );
      for ( String part : parts ) {
        byte[] bytes = part.getBytes( StandardCharsets.UTF_8 );
        mac.update( ( bytes.length + ":" ).getBytes( StandardCharsets.US_ASCII ) );
        mac.update( bytes );
      }
      return mac.doFinal();
    } catch ( GeneralSecurityException e ) {
      throw new IllegalStateException( e );
    }
  }
}
