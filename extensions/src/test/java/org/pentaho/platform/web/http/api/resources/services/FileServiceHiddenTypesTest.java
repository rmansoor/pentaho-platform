/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources.services;

import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileTreeDto;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-1130: browse and search leave out the files of a type a plugin guards and the user may not see. */
public class FileServiceHiddenTypesTest {

  private static RepositoryFileTreeDto node( String name, boolean folder, RepositoryFileTreeDto... children ) {
    RepositoryFileDto f = new RepositoryFileDto();
    f.setName( name );
    f.setFolder( folder );
    RepositoryFileTreeDto t = new RepositoryFileTreeDto();
    t.setFile( f );
    t.setChildren( new ArrayList<>( List.of( children ) ) );
    return t;
  }

  private static List<String> names( RepositoryFileTreeDto t ) {
    List<String> out = new ArrayList<>();
    for ( RepositoryFileTreeDto c : t.getChildren() ) {
      out.add( c.getFile().getName() );
    }
    return out;
  }

  @Test
  public void hiddenTypesLeaveTheTreeAtEveryDepth() {
    RepositoryFileTreeDto sub = node( "etl.ktr", true, node( "load.KTR", false ), node( "notes.txt", false ) );
    RepositoryFileTreeDto root = node( "public", true, node( "a.ktr", false ), node( "b.prpt", false ), sub );
    FileService.leaveOutHidden( root, Set.of( "ktr" ) );
    assertEquals( "a folder named like a file stays", List.of( "b.prpt", "etl.ktr" ), names( root ) );
    assertEquals( List.of( "notes.txt" ), names( sub ) );
  }

  @Test
  public void nothingHiddenChangesNothing() {
    RepositoryFileTreeDto root = node( "public", true, node( "a.ktr", false ) );
    FileService.leaveOutHidden( root, Set.of() );
    assertEquals( List.of( "a.ktr" ), names( root ) );
    FileService.leaveOutHidden( null, Set.of( "ktr" ) );
  }

  @Test
  public void byTheTypeOfTheName() {
    assertTrue( FileService.isHidden( "Load.KTR", Set.of( "ktr" ) ) );
    assertFalse( FileService.isHidden( "ktr", Set.of( "ktr" ) ) );
    assertFalse( FileService.isHidden( "load.ktr.bak", Set.of( "ktr" ) ) );
    assertFalse( FileService.isHidden( "load.ktr", Set.of() ) );
  }
}
