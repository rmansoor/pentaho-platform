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

package org.pentaho.platform.plugin.services.grants;

import static org.junit.Assert.assertEquals;

import java.util.List;

import org.junit.Test;
import org.pentaho.helix.grants.GrantScope;
import org.pentaho.helix.grants.GrantScope.Access;
import org.pentaho.helix.grants.GrantScope.Kind;

/** CWBA-800: the audit's "run grant used" line names the access the use gives. */
public class RunGrantsUsedAccessTest {

  private static final GrantScope SCOPE = GrantScope.of( List.of(
    new GrantScope.Entry( Kind.JDBC, "sales", Access.READ ),
    new GrantScope.Entry( Kind.JDBC, "warehouse", Access.WRITE ),
    new GrantScope.Entry( Kind.NATIVE, "lake", Access.WRITE ) ), List.of() );

  @Test
  public void aJdbcConnectionTheRunWritesToIsRecordedAsAWrite() {
    // the worker asks for its details as a read; they carry the credentials it writes with
    assertEquals( Access.WRITE, RunGrants.usedAccess( SCOPE, Kind.JDBC, "warehouse", Access.READ ) );
  }

  @Test
  public void aJdbcConnectionTheRunOnlyReadsStaysARead() {
    assertEquals( Access.READ, RunGrants.usedAccess( SCOPE, Kind.JDBC, "sales", Access.READ ) );
  }

  @Test
  public void otherKindsKeepTheAccessTheCallAskedFor() {
    // native and VFS calls say what they do: a read of a writable connection is a read
    assertEquals( Access.READ, RunGrants.usedAccess( SCOPE, Kind.NATIVE, "lake", Access.READ ) );
    assertEquals( Access.WRITE, RunGrants.usedAccess( SCOPE, Kind.NATIVE, "lake", Access.WRITE ) );
  }
}
