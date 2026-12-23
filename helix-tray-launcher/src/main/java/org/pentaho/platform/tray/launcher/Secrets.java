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
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Properties;

/**
 * The tokens Tray, the worker and the server share, made at the first start with a secure random generator and kept in
 * tray/data/secrets.properties, which only the server's account can read. They are never printed or logged, and a value
 * that exists is never replaced. An administrator may add {@code database-password} there for a PostgreSQL Tray database.
 */
final class Secrets {

  static final String REGISTRATION = "registration-token";
  static final String ADMIN = "admin-token";
  static final String SUBMIT = "submit-token";
  static final String CARTE = "carte-password";
  static final String DATABASE = "database-password";
  private static final String[] MADE = { REGISTRATION, ADMIN, SUBMIT, CARTE };
  private static final SecureRandom RANDOM = new SecureRandom();

  private final Properties values;

  private Secrets( Properties values ) {
    this.values = values;
  }

  /** The stored tokens; the missing ones are made and saved first. True in {@link #created()} on the first start. */
  static Secrets loadOrCreate( Path file ) throws IOException {
    OwnerOnly.folder( file.getParent() );
    Properties p = new Properties();
    String before = "";
    if ( Files.isRegularFile( file ) ) {
      OwnerOnly.restrict( file, false );
      before = Files.readString( file, StandardCharsets.UTF_8 );
      try ( Reader r = new StringReader( before ) ) {
        p.load( r );
      }
    }
    StringBuilder added = new StringBuilder();
    for ( String key : MADE ) {
      String v = p.getProperty( key );
      if ( v == null || v.isBlank() ) {
        v = token();
        p.setProperty( key, v );
        added.append( key ).append( '=' ).append( v ).append( '\n' );
      }
    }
    if ( added.length() > 0 ) {
      String header = before.isEmpty()
        ? "# Made at the first start of this server (CWDI-330). Only this account may read this file. Don't share it.\n"
        : before.endsWith( "\n" ) ? before : before + "\n";
      OwnerOnly.write( file, header + added );
    }
    Secrets s = new Secrets( p );
    s.created = before.isEmpty();
    return s;
  }

  private boolean created;

  boolean created() {
    return created;
  }

  String get( String key ) {
    String v = values.getProperty( key );
    return v == null ? "" : v.trim();
  }

  /** 32 random bytes as URL-safe text: 43 characters. */
  static String token() {
    byte[] b = new byte[ 32 ];
    RANDOM.nextBytes( b );
    return Base64.getUrlEncoder().withoutPadding().encodeToString( b );
  }

  @Override
  public String toString() {
    return "Secrets[****]";
  }
}
