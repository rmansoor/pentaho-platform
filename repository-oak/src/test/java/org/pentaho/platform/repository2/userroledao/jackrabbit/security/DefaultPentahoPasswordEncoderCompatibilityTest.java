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

import org.apache.jackrabbit.core.security.authentication.CryptedSimpleCredentials;
import org.apache.jackrabbit.oak.spi.security.user.util.PasswordUtil;
import org.junit.Test;

import javax.jcr.SimpleCredentials;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-182: DefaultPentahoPasswordEncoder no longer uses Jackrabbit 2's CryptedSimpleCredentials. Every hash already
 * in a repository must still be accepted, and new hashes must be ones both Jackrabbit 2 and Oak accept.
 */
public class DefaultPentahoPasswordEncoderCompatibilityTest {

  private static final List<String> PASSWORDS = Arrays.asList( "password", "p", "Pässwörd-日本語-🔑", " spaces  ",
    "{SHA-256}looks-like-a-hash", "a-b-c-1000-d", String.join( "", java.util.Collections.nCopies( 300, "x" ) ) );

  private final DefaultPentahoPasswordEncoder encoder = new DefaultPentahoPasswordEncoder();

  private static String jackrabbit2Hash( String password ) throws Exception {
    return new CryptedSimpleCredentials( new SimpleCredentials( "u", password.toCharArray() ) ).getPassword();
  }

  private static boolean jackrabbit2Accepts( String hash, String password ) throws Exception {
    return new CryptedSimpleCredentials( "u", hash ).matches( new SimpleCredentials( "u", password.toCharArray() ) );
  }

  private static String hex( byte[] bytes ) {
    StringBuilder s = new StringBuilder();
    for ( byte b : bytes ) {
      s.append( String.format( "%02x", b ) );
    }
    return s.toString();
  }

  @Test
  public void newHashesHaveTheRepositoryFormat() {
    String hash = encoder.encode( "password" );
    assertTrue( hash, hash.matches( "\\{SHA-256}[0-9a-f]{16}-1000-[0-9a-f]{64}" ) );
    assertFalse( "salted", hash.equals( encoder.encode( "password" ) ) );
  }

  @Test
  public void jackrabbit2AndOakAcceptItsHashes() throws Exception {
    for ( String password : PASSWORDS ) {
      String hash = encoder.encode( password );
      assertTrue( password, jackrabbit2Accepts( hash, password ) );
      assertFalse( password, jackrabbit2Accepts( hash, password + "x" ) );
      assertTrue( password, PasswordUtil.isSame( hash, password ) );
      assertFalse( password, PasswordUtil.isSame( hash, password + "x" ) );
    }
  }

  @Test
  public void itAcceptsJackrabbit2AndOakHashes() throws Exception {
    for ( String password : PASSWORDS ) {
      for ( String hash : new String[] { jackrabbit2Hash( password ), PasswordUtil.buildPasswordHash( password ) } ) {
        assertTrue( hash, encoder.matches( password, hash ) );
        assertFalse( hash, encoder.matches( password + "x", hash ) );
        assertFalse( hash, encoder.matches( "", hash ) );
      }
    }
  }

  /** Older forms in repositories: unsalted, salted without iterations, other algorithms, and plain text. */
  @Test
  public void olderFormsAreJudgedAsJackrabbit2JudgesThem() throws Exception {
    String sha1 = "{sha1}" + hex( MessageDigest.getInstance( "SHA-1" ).digest( "password".getBytes( StandardCharsets.UTF_8 ) ) );
    String sha256 = "{SHA-256}" + hex( MessageDigest.getInstance( "SHA-256" ).digest( "password".getBytes(
      StandardCharsets.UTF_8 ) ) );
    String saltedNoIterations = DefaultPentahoPasswordEncoder.hash( "password", "SHA-256", "0011223344556677", 1 );
    String sha512 = DefaultPentahoPasswordEncoder.hash( "password", "SHA-512", "a1b2c3d4e5f60718", 2000 );
    List<String> stored = Arrays.asList( sha1, sha256, saltedNoIterations, sha512, "password", "{SHA-256}abc-1000-def",
      "{nosuch}password", "{SHA-256}", "{SHA-256}abc-x-def", "" );
    for ( String hash : stored ) {
      for ( String attempt : new String[] { "password", "wrong", "{nosuch}password" } ) {
        assertEquals( hash + " / " + attempt, jackrabbit2Accepts( hash, attempt ), encoder.matches( attempt, hash ) );
      }
    }
  }
}
