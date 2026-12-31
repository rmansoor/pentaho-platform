/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.webservices;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import com.crosswalkdata.platform.util.AuditTrail;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.unified.DataSourceFiles;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-1020: deletes, restores and sharing changes through the repository web service reach the audit trail. */
public class RepositoryAuditTest {

  private MockedStatic<PentahoSystem> system;
  private IAuditLog log;
  private IUnifiedRepository repo;
  private DefaultUnifiedRepositoryWebService service;

  @Before
  public void setUp() {
    log = mock( IAuditLog.class );
    system = mockStatic( PentahoSystem.class );
    system.when( () -> PentahoSystem.get( IAuditLog.class ) ).thenReturn( log );
    // CWBA-1285: the web service records through the platform's audit trail
    system.when( PentahoSystem::auditTrail ).thenReturn( new com.crosswalkdata.platform.util.AuditTrail.Provider() );
    repo = mock( IUnifiedRepository.class );
    when( repo.getFileById( "f1" ) ).thenReturn(
      new RepositoryFile.Builder( "f1", "Sales.prpt" ).path( "/public/Sales.prpt" ).build() );
    DataSourceFiles checks = mock( DataSourceFiles.class );
    service = new DefaultUnifiedRepositoryWebService( repo ) {
      @Override
      protected DataSourceFiles dataSourceFiles() {
        return checks;
      }

      @Override
      protected com.crosswalkdata.platform.repository.PluginFileTypes pluginTypes() {
        // CWBA-1155: a server's plugin access, guarding nothing (PentahoSystem is mocked here)
        return new com.crosswalkdata.platform.repository.PluginFileTypes( repo,
          (com.crosswalkdata.platform.api.permissions.IPluginAccess) ( u, f ) -> java.util.Optional.empty(), () -> false );
      }
    };
  }

  @After
  public void tearDown() {
    system.close();
  }

  private List<AuditEvent> recorded( int times ) {
    ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass( AuditEvent.class );
    verify( log, times( times ) ).record( events.capture() );
    return events.getAllValues();
  }

  @Test
  public void deletesAndRestoresNameTheFile() {
    service.deleteFile( "f1", null );
    service.deleteFileWithPermanentFlag( "f1", true, null );
    service.undeleteFile( "f1", null );
    List<AuditEvent> events = recorded( 3 );
    for ( AuditEvent e : events ) {
      assertEquals( AuditEvent.DELETE, e.getType() );
      assertEquals( "/public/Sales.prpt", e.getTarget() );
    }
    assertEquals( "moved to the trash", events.get( 0 ).getDetail() );
    assertEquals( "deleted for good", events.get( 1 ).getDetail() );
    assertEquals( "restored from the trash", events.get( 2 ).getDetail() );
  }

  @Test
  public void aSharingChangeSaysWhatChanged() {
    RepositoryFileSid owner = new RepositoryFileSid( "pat" );
    RepositoryFileAcl before = new RepositoryFileAcl.Builder( owner ).id( "f1" ).entriesInheriting( true ).build();
    RepositoryFileAcl after = new RepositoryFileAcl.Builder( owner ).id( "f1" ).entriesInheriting( false )
      .ace( new RepositoryFileSid( "Sales", RepositoryFileSid.Type.ROLE ), RepositoryFilePermission.READ ).build();
    when( repo.getAcl( "f1" ) ).thenReturn( before );
    when( repo.updateAcl( any() ) ).thenReturn( after );
    service.updateAcl( new RepositoryFileAclAdapter().marshal( after ) );
    AuditEvent event = recorded( 1 ).get( 0 );
    assertEquals( AuditEvent.PERMISSION, event.getType() );
    assertEquals( "/public/Sales.prpt", event.getTarget() );
    assertEquals( "no longer inherits from its folder; added Sales (read)", event.getDetail() );
  }

  @Test
  public void nothingIsRecordedWhileALargerActionIsBeingRecorded() {
    AuditTrail.quietly( () -> {
      service.deleteFileWithPermanentFlag( "f1", true, null );
      return null;
    } );
    verify( log, never() ).record( any() );
  }
}
