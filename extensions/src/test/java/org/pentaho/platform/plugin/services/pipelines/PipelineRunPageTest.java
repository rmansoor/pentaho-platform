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

package org.pentaho.platform.plugin.services.pipelines;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWDI-326: a link that ran a file by being opened leads to the page that asks first. */
public class PipelineRunPageTest {

  @Test
  public void bothAddressesThatRunAFileAreKnown() {
    for ( String generator : new String[] { "viewer", "generatedContent", "VIEWER" } ) {
      assertTrue( PipelineRunPage.runs( "Load.ktr", generator ) );
      assertTrue( PipelineRunPage.runs( "Load.KJB", generator ) );
      assertFalse( PipelineRunPage.runs( "Sales.prpt", generator ) );
    }
    for ( String other : new String[] { "edit", "parameter", "parameterUi", "content", null } ) {
      assertFalse( PipelineRunPage.runs( "Load.ktr", other ) );
    }
  }

  @Test
  public void thePageGetsTheFileAndTheLinksParameters() {
    Map<String, String[]> parameters = new LinkedHashMap<>();
    parameters.put( "YEAR", new String[] { "2025", "2026" } );
    parameters.put( "A&B", new String[] { "x=1 \"y\"" } );
    assertEquals( "/pentaho/console/view?path=%2Fpublic%2FMy%20loads%2FLoad.ktr&values=%7B%22YEAR%22%3A%5B%222026%22%5D%2C%22A%26B%22%3A%5B%22x%3D1%20%5C%22y%5C%22%22%5D%7D",
      PipelineRunPage.of( "/pentaho", "/public/My loads/Load.ktr", parameters ).toString() );
    assertEquals( "/console/view?path=%2Fa.kjb", PipelineRunPage.of( null, "/a.kjb", Map.of() ).toString() );
  }

  @Test
  public void signInDataDoesntGoIntoTheNewAddress() {
    String address = PipelineRunPage.of( "/pentaho", "/a.ktr", Map.of( "userid", new String[] { "suzy" }, "PASSWORD", new String[] { "secret" }, "ts", new String[] { "1" } ) ).toString();
    assertEquals( "/pentaho/console/view?path=%2Fa.ktr", address );
  }

  @Test
  public void aFileNameCantLeadToAnotherSite() {
    assertTrue( PipelineRunPage.of( "/pentaho", "//evil.example/x.ktr", Map.of() ).toString().startsWith( "/pentaho/console/view?path=%2F%2Fevil" ) );
  }
}
