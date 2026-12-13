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

package org.pentaho.platform.repository2.unified.jcr;

import org.junit.Test;

import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;
import javax.jcr.version.VersionIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWDI-210: a branched history is listed by predecessors first, dates only between versions that could come next. */
public class VersionOrderTest {

  private final Version root = mock( Version.class );

  private Version version( String name, long created, Version... predecessors ) throws Exception {
    Version v = mock( Version.class );
    when( v.getName() ).thenReturn( name );
    Calendar c = Calendar.getInstance();
    c.setTimeInMillis( created );
    when( v.getCreated() ).thenReturn( c );
    when( v.getPredecessors() ).thenReturn( predecessors );
    when( v.isSame( any() ) ).thenAnswer( i -> i.getArgument( 0 ) == v );
    return v;
  }

  private List<String> order( Version... versions ) throws Exception {
    when( root.isSame( any() ) ).thenAnswer( i -> i.getArgument( 0 ) == root );
    VersionHistory history = mock( VersionHistory.class );
    when( history.getRootVersion() ).thenReturn( root );
    List<Version> all = new ArrayList<>( Arrays.asList( versions ) );
    all.add( 0, root );
    Iterator<Version> it = all.iterator();
    VersionIterator vi = mock( VersionIterator.class );
    when( vi.hasNext() ).thenAnswer( i -> it.hasNext() );
    when( vi.nextVersion() ).thenAnswer( i -> it.next() );
    when( history.getAllVersions() ).thenReturn( vi );
    List<String> names = new ArrayList<>();
    for ( Version v : JcrRepositoryFileUtils.inOrderMade( history ) ) {
      names.add( v.getName() );
    }
    return names;
  }

  /** As on :8090 before the fix: 1.1-1.3 dated with the file's creation, earlier than 1.0; then a restore of 1.0. */
  @Test
  public void predecessorsComeFirstWhateverTheDates() throws Exception {
    Version v10 = version( "1.0", 2_000, root );
    Version v11 = version( "1.1", 1_000, v10 );
    Version v12 = version( "1.2", 1_000, v11 );
    Version v13 = version( "1.3", 1_000, v12 );
    Version restored = version( "1.0.0", 9_000, v10 );
    assertEquals( Arrays.asList( "1.0", "1.1", "1.2", "1.3", "1.0.0" ), order( restored, v13, v11, v10, v12 ) );
  }

  @Test
  public void branchesInterleaveByDate() throws Exception {
    Version v10 = version( "1.0", 1_000, root );
    Version v11 = version( "1.1", 2_000, v10 );
    Version v100 = version( "1.0.0", 3_000, v10 );
    Version v12 = version( "1.2", 4_000, v11 );
    assertEquals( Arrays.asList( "1.0", "1.1", "1.0.0", "1.2" ), order( v12, v100, v11, v10 ) );
  }
}
