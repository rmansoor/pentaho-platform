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

package org.pentaho.platform.tray.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.List;

/**
 * Files and folders only the account running the server can read: POSIX permissions where there are some, otherwise
 * (Windows) an access list with the owner alone.
 */
final class OwnerOnly {

  private OwnerOnly() {
  }

  /** Creates the folder if needed and closes it to everyone but its owner. */
  static Path folder( Path dir ) throws IOException {
    Files.createDirectories( dir );
    restrict( dir, true );
    return dir;
  }

  /** Writes the file so that nobody else can read it, not even for a moment: a closed copy, then moved in place. */
  static void write( Path file, String text ) throws IOException {
    Path tmp = file.resolveSibling( file.getFileName() + ".tmp" );
    Files.deleteIfExists( tmp );
    Files.createFile( tmp );
    restrict( tmp, false );
    Files.write( tmp, text.getBytes( StandardCharsets.UTF_8 ), StandardOpenOption.TRUNCATE_EXISTING );
    Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    restrict( file, false );
  }

  static void restrict( Path path, boolean folder ) throws IOException {
    PosixFileAttributeView posix = Files.getFileAttributeView( path, PosixFileAttributeView.class );
    if ( posix != null ) {
      posix.setPermissions( PosixFilePermissions.fromString( folder ? "rwx------" : "rw-------" ) );
      return;
    }
    AclFileAttributeView acl = Files.getFileAttributeView( path, AclFileAttributeView.class );
    FileOwnerAttributeView owner = Files.getFileAttributeView( path, FileOwnerAttributeView.class );
    if ( acl == null || owner == null ) {
      throw new IOException( "can't limit who reads " + path );
    }
    UserPrincipal me = owner.getOwner();
    acl.setAcl( List.of( AclEntry.newBuilder().setType( AclEntryType.ALLOW ).setPrincipal( me )
      .setPermissions( EnumSet.allOf( AclEntryPermission.class ) ).build() ) );
  }

  /** True when only the owner may read the path (always true where neither POSIX nor access lists exist). */
  static boolean isClosed( Path path ) throws IOException {
    PosixFileAttributeView posix = Files.getFileAttributeView( path, PosixFileAttributeView.class );
    if ( posix != null ) {
      String p = PosixFilePermissions.toString( posix.readAttributes().permissions() );
      return p.substring( 3 ).equals( "------" );
    }
    AclFileAttributeView acl = Files.getFileAttributeView( path, AclFileAttributeView.class );
    if ( acl == null ) {
      return true;
    }
    UserPrincipal me = Files.getOwner( path );
    return acl.getAcl().stream().allMatch( e -> e.type() != AclEntryType.ALLOW || e.principal().equals( me ) );
  }
}
