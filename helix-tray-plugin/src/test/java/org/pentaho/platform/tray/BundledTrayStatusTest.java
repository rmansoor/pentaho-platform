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

package org.pentaho.platform.tray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CWDI-330: the Tray page says why the Tray that comes with the server doesn't run. */
public class BundledTrayStatusTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private String why( String text ) throws Exception {
    Path f = tmp.getRoot().toPath().resolve( "status.properties" );
    Files.writeString( f, text );
    return BundledTrayStatus.why( f );
  }

  @Test
  public void aReasonIsShown() throws Exception {
    String why = why( "state=not_running\nreason=port 8099 on 127.0.0.1 is taken by another program\n" );
    assertEquals( " The Tray that comes with this server doesn't run: port 8099 on 127.0.0.1 is taken by another program.",
      why );
  }

  @Test
  public void runningExternalOrMissingSaysNothing() throws Exception {
    assertEquals( "", why( "state=running\n" ) );
    assertEquals( "", why( "state=external\nreason=x\n" ) );
    assertEquals( "", BundledTrayStatus.why( tmp.getRoot().toPath().resolve( "none" ) ) );
    assertEquals( "", BundledTrayStatus.why( null ) );
  }

  @Test
  public void otherStatesAreNamed() throws Exception {
    assertTrue( why( "state=off\n" ).contains( "switched off" ) );
    assertTrue( why( "state=starting\n" ).contains( "is starting" ) );
    assertTrue( why( "state=stopped\n" ).contains( "is stopped" ) );
    assertEquals( " The Tray that comes with this server doesn't run: a b.", why( "state=not_running\nreason=a\\u0007b\n" ) );
  }
}
