/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.cloudstorage;

import java.security.Provider;

/**
 * Whether the host has the Bouncy Castle that SMB connections need (CWBA-1046). The SMB client signs in with NTLM, whose
 * MD4 the JDK doesn't have; it takes it from Bouncy Castle, 1.79 or later ({@code bcprov-jdk18on} or
 * {@code bcprov-jdk15to18}). The plugin doesn't bring its own copy: the webapp has one in {@code WEB-INF/lib}, and two
 * copies of the same classes on one class path is what that avoids. Without a good one the SMB type isn't offered.
 */
final class BouncyCastle {

  static final String PROVIDER = "org.bouncycastle.jce.provider.BouncyCastleProvider";
  static final int[] LEAST = { 1, 79 };

  private BouncyCastle() {
  }

  /** Why SMB can't run with the Bouncy Castle {@code loader} sees, or null when it can. */
  static String problem( ClassLoader loader ) {
    String version;
    try {
      Class<?> c = Class.forName( PROVIDER, false, loader );
      version = ( (Provider) c.getDeclaredConstructor().newInstance() ).getVersionStr();
    } catch ( ReflectiveOperationException | LinkageError | ClassCastException e ) {
      return "Bouncy Castle isn't on the server (bcprov-jdk18on or bcprov-jdk15to18, 1.79 or later, in WEB-INF/lib)";
    }
    return problemOf( version );
  }

  /** Why this Bouncy Castle version is too old, or null when it is new enough. */
  static String problemOf( String version ) {
    int[] v = parse( version );
    boolean ok = v != null && ( v[ 0 ] > LEAST[ 0 ] || v[ 0 ] == LEAST[ 0 ] && v[ 1 ] >= LEAST[ 1 ] );
    return ok ? null : "the server's Bouncy Castle is " + ( version == null ? "of an unknown version" : version )
      + "; SMB needs 1.79 or later (bcprov-jdk18on or bcprov-jdk15to18 in WEB-INF/lib)";
  }

  /** Major and minor of "1.85", "1.85.2" or "BC 1.85"; null when there are none. */
  static int[] parse( String version ) {
    if ( version == null ) {
      return null;
    }
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "(\\d+)\\.(\\d+)" ).matcher( version );
    return m.find() ? new int[] { Integer.parseInt( m.group( 1 ) ), Integer.parseInt( m.group( 2 ) ) } : null;
  }
}
