/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importer;

import org.junit.Test;
import org.pentaho.di.core.exception.KettleMissingPluginsException;
import org.pentaho.di.core.plugins.JobEntryPluginType;
import org.pentaho.di.core.plugins.StepPluginType;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-991: a file using the removed MongoDB steps is refused with words that say so. */
public class RemovedKettlePluginsTest {

  private static KettleMissingPluginsException missing( String... ids ) {
    KettleMissingPluginsException e = new KettleMissingPluginsException( "missing" );
    for ( String id : ids ) {
      e.addMissingPluginDetails( StepPluginType.class, id );
    }
    return e;
  }

  @Test
  public void namesTheMongoDbStepsAndTheConnector() {
    Optional<String> text = RemovedKettlePlugins.explain( missing( "MongoDbOutput", "TableInput", "MongoDbInput" ) );
    assertTrue( text.isPresent() );
    assertTrue( text.get(), text.get().contains( "MongoDbInput, MongoDbOutput" ) );
    assertTrue( text.get(), text.get().contains( "MongoDB connector" ) );
    assertFalse( text.get(), text.get().contains( "TableInput" ) );
  }

  @Test
  public void findsTheFailureUnderOtherExceptions() {
    Exception wrapped = new RuntimeException( "converter", new IllegalStateException( missing( "MongoDbInput" ) ) );
    assertEquals( Optional.of( true ), RemovedKettlePlugins.explain( wrapped ).map( t -> t.contains( "MongoDbInput" ) ) );
  }

  @Test
  public void otherMissingPluginsKeepTheUsualMessage() {
    assertFalse( RemovedKettlePlugins.explain( missing( "SomeOtherStep" ) ).isPresent() );
    KettleMissingPluginsException entry = new KettleMissingPluginsException( "missing" );
    entry.addMissingPluginDetails( JobEntryPluginType.class, "SOME_ENTRY" );
    assertFalse( RemovedKettlePlugins.explain( entry ).isPresent() );
    assertFalse( RemovedKettlePlugins.explain( new RuntimeException( "no plugins involved" ) ).isPresent() );
    assertFalse( RemovedKettlePlugins.explain( null ).isPresent() );
  }
}
