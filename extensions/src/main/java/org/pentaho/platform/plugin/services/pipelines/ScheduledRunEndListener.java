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

import org.pentaho.platform.api.pipelines.IPipelineRunEndListener;
import org.pentaho.platform.api.pipelines.PipelineRun;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Records how a scheduled pipeline run ended (CWDI-326). The run service may call it again for the same run; the ids of
 * the last {@link #REMEMBERED} runs are kept, so each is recorded once. Only a server that stops between the record and
 * the service's own note of the call can leave a second record, with the same run id.
 */
public class ScheduledRunEndListener implements IPipelineRunEndListener {
  /** Stored with every run: never change it. */
  static final String ID = "scheduled-pipeline-run";
  static final String SCHEDULE = "schedule";
  static final String LINEAGE = "lineage";
  static final String RECIPIENTS = "recipients";
  static final int REMEMBERED = 1000;

  private final ScheduledRunRecords records;
  private final Set<String> recorded = Collections.newSetFromMap( new LinkedHashMap<>() {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, Boolean> eldest ) {
      return size() > REMEMBERED;
    }
  } );

  public ScheduledRunEndListener() {
    this( new ScheduledRunRecords() );
  }

  ScheduledRunEndListener( ScheduledRunRecords records ) {
    this.records = records;
  }

  /** At start-up: deletes kept recipients that are too old. */
  public void start() {
    records.recipients().deleteOld();
  }

  @Override
  public String id() {
    return ID;
  }

  @Override
  public void runEnded( PipelineRun run, Map<String, String> context ) {
    synchronized ( recorded ) {
      if ( !recorded.add( run.id() ) ) {
        return;
      }
    }
    try {
      PipelineActionInvoker.asUser( run.user(), () -> {
        records.ended( run, context );
        return null;
      } );
    } catch ( Exception e ) {
      // not recorded: the service calls again
      synchronized ( recorded ) {
        recorded.remove( run.id() );
      }
      throw new IllegalStateException( "The end of run " + run.id() + " couldn't be recorded", e );
    }
  }
}
