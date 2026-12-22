/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.plugin.cloudstorage;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Stands in for the secure settings handle in tests: a value is "sealed" for one server, connection and field, and opens
 * only for those, as the real handle's binding does (data-access tests the real encryption).
 */
final class TestSecrets {
  static final String MARK = "test-sealed:";
  private final String server;
  /** Like the real sealing's random IV: the same secret sealed twice is stored differently. */
  private final java.util.concurrent.atomic.AtomicInteger nonce = new java.util.concurrent.atomic.AtomicInteger();

  TestSecrets( String server ) {
    this.server = server;
  }

  String seal( String connectionId, String field, String plain ) {
    return MARK + Base64.getEncoder().encodeToString( ( nonce.incrementAndGet() + "|" + server + "|" + connectionId + "/" + field + "|" + plain )
      .getBytes( StandardCharsets.UTF_8 ) );
  }

  String open( VfsConnectionRecord record, String field ) {
    String stored = record.getSecrets().get( field );
    if ( stored == null || !stored.startsWith( MARK ) ) {
      throw new IllegalStateException( "A stored secret isn't encrypted; save it again" );
    }
    String[] p = new String( Base64.getDecoder().decode( stored.substring( MARK.length() ) ), StandardCharsets.UTF_8 )
      .split( "\\|", 4 );
    if ( !p[ 1 ].equals( server ) || !p[ 2 ].equals( record.getId() + "/" + field ) ) {
      throw new IllegalStateException( "A stored secret can't be decrypted with this server's key; enter it again" );
    }
    return p[ 3 ];
  }
}
