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
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunState;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWDI-326: one's own runs, administrators all, everybody else none; every read of a log is audited. */
public class PipelineRunAccessTest {
  private final List<String> audit = new ArrayList<>();

  private PipelineRunAccess as( String user, boolean administrator ) {
    return new PipelineRunAccess( () -> user, () -> administrator, ( run, reader ) -> audit.add( reader + " read " + run.id() ) );
  }

  private static PipelineRun suzys( PipelineRunOrigin origin ) {
    return new PipelineRun( "r1", PipelineKind.JOB, "/public/a.kjb", "a", "suzy", origin, null, PipelineRunState.RUNNING, null, null, 0, null, null, null, null, null );
  }

  @Test
  public void thePersonWhoStartedItAndAdministratorsReadItAndEveryReadIsAudited() {
    for ( PipelineRunOrigin origin : PipelineRunOrigin.values() ) { // a schedule's run belongs to its owner
      audit.clear();
      assertTrue( as( "suzy", false ).openLog( suzys( origin ) ) );
      assertTrue( as( "suzy", false ).openLog( suzys( origin ) ) );
      assertTrue( as( "admin", true ).openLog( suzys( origin ) ) );
      assertEquals( List.of( "suzy read r1", "suzy read r1", "admin read r1" ), audit );
    }
  }

  @Test
  public void nobodyElseDoes() {
    for ( String user : new String[] { "pat", "Suzy", "", null } ) {
      assertFalse( as( user, false ).openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
      assertFalse( as( user, false ).mayUse( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    }
    for ( String nobody : new String[] { "", null } ) {
      assertFalse( "without a sign-in nobody is an administrator", as( nobody, true ).openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
      assertFalse( as( nobody, true ).isAdministrator() );
    }
    assertTrue( audit.isEmpty() );
  }

  @Test
  public void askingWhetherARunMayBeUsedIsntARead() {
    assertTrue( as( "suzy", false ).mayUse( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    assertTrue( as( "admin", true ).mayUse( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    assertTrue( audit.isEmpty() );
  }

  // --- with the server's real audit writer ---

  @org.junit.Rule
  public org.junit.rules.TemporaryFolder folder = new org.junit.rules.TemporaryFolder();

  private java.io.File auditing( org.pentaho.platform.api.engine.IAuditEntry writer ) throws Exception {
    if ( org.pentaho.platform.engine.core.system.PentahoSystem.getApplicationContext() == null ) {
      org.pentaho.platform.engine.core.system.PentahoSystem.setApplicationContext(
        new org.pentaho.platform.engine.core.system.StandaloneApplicationContext( folder.getRoot().getPath(), "" ) );
    }
    org.pentaho.platform.engine.core.system.PentahoSystem.clearObjectFactory();
    if ( writer != null ) {
      org.pentaho.platform.engine.core.system.PentahoSystem.registerReference( new org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference<>(
        org.pentaho.platform.api.engine.IAuditEntry.class, writer, new java.util.HashMap<>(), 0 ), org.pentaho.platform.api.engine.IAuditEntry.class );
    }
    return new java.io.File( folder.getRoot(), "system/logs/audit/PentahoAuditLog.log" );
  }

  private PipelineRunAccess suzyWithTheRealWriter() {
    return new PipelineRunAccess( () -> "suzy", () -> false, PipelineRunAccess::write );
  }

  @org.junit.After
  public void forgetTheServer() {
    org.pentaho.platform.engine.core.system.PentahoSystem.clearObjectFactory();
    org.pentaho.platform.engine.core.system.PentahoSystem.setApplicationContext( null );
  }

  @Test
  public void aReadIsWrittenToTheServersAuditFile() throws Exception {
    java.io.File log = auditing( null );
    org.pentaho.platform.engine.services.audit.AuditFileEntry writer = new org.pentaho.platform.engine.services.audit.AuditFileEntry();
    auditing( writer );
    assertTrue( suzyWithTheRealWriter().openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    String written = java.nio.file.Files.readString( log.toPath() );
    assertTrue( written, written.contains( "\tr1\tr1\t/public/a.kjb\tpipeline run log\tsuzy\texecution\tread\tsuzy\t" ) );
  }

  @Test
  public void whenTheRecordCantBeWrittenThereIsNoLog() throws Exception {
    java.io.File log = auditing( null );
    org.pentaho.platform.engine.services.audit.AuditFileEntry writer = new org.pentaho.platform.engine.services.audit.AuditFileEntry();
    auditing( writer );
    // the file can't be opened for writing: a folder stands where it should be
    java.nio.file.Files.createDirectories( log.toPath() );
    assertFalse( suzyWithTheRealWriter().openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
  }

  @Test
  public void withoutAnyAuditWriterThereIsNoLogButAChosenNullWriterIsRespected() throws Exception {
    auditing( null );
    assertFalse( suzyWithTheRealWriter().openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    auditing( new org.pentaho.platform.engine.core.audit.NullAuditEntry() );
    assertTrue( suzyWithTheRealWriter().openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
  }
}
