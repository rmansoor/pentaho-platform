/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;

/**
 * CWBA-1429: the SHA-256 of repository files the samples code has hashed, so the Samples dialog and the importer don't
 * read every piece again on each call (a large model or schema is several MB from the repository). A file's entry is
 * keyed by what changes whenever its content changes: its id, version, last-modified time and size. A file without an
 * id or a last-modified time is never cached. Least recently used entries go first, past {@link #MAX} of them.
 */
final class PieceHashes {

  static final int MAX = 4096;

  /** Opens the content of a file, only when its hash isn't known. */
  @FunctionalInterface
  interface Content {
    InputStream open() throws IOException;
  }

  private final Map<String, String> hashes = new LinkedHashMap<>( 64, 0.75f, true ) {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, String> eldest ) {
      return size() > MAX;
    }
  };
  private int reads;

  /** The SHA-256 (hex) of the file's content: the one known for this version of it, or read now. */
  String sha256( RepositoryFile file, Content content ) throws IOException {
    String key = key( file );
    if ( key != null ) {
      synchronized ( this ) {
        String known = hashes.get( key );
        if ( known != null ) {
          return known;
        }
      }
    }
    String sha;
    try ( InputStream in = content.open() ) {
      if ( in == null ) {
        return null;
      }
      sha = PlatformSamplesEnvironment.sha256( in );
    }
    synchronized ( this ) {
      reads++;
      if ( key != null ) {
        hashes.put( key, sha );
      }
    }
    return sha;
  }

  /** How many times content was read (for tests). */
  synchronized int reads() {
    return reads;
  }

  static String key( RepositoryFile file ) {
    if ( file == null || file.getId() == null || file.getLastModifiedDate() == null ) {
      return null;
    }
    return file.getId() + "\n" + file.getVersionId() + "\n" + file.getLastModifiedDate().getTime() + "\n"
      + file.getFileSize();
  }
}
