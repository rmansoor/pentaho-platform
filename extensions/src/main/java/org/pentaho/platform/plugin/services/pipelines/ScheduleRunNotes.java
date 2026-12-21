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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.usersettings.IUserSettingService;
import org.pentaho.platform.api.usersettings.pojo.IUserSetting;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/**
 * The note on a schedule whose pipeline run failed or was skipped (CWDI-326), for its owner. It goes where the Studio
 * plugins keep theirs (CWBA-446): the owner's user setting {@link #SETTING}, a JSON object from the schedule's lineage id
 * to the note. The console's Schedules page shows it in the reader's language, so a note holds only codes, the time and
 * the run's id: {@code {"kind": "run-failed", "reason": "EXPIRED", "at": "<time>", "run": "<id>"}}. Never a message or a
 * value from the pipeline.
 */
class ScheduleRunNotes {
  private static final Log logger = LogFactory.getLog( ScheduleRunNotes.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  static final String SETTING = "studio.schedule-notes";
  static final String FAILED = "run-failed";
  static final String SKIPPED = "run-skipped";
  /** Entries of deleted schedules stay behind, so the oldest go when there are more than this, as in the plugins. */
  static final int MAX_NOTES = 100;

  private final Supplier<IUserSettingService> settings;

  ScheduleRunNotes() {
    this( () -> PentahoSystem.get( IUserSettingService.class, PentahoSessionHolder.getSession() ) );
  }

  ScheduleRunNotes( Supplier<IUserSettingService> settings ) {
    this.settings = settings;
  }

  void failed( String lineage, String reason, String runId ) {
    ObjectNode note = JSON.createObjectNode().put( "kind", FAILED ).put( "reason", reason ).put( "at", Instant.now().toString() );
    if ( runId != null ) {
      note.put( "run", runId );
    }
    change( lineage, had -> note );
  }

  /** {@code earlier} is the run that hadn't ended. */
  void skipped( String lineage, String earlier ) {
    change( lineage, had -> JSON.createObjectNode().put( "kind", SKIPPED ).put( "at", Instant.now().toString() ).put( "run", earlier ) );
  }

  /**
   * Takes the note away. Two stay: one of another kind, which isn't about this, and "skipped" while the run that just
   * ended is the one it was skipped for; the next run that ends well takes that away.
   */
  void endedWell( String lineage, String runId ) {
    change( lineage, had -> {
      String kind = had == null ? "" : had.path( "kind" ).asText();
      boolean stays = !FAILED.equals( kind ) && !( SKIPPED.equals( kind ) && !runId.equals( had.path( "run" ).asText() ) );
      return stays ? had : null;
    } );
  }

  /** In the owner's session. Never fails: the run matters more than its note. */
  private void change( String lineage, java.util.function.UnaryOperator<JsonNode> change ) {
    if ( lineage == null || lineage.isBlank() ) {
      return;
    }
    try {
      IUserSettingService service = settings.get();
      if ( service == null ) {
        return;
      }
      // the lock the plugins' notes take, too
      synchronized ( IUserSettingService.class ) {
        ObjectNode notes = read( service );
        JsonNode had = notes.get( lineage );
        JsonNode now = change.apply( had );
        if ( now == had ) {
          return;
        }
        notes.remove( lineage );
        if ( now != null ) {
          notes.set( lineage, now );
          while ( notes.size() > MAX_NOTES ) {
            notes.remove( notes.fieldNames().next() );
          }
        }
        service.setUserSetting( SETTING, notes.toString() );
      }
    } catch ( Exception | LinkageError e ) {
      logger.warn( "Couldn't keep the note for the schedule's owner", e );
    }
  }

  /** From the whole list: asking for one setting answers with the default in a scheduled run's session. */
  private static ObjectNode read( IUserSettingService service ) {
    List<IUserSetting> all = service.getUserSettings();
    for ( IUserSetting s : all == null ? List.<IUserSetting>of() : all ) {
      if ( SETTING.equals( s.getSettingName() ) && s.getSettingValue() != null && !s.getSettingValue().isBlank() ) {
        try {
          if ( JSON.readTree( s.getSettingValue() ) instanceof ObjectNode notes ) {
            return notes;
          }
        } catch ( Exception e ) {
          logger.warn( "The notes on schedules can't be read; starting again" );
        }
      }
    }
    return JSON.createObjectNode();
  }
}
