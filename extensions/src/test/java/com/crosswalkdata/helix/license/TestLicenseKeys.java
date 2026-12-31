/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import java.io.IOException;
import java.io.InputStream;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * The test-only license key pair (the same one the crosswalk-license reader's own tests use). The server trusts only
 * the key its license library ships with; test JVMs of this module put {@code src/test/dev-key} on the boot class path
 * (surefire argLine in this module's pom), where the library reads this pair's public half before its embedded key.
 * No package carries it.
 */
final class TestLicenseKeys {

  private static final String FOLDER = "/com/crosswalkdata/helix/license/";

  private TestLicenseKeys() {
  }

  /** The test-only pair: licenses signed with its private half are genuine to the default verifier in tests. */
  static KeyPair pair() throws Exception {
    KeyFactory factory = KeyFactory.getInstance( "EC" );
    return new KeyPair(
      factory.generatePublic( new X509EncodedKeySpec( read( "test-license-public-key.der" ) ) ),
      factory.generatePrivate( new PKCS8EncodedKeySpec( read( "test-license-private-key.der" ) ) ) );
  }

  private static byte[] read( String name ) throws IOException {
    try ( InputStream in = TestLicenseKeys.class.getResourceAsStream( FOLDER + name ) ) {
      if ( in == null ) {
        throw new IOException( "test resource missing: " + FOLDER + name );
      }
      return in.readAllBytes();
    }
  }
}
