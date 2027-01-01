/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * CWDI-649: the key Tray encrypts the logs of ended runs with (Tray's tray.runs.logs.key-file: 32 bytes in Base64 in
 * the first line, older keys in the next). Made once with a secure random generator and written so only the server's
 * account can read it. A file that exists is never replaced, because the logs kept so far can only be read with it;
 * never printed or logged.
 */
final class RunLogKey {

  private static final SecureRandom RANDOM = new SecureRandom();

  private RunLogKey() {
  }

  /** The key file, made first if it is missing or empty. */
  static Path ensure( Path file ) throws IOException {
    OwnerOnly.folder( file.getParent() );
    if ( Files.isRegularFile( file ) && Files.size( file ) > 0 ) {
      OwnerOnly.restrict( file, false );
      return file;
    }
    byte[] key = new byte[ 32 ];
    RANDOM.nextBytes( key );
    OwnerOnly.write( file, Base64.getEncoder().encodeToString( key ) + "\n" );
    return file;
  }

  /** The current key's bytes; for tests. */
  static byte[] read( Path file ) throws IOException {
    String first = Files.readAllLines( file, StandardCharsets.UTF_8 ).get( 0 ).trim();
    return Base64.getDecoder().decode( first );
  }
}
