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
package org.pentaho.platform.repository2.unified;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** CWBA-832: only a draft's exact path counts as one. */
public class StudioDraftsTest {

  private static final String ID = "0f8fad5b-d9cb-469f-a165-70867728950e";

  @Test
  public void aDraftsExactPathIsADraft() {
    assertTrue( StudioDrafts.isStudioDraft( "/home/suzy/.drafts/" + ID + ".prpt" ) );
    // the repository's own spellings of the same file
    assertTrue( StudioDrafts.isStudioDraft( ":home:suzy:.drafts:" + ID + ".prpt" ) );
    assertTrue( StudioDrafts.isStudioDraft( "//home/suzy/./.drafts/" + ID + ".prpt" ) );
    assertTrue( StudioDrafts.isStudioDraft( "/home/suzy/Reports/../.drafts/" + ID + ".prpt" ) );
    assertTrue( StudioDrafts.isStudioDraft( "/home/suzy/.drafts/" + ID + ".prpt/" ) );
  }

  @Test
  public void nearMissesAreNotDrafts() {
    for ( String path : new String[] {
      null, "", "/", "/home/suzy/.drafts", "/home/suzy/.drafts/",
      "/home/suzy/Reports/Sales.prpt",
      "/home/suzy/.drafts/" + ID.toUpperCase() + ".prpt",
      "/home/suzy/.drafts/" + ID + ".PRPT",
      "/home/suzy/.drafts/" + ID + ".prpt.bak",
      "/home/suzy/.drafts/" + ID,
      "/home/suzy/.drafts/Sales.prpt",
      "/home/suzy/.drafts/sub/" + ID + ".prpt",
      "/home/suzy/.Drafts/" + ID + ".prpt",
      "/home/suzy/drafts/" + ID + ".prpt",
      "/public/.drafts/" + ID + ".prpt",
      "/home/.drafts/" + ID + ".prpt",
      "/public/home/suzy/.drafts/" + ID + ".prpt",
      "/home/suzy/.drafts/../Reports/" + ID + ".prpt",
    } ) {
      assertFalse( path, StudioDrafts.isStudioDraft( path ) );
    }
  }

  @Test
  public void refusingADraftSaysWhy() {
    DataSourceFileRefusedException e = assertThrows( DataSourceFileRefusedException.class,
      () -> StudioDrafts.refuseDraft( "/home/suzy/.drafts/" + ID + ".prpt" ) );
    assertEquals( StudioDrafts.REFUSED, e.getMessage() );
    StudioDrafts.refuseDraft( "/home/suzy/Reports/Sales.prpt" );
  }
}
