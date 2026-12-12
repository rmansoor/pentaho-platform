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



package org.pentaho.platform.repository2.userroledao.jackrabbit.security;

import org.apache.commons.lang3.Validate;
import org.pentaho.platform.engine.security.messages.Messages;
import org.pentaho.platform.util.StringUtil;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Default password encoder for the BI Server.
 *
 * <p>
 * Hashes in the repository's own format, as Jackrabbit 2 ({@code CryptedSimpleCredentials}) and Oak
 * ({@code PasswordUtil}) both write and read it: {@code {SHA-256}salt-iterations-hash}, with an 8-byte salt and 1000
 * iterations. It also checks the older forms those accept: {@code {alg}salt-hash} and {@code {alg}hash}, and a password
 * stored as plain text (Jackrabbit 2 accepted those). Written here rather than borrowed from Jackrabbit 2, which the
 * server no longer ships (CWBA-182); {@code DefaultPentahoPasswordEncoderCompatibilityTest} holds it to both.
 * </p>
 *
 * <p>
 * This class is instantiated by Pentaho Admin Console so there should not be a dependency on classes to which PAC
 * will not have access.
 * </p>
 *
 * <p>
 * This implementation of password encoding is completely independent of any datasource connection password
 * encoding.
 * </p>
 *
 * @author mlowery
 */
public class DefaultPentahoPasswordEncoder implements PasswordEncoder {

  public String encodePassword( final String rawPass, final Object salt ) throws DataAccessException {
    Validate.notNull( rawPass, Messages.getInstance().getString(
        "DefaultPentahoPasswordEncoder.ERROR_0001_RAWPASS_CANNOT_BE_NULL" ) ); //$NON-NLS-1$

    if ( StringUtil.isEmpty( rawPass ) ) {
      return rawPass;
    }
    byte[] saltBytes = new byte[ SALT_SIZE ];
    RANDOM.nextBytes( saltBytes );
    return hash( rawPass, DEFAULT_ALGORITHM, hex( saltBytes ), DEFAULT_ITERATIONS );
  }

  public boolean isPasswordValid( final String encPass, final String rawPass, final Object salt )
    throws DataAccessException {
    try {
      Validate.notNull( encPass, Messages.getInstance().getString(
          "DefaultPentahoPasswordEncoder.ERROR_0002_ENCPASS_CANNOT_BE_NULL" ) ); //$NON-NLS-1$
      Validate.notNull( rawPass, Messages.getInstance().getString(
          "DefaultPentahoPasswordEncoder.ERROR_0001_RAWPASS_CANNOT_BE_NULL" ) ); //$NON-NLS-1$
    } catch ( IllegalArgumentException | NullPointerException e ) {
      return false;
    }
    String expected = rehash( encPass, rawPass );
    return MessageDigest.isEqual( encPass.getBytes( StandardCharsets.UTF_8 ),
      expected.getBytes( StandardCharsets.UTF_8 ) );
  }

  static final String DEFAULT_ALGORITHM = "SHA-256";

  static final int SALT_SIZE = 8;

  static final int DEFAULT_ITERATIONS = 1000;

  private static final SecureRandom RANDOM = new SecureRandom();

  /**
   * {@code rawPass} hashed the way {@code encPass} was: its algorithm, salt and iterations. A stored value that is not
   * a hash of a known algorithm is plain text, compared as it is.
   */
  static String rehash( String encPass, String rawPass ) {
    int end = encPass.startsWith( "{" ) ? encPass.indexOf( '}' ) : -1;
    if ( end < 0 ) {
      return rawPass;
    }
    String algorithm = encPass.substring( 1, end );
    try {
      MessageDigest.getInstance( algorithm );
    } catch ( NoSuchAlgorithmException e ) {
      return rawPass;
    }
    String rest = encPass.substring( end + 1 );
    int dash = rest.indexOf( '-' );
    if ( dash < 0 ) {
      return hash( rawPass, algorithm, null, 1 );
    }
    String salt = rest.substring( 0, dash );
    int second = rest.indexOf( '-', dash + 1 );
    int iterations = 1;
    if ( second > 0 ) {
      try {
        iterations = Integer.parseInt( rest.substring( dash + 1, second ) );
      } catch ( NumberFormatException e ) {
        return rawPass;
      }
    }
    return hash( rawPass, algorithm, salt, iterations );
  }

  /** {@code {algorithm}[salt-][iterations-]digest}, the digest taken {@code iterations} times over salt + password. */
  static String hash( String password, String algorithm, String salt, int iterations ) {
    StringBuilder result = new StringBuilder( "{" ).append( algorithm ).append( '}' );
    String data = password;
    if ( salt != null && !salt.isEmpty() ) {
      data = salt + password;
      result.append( salt ).append( '-' );
      if ( iterations > 1 ) {
        result.append( iterations ).append( '-' );
      }
    }
    try {
      MessageDigest digest = MessageDigest.getInstance( algorithm );
      byte[] bytes = data.getBytes( StandardCharsets.UTF_8 );
      for ( int i = 0; i < iterations; i++ ) {
        digest.reset();
        bytes = digest.digest( bytes );
      }
      return result.append( hex( bytes ) ).toString();
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  private static String hex( byte[] bytes ) {
    StringBuilder hex = new StringBuilder( bytes.length * 2 );
    for ( byte b : bytes ) {
      hex.append( Character.forDigit( ( b >> 4 ) & 0xf, 16 ) ).append( Character.forDigit( b & 0xf, 16 ) );
    }
    return hex.toString();
  }

  @Override public String encode( CharSequence charSequence ) {
    return this.encodePassword( charSequence.toString(), null );
  }

  @Override public boolean matches( CharSequence charSequence, String s ) {
    return isPasswordValid( s, charSequence.toString(), null );
  }
}
