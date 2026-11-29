/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.pentaho.platform.repository.RepositoryFilenameUtils;

/**
 * The ACL stored on one node, as Pentaho reads it: the owner and the inheritance flag (Pentaho keeps both in a
 * metadata entry, the first one in the ACL, whose principal is named {@code org.pentaho.jcr:<owner>:<inheriting>}),
 * and the remaining entries in order. The root node's ACL has no metadata: no owner, and it does not inherit.
 */
public final class PentahoAcl {

  /** Prefix of the metadata entry's principal name (JcrAclMetadataStrategy.AclMetadataPrincipal). */
  public static final String METADATA_PRINCIPAL_PREFIX = "org.pentaho.jcr:";

  private final String owner;

  private final boolean entriesInheriting;

  private final List<PentahoAce> entries;

  public PentahoAcl( String owner, boolean entriesInheriting, List<PentahoAce> entries ) {
    this.owner = owner;
    this.entriesInheriting = entriesInheriting;
    this.entries = Collections.unmodifiableList( new ArrayList<>( entries ) );
  }

  /** @return the owner's principal name, or null (root, or no metadata) */
  public String getOwner() {
    return owner;
  }

  public boolean isEntriesInheriting() {
    return entriesInheriting;
  }

  /** @return the entries after the metadata entry, in ACL order */
  public List<PentahoAce> getEntries() {
    return entries;
  }

  /**
   * Builds an ACL from the entries as stored, reading and removing the metadata entry if it comes first.
   *
   * @param stored all entries, metadata entry included, in ACL order
   */
  public static PentahoAcl fromStoredEntries( List<PentahoAce> stored ) {
    if ( !stored.isEmpty() && isMetadataPrincipal( stored.get( 0 ).getPrincipal() ) ) {
      String[] tokens = stored.get( 0 ).getPrincipal().split( ":" );
      if ( tokens.length == 3 ) {
        return new PentahoAcl( RepositoryFilenameUtils.unescape( tokens[ 1 ] ), Boolean.parseBoolean( tokens[ 2 ] ),
          stored.subList( 1, stored.size() ) );
      }
    }
    return new PentahoAcl( null, false, stored );
  }

  public static boolean isMetadataPrincipal( String principal ) {
    return principal != null && principal.startsWith( METADATA_PRINCIPAL_PREFIX );
  }

}
