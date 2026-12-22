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
package org.pentaho.platform.security.sso;

import org.pentaho.platform.security.tokens.RecordSeal;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Date;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Records of the plugin carry a seal that only a server with the key can make. */
public class RecordSealTest {
  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  static final RecordSeal SEAL = new RecordSeal( () -> "a test key of thirty-two bytes!!".getBytes() );

  private static DataNode record() {
    DataNode node = new DataNode( "access-token" );
    node.setProperty( "id", "abc" );
    node.setProperty( "user", "alice" );
    node.setProperty( "expires", new Date( 1_800_000_000_000L ) );
    return node;
  }

  @Test
  public void aSealedRecordHolds() {
    assertTrue( SEAL.holds( SEAL.seal( record() ) ) );
  }

  @Test
  public void anyChangeBreaksIt() {
    DataNode changed = SEAL.seal( record() );
    changed.setProperty( "user", "admin" );
    assertFalse( SEAL.holds( changed ) );

    DataNode later = SEAL.seal( record() );
    later.setProperty( "expires", new Date( 1_900_000_000_000L ) );
    assertFalse( SEAL.holds( later ) );

    DataNode more = SEAL.seal( record() );
    more.setProperty( "binding", "kc|sub" );
    assertFalse( SEAL.holds( more ) );

    DataNode less = new DataNode( "access-token" );
    less.setProperty( "user", "alice" );
    less.setProperty( "expires", new Date( 1_800_000_000_000L ) );
    less.setProperty( "seal", SEAL.seal( record() ).getProperty( "seal" ).getString() );
    assertFalse( SEAL.holds( less ) );
  }

  @Test
  public void aRecordOfAnotherKindDoesNotHold() {
    DataNode token = SEAL.seal( record() );
    DataNode user = new DataNode( "federated-user" );
    user.setProperty( "id", "abc" );
    user.setProperty( "user", "alice" );
    user.setProperty( "expires", new Date( 1_800_000_000_000L ) );
    user.setProperty( "seal", token.getProperty( "seal" ).getString() );
    assertFalse( SEAL.holds( user ) );
  }

  @Test
  public void unsealedOrOtherKeysDoNotHold() {
    assertFalse( SEAL.holds( record() ) );
    DataNode node = record();
    node.setProperty( "seal", "" );
    assertFalse( SEAL.holds( node ) );
    RecordSeal other = new RecordSeal( () -> "another key of thirty-two bytes!".getBytes() );
    assertFalse( other.holds( SEAL.seal( record() ) ) );
  }

  @Test
  public void withoutAKeyNothingHoldsAndNothingIsSealed() {
    RecordSeal none = new RecordSeal( () -> {
      throw new java.io.IOException( "no key" );
    } );
    assertFalse( none.holds( SEAL.seal( record() ) ) );
    assertThrows( IllegalStateException.class, () -> none.seal( record() ) );
  }

  @Test
  public void theKeyFileIsMadeOnceForTheOwnerOnly() throws Exception {
    Path file = folder.getRoot().toPath().resolve( "record.key" );
    byte[] first = RecordSeal.keyFile( file ).key();
    assertEquals( 32, first.length );
    assertEquals( "rw-------", PosixFilePermissions.toString( Files.getPosixFilePermissions( file ) ) );
    assertArrayEquals( first, RecordSeal.keyFile( file ).key() );
    RecordSeal a = new RecordSeal( RecordSeal.keyFile( file ) );
    RecordSeal b = new RecordSeal( RecordSeal.keyFile( file ) );
    assertTrue( b.holds( a.seal( record() ) ) ); // another server with the copied file
  }

  @Test
  public void aKeyFileOthersMayReadIsRefused() throws Exception {
    Path file = folder.getRoot().toPath().resolve( "record.key" );
    RecordSeal.keyFile( file ).key();
    Files.setPosixFilePermissions( file, PosixFilePermissions.fromString( "rw-r--r--" ) );
    assertThrows( java.io.IOException.class, () -> RecordSeal.keyFile( file ).key() );
  }
}
