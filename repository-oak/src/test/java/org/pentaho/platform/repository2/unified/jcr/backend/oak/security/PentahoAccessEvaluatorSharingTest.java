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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;

/**
 * Nodes that take their entries from the same ancestor ACL, with the same owner, share one entry list (CWBA-125: a
 * tree walk built it once per file). The shared list must still be what each node would get on its own.
 */
public class PentahoAccessEvaluatorSharingTest {

  private static final Set<String> READ = Collections.singleton( "jcr:read" );

  private static final Set<String> ALL =
    new LinkedHashSet<>( Arrays.asList( "jcr:read", "jcr:write", "jcr:removeChildNodes", "jcr:removeNode" ) );

  private final Map<String, PentahoAcl> acls = new HashMap<>();

  private PentahoAccessEvaluator evaluator;

  @Before
  public void setUp() {
    acls.put( "/", new PentahoAcl( null, false, Collections.emptyList() ) );
    // a folder that does not inherit: its entries apply to the files below it
    acls.put( "/f", new PentahoAcl( "admin", false, List.of(
      new PentahoAce( "Authenticated", true, READ ),
      new PentahoAce( "Editors", true, Collections.singleton( "jcr:removeChildNodes" ) ) ) ) );
    acls.put( "/f/a", inheriting( "suzy" ) );
    acls.put( "/f/b", inheriting( "suzy" ) );
    acls.put( "/f/c", inheriting( "tiffany" ) );
    acls.put( "/f/d", new PentahoAcl( "suzy", false, List.of( new PentahoAce( "pat", true, READ ) ) ) );
    evaluator = new PentahoAccessEvaluator( acls::get, names -> names.contains( "jcr:all" ) ? ALL : names,
      owner -> true, owner -> owner, PentahoAccessEvaluator.MagicAceSource.NONE );
  }

  private static PentahoAcl inheriting( String owner ) {
    return new PentahoAcl( owner, true, Collections.emptyList() );
  }

  @Test
  public void filesWithTheSameOwnerShareTheirEntries() {
    assertSame( evaluator.entries( "/f/a" ), evaluator.entries( "/f/b" ) );
  }

  @Test
  public void anotherOwnerGetsItsOwnEntries() {
    List<PentahoAce> suzy = evaluator.entries( "/f/a" );
    List<PentahoAce> tiffany = evaluator.entries( "/f/c" );
    assertNotSame( suzy, tiffany );
    assertTrue( evaluator.privileges( "/f/a", "suzy", Collections.emptySet() ).contains( "jcr:write" ) );
    assertFalse( evaluator.privileges( "/f/a", "tiffany", Collections.emptySet() ).contains( "jcr:write" ) );
    assertTrue( evaluator.privileges( "/f/c", "tiffany", Collections.emptySet() ).contains( "jcr:write" ) );
    assertFalse( evaluator.privileges( "/f/c", "suzy", Collections.emptySet() ).contains( "jcr:write" ) );
  }

  @Test
  public void sharedEntriesAreWhatEachFileGetsOnItsOwn() {
    evaluator.entries( "/f/a" );
    List<PentahoAce> shared = evaluator.entries( "/f/b" );
    PentahoAccessEvaluator fresh = new PentahoAccessEvaluator( acls::get,
      names -> names.contains( "jcr:all" ) ? ALL : names, owner -> true, owner -> owner,
      PentahoAccessEvaluator.MagicAceSource.NONE );
    assertEquals( describe( fresh.entries( "/f/b" ) ), describe( shared ) );
    // inherited write on the folder lets the node be removed
    assertTrue( evaluator.privileges( "/f/b", "x", Collections.singleton( "Editors" ) ).contains( "jcr:removeNode" ) );
  }

  @Test
  public void aFileThatDoesNotInheritIsNotShared() {
    List<PentahoAce> own = evaluator.entries( "/f/d" );
    assertNotSame( evaluator.entries( "/f/a" ), own );
    assertTrue( evaluator.privileges( "/f/d", "pat", Collections.emptySet() ).contains( "jcr:read" ) );
    assertFalse( evaluator.privileges( "/f/a", "pat", Collections.emptySet() ).contains( "jcr:read" ) );
    // its own entries are local (the owner may remove it); a shared list never is
    assertTrue( evaluator.localPrivilegesOfNonInheritingNode( "/f/d", "suzy", Collections.emptySet() )
      .contains( "jcr:removeNode" ) );
    assertTrue( evaluator.localPrivilegesOfNonInheritingNode( "/f/a", "suzy", Collections.emptySet() ).isEmpty() );
  }

  private static String describe( List<PentahoAce> aces ) {
    StringBuilder b = new StringBuilder();
    for ( PentahoAce a : aces ) {
      b.append( a.getPrincipal() ).append( a.isAllow() ? '+' : '-' ).append( a.getPrivileges() ).append( ';' );
    }
    return b.toString();
  }
}
