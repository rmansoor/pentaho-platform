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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;
import org.pentaho.helix.grants.GrantScope;

/** The vfsc:// connections a run's pipelines use, for its VFS grant (CWBA-741). */
public class GrantScansVfscTest {

  private static final String TRANS = "<transformation>"
    + "<step><name>in</name><type>TextFileInput</type><file><name>vfsc://Sales/in/orders.csv</name></file></step>"
    + "<step><name>lookup</name><type>CsvInput</type><filename>vfsc://Ref/zones.csv</filename></step>"
    + "<step><name>out</name><type>TextFileOutput</type><file><name>vfsc://Sales/out/copy</name></file></step>"
    + "<step><name>dyn</name><type>TextFileOutput</type><file><name>vfsc://${CONN}/x</name></file></step>"
    + "</transformation>";

  @Test
  public void readingStepsAreCoveredForReadingAndTheRestForWriting() {
    GrantScope s = GrantScans.scan( List.of( TRANS ) );
    assertTrue( s.covers( GrantScope.Kind.VFS, "Sales", GrantScope.Access.WRITE ) );
    assertTrue( s.covers( GrantScope.Kind.VFS, "Ref", GrantScope.Access.READ ) );
    assertFalse( s.covers( GrantScope.Kind.VFS, "Ref", GrantScope.Access.WRITE ) );
    assertFalse( s.covers( GrantScope.Kind.VFS, "Other", GrantScope.Access.READ ) );
    assertEquals( List.of( "a vfsc:// connection is named by a variable" ), s.asks() );
  }

  @Test
  public void jobEntriesWrite() {
    GrantScope s = GrantScans.scan( List.of(
      "<job><entries><entry><name>del</name><type>DELETE_FILE</type><filename>vfsc://Ref/old.csv</filename></entry>"
        + "</entries></job>" ) );
    assertTrue( s.covers( GrantScope.Kind.VFS, "Ref", GrantScope.Access.WRITE ) );
  }

  @Test
  public void onlyTheVfsFamilyTakesThem() {
    GrantScope s = GrantScans.scan( List.of( TRANS ) );
    assertTrue( RunGrants.Family.VFS.usedBy( s ) );
    assertFalse( RunGrants.Family.CONNECTORS.usedBy( s ) );
  }
}
