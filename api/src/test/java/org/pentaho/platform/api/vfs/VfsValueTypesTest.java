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

package org.pentaho.platform.api.vfs;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;

/** The value types of {@link IVfsConnectionService}: what they promise callers. */
class VfsValueTypesTest {

  @Test
  void aSummaryKeepsItsOwnCopyOfTheAccessAndCannotBeChanged() {
    Set<VfsAccess> given = EnumSet.of( VfsAccess.READ );
    VfsConnectionSummary s = new VfsConnectionSummary( "id-1", "sales", "s3", given );
    given.add( VfsAccess.WRITE );
    assertEquals( Set.of( VfsAccess.READ ), s.access() );
    assertThrows( UnsupportedOperationException.class, () -> s.access().add( VfsAccess.WRITE ) );
  }

  @Test
  void aListingKeepsItsOwnCopyOfTheEntries() {
    List<VfsEntryInfo> given = new ArrayList<>();
    given.add( new VfsEntryInfo( "a.csv", "a.csv", false, 3, null ) );
    VfsListing l = new VfsListing( given, null );
    given.clear();
    assertEquals( 1, l.entries().size() );
    assertThrows( UnsupportedOperationException.class, () -> l.entries().clear() );
  }

  @Test
  void theThreePermissionsAreSeparateValues() {
    assertEquals( 3, VfsAccess.values().length );
    assertEquals( Set.of( VfsAccess.READ, VfsAccess.WRITE, VfsAccess.SCHEDULED_OUTPUT ), EnumSet.allOf( VfsAccess.class ) );
  }

  @Test
  void anExceptionCarriesItsKindAndCause() {
    Throwable cause = new RuntimeException( "x" );
    VfsConnectionException e = new VfsConnectionException( VfsConnectionException.Kind.UNAVAILABLE, "down", cause );
    assertEquals( VfsConnectionException.Kind.UNAVAILABLE, e.getKind() );
    assertEquals( "down", e.getMessage() );
    assertSame( cause, e.getCause() );
  }
}
