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

/** CWBA-991, CWBA-1150: a file using removed steps (MongoDB, RSS, HL7) is refused with words that say so. */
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

  @Test
  public void namesTheRssAndHl7StepsAndJobEntries() {
    KettleMissingPluginsException e = missing( "RssOutput", "TableInput", "HL7Input", "RssInput" );
    e.addMissingPluginDetails( JobEntryPluginType.class, "HL7MLLPInput" );
    e.addMissingPluginDetails( JobEntryPluginType.class, "HL7MLLPAcknowledge" );
    Optional<String> text = RemovedKettlePlugins.explain( e );
    assertTrue( text.isPresent() );
    assertTrue( text.get(), text.get().contains( "HL7Input, HL7MLLPAcknowledge, HL7MLLPInput, RssInput, RssOutput" ) );
    assertTrue( text.get(), text.get().contains( "RSS and HL7 steps were removed" ) );
    assertFalse( text.get(), text.get().contains( "TableInput" ) );
    assertFalse( "no MongoDB words for a file without MongoDB steps", text.get().contains( "MongoDB" ) );
  }

  @Test
  public void aFileWithMongoDbAndRssStepsGetsBothExplanations() {
    Optional<String> text = RemovedKettlePlugins.explain( missing( "MongoDbInput", "RssInput" ) );
    assertTrue( text.isPresent() );
    assertTrue( text.get(), text.get().contains( "MongoDB connector" ) );
    assertTrue( text.get(), text.get().contains( "RSS and HL7 steps were removed" ) );
  }

  /** As the repository's converters (PUR plugin) throw it: the message only, no details. */
  private static KettleMissingPluginsException asTheConverterThrowsIt( String... lines ) {
    return new KettleMissingPluginsException( "\nThis file has missing plugins and will not run successfully.\n"
      + "The missing step(s) are:\n\n" + String.join( "\n", lines ) + "\n\nConsider replacing the missing steps.\n" );
  }

  @Test
  public void readsTheIdsFromTheConvertersMessageWhenThereAreNoDetails() {
    Optional<String> text = RemovedKettlePlugins.explain( new RuntimeException( "converter",
      asTheConverterThrowsIt( "- feed in - RssInput", "- read - TableInput", "- a step - with - dashes - HL7Input" ) ) );
    assertTrue( text.isPresent() );
    assertTrue( text.get(), text.get().contains( "HL7Input, RssInput" ) );
    assertFalse( text.get(), text.get().contains( "TableInput" ) );
    assertTrue( text.get(), text.get().contains( "RSS and HL7 steps were removed" ) );
  }

  @Test
  public void theMongoDbMessageWorksFromTheConvertersMessageToo() {
    Optional<String> text = RemovedKettlePlugins.explain( asTheConverterThrowsIt( "- mongo in - MongoDbInput" ) );
    assertTrue( text.isPresent() );
    assertTrue( text.get(), text.get().contains( "MongoDB connector" ) );
  }

  @Test
  public void otherLinesOfTheMessageAreNotTakenForIds() {
    assertFalse( RemovedKettlePlugins.explain( asTheConverterThrowsIt( "- read - TableInput" ) ).isPresent() );
    assertEquals( java.util.Set.of(), RemovedKettlePlugins.pluginIds( new KettleMissingPluginsException( "no list here - at all" ) ) );
  }
}
