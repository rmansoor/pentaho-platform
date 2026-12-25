/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2021 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.repository2.unified.jcr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import javax.jcr.AccessDeniedException;
import javax.jcr.Node;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.UnsupportedRepositoryOperationException;
import javax.jcr.Workspace;
import javax.jcr.version.Version;
import javax.jcr.version.VersionHistory;
import javax.jcr.version.VersionManager;

import org.apache.commons.lang.mutable.MutableBoolean;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ExpectedException;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IRepositoryAccessVoterManager;
import org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;


/**
 * @author Tatsiana_Kasiankova
 */
@RunWith( MockitoJUnitRunner.class )
public class JcrRepositoryFileUtilsTest {
  /**
   *
   */
  private static final String VERSION_NAME_TEST = "Version Name Test";
  /**
   *
   */
  private static final String UNSUPPORTED_REPOSITORY_OPERATION_EXCEPTION_TEST_MESSAGE =
    "Unsupported Repository Operation Exception Test Message";
  /**
   *
   */
  private static final String REPOSITORY_EXCEPTION_TEST_MESSAGE = "Repository Exception Test Message";
  private PentahoJcrConstants pJcrConstMock = mock( PentahoJcrConstants.class );
  private Node nodeMock = mock( Node.class );
  private VersionManager vmanagerMock = mock( VersionManager.class );
  private Workspace workspaceMock = mock( Workspace.class );
  private Session sessionMock = mock( Session.class );
  private PentahoSystem pentahoSystemMock = mock( PentahoSystem.class );
  private IRepositoryVersionManager repositoryVersionManagerMockTrue = mock( IRepositoryVersionManager.class );
  private IRepositoryVersionManager repositoryVersionManagerMockFalse = mock( IRepositoryVersionManager.class );

  @Before
  public void setUp() throws UnsupportedRepositoryOperationException, RepositoryException {
    when( workspaceMock.getVersionManager() ).thenReturn( vmanagerMock );
    when( sessionMock.getWorkspace() ).thenReturn( workspaceMock );
    when( repositoryVersionManagerMockTrue.isVersioningEnabled( nullable( String.class ) ) ).thenReturn( true );
    when( repositoryVersionManagerMockFalse.isVersioningEnabled( nullable( String.class ) ) ).thenReturn( false );
  }

  /**
   * This test covers the change for avoiding NPE from Jackrabbit: see http://jira.pentaho.com/browse/BACKLOG-175
   *
   * @throws UnsupportedRepositoryOperationException
   * @throws RepositoryException
   */
  @Test
  public void testNoNPEThrows_WhenNPEGettingFromContentRepository() throws Exception {
    when( vmanagerMock.getBaseVersion( nullable( String.class ) ) ).thenThrow( new NullPointerException() );
    try {
      String versionId = JcrRepositoryFileUtils.getVersionId( sessionMock, pJcrConstMock, nodeMock );
      assertNull( versionId );
    } catch ( NullPointerException e ) {
      fail( "The exception shold not be thrown: " + e );
    }

  }

  @Rule
  public ExpectedException exception = ExpectedException.none();

  @Test
  public void testRepositoryExceptionThrows() throws Exception {
    when( vmanagerMock.getBaseVersion( nullable( String.class ) ) ).thenThrow(
      new RepositoryException( REPOSITORY_EXCEPTION_TEST_MESSAGE ) );
    exception.expect( RepositoryException.class );
    exception.expectMessage( REPOSITORY_EXCEPTION_TEST_MESSAGE );
    JcrRepositoryFileUtils.getVersionId( sessionMock, pJcrConstMock, nodeMock );
  }

  @Test
  public void testUnsupportedRepositoryOperationExceptionThrows() throws Exception {
    when( workspaceMock.getVersionManager() ).thenThrow(
      new UnsupportedRepositoryOperationException( UNSUPPORTED_REPOSITORY_OPERATION_EXCEPTION_TEST_MESSAGE ) );
    exception.expect( UnsupportedRepositoryOperationException.class );
    exception.expectMessage( UNSUPPORTED_REPOSITORY_OPERATION_EXCEPTION_TEST_MESSAGE );
    JcrRepositoryFileUtils.getVersionId( sessionMock, pJcrConstMock, nodeMock );
  }

  @Test
  public void testVersionIdIsNull_WhenJCRReturnsNull() throws Exception {
    when( vmanagerMock.getBaseVersion( nullable( String.class ) ) ).thenReturn( null );
    try {
      String versionId = JcrRepositoryFileUtils.getVersionId( sessionMock, pJcrConstMock, nodeMock );
      assertNull( versionId );
    } catch ( Exception e ) {
      fail( "No exception shold be here but it is: " + e );
    }
  }

  @Test
  public void testVersionId_Success() throws Exception {
    Version version = mock( Version.class );
    when( version.getName() ).thenReturn( VERSION_NAME_TEST );
    when( vmanagerMock.getBaseVersion( nullable( String.class ) ) ).thenReturn( version );
    try {
      String versionId = JcrRepositoryFileUtils.getVersionId( sessionMock, pJcrConstMock, nodeMock );
      assertTrue( VERSION_NAME_TEST.equals( versionId ) );
    } catch ( Exception e ) {
      fail( "No exception shold be here but it is: " + e );
    }
  }

  @Test
  public void testCheckinNearestVersionableNodeIfNecessary() throws Exception {
    String versionMessage = "Version message";
    String username = "admin";

    Date curDate = new Date();

    Node mockNode = mock( Node.class );
    Node parentNode = mock( Node.class );
    IPentahoSession pentahoSession = mock( IPentahoSession.class );
    when( pentahoSession.getName() ).thenReturn( username );

    JcrRepositoryFileUtils.setRepositoryVersionManager( repositoryVersionManagerMockTrue );

    javax.jcr.version.VersionManager versionManager = mock( javax.jcr.version.VersionManager.class );
    Calendar[] dated = new Calendar[ 1 ];
    when( versionManager.checkin( any() ) ).thenAnswer( invocation -> {
      dated[ 0 ] = JcrIntendedValues.versionCreated();
      return null;
    } );
    when( workspaceMock.getVersionManager() ).thenReturn( versionManager );

    PentahoJcrConstants pentahoJcrConstants = new PentahoJcrConstants( sessionMock );

    when( mockNode.isNodeType( pentahoJcrConstants.getPHO_MIX_VERSIONABLE() ) ).thenReturn( Boolean.TRUE );

    PentahoSessionHolder.setSession( pentahoSession );

    JcrRepositoryFileUtils
      .checkinNearestVersionableNodeIfNecessary( sessionMock, pentahoJcrConstants, mockNode, versionMessage, curDate,
        true );

    Calendar cal = Calendar.getInstance();
    if ( curDate != null ) {
      cal.setTime( curDate );
    } else {
      cal.setTime( new Date() );
    }

    // validate checkin was called
    verify( versionManager ).checkin( mockNode.getPath() );
    // the backend dates the version from JcrIntendedValues while the check-in runs (CWBA-122)
    assertEquals( cal, dated[ 0 ] );
  }

  @Test
  public void testCheckinNearestVersionableNodeIfNecessaryWithoutVersioning() throws Exception {
    String versionMessage = "Version message";
    String username = "admin";
    String mockNodeId = "12345";
    String versionName = "versionName";
    String versionableIdentifier = "versionableIdentifier";

    Date curDate = new Date();

    Calendar cal = Calendar.getInstance();
    if ( curDate != null ) {
      cal.setTime( curDate );
    } else {
      cal.setTime( new Date() );
    }

    // disable versioning
    JcrRepositoryFileUtils.setRepositoryVersionManager( repositoryVersionManagerMockFalse );

    Node mockNode = mock( Node.class );
    Node parentNode = mock( Node.class );
    Node versionNode = mock( Node.class );
    Version mockVersion = mock( Version.class );
    Version mockVersion2 = mock( Version.class );
    javax.jcr.version.VersionManager versionManager = mock( javax.jcr.version.VersionManager.class );
    Calendar[] dated = new Calendar[ 1 ];
    when( versionManager.checkin( any() ) ).thenAnswer( invocation -> {
      dated[ 0 ] = JcrIntendedValues.versionCreated();
      return null;
    } );
    VersionHistory mockVersionHistory = mock( VersionHistory.class );
    IPentahoSession pentahoSession = mock( IPentahoSession.class );

    when( pentahoSession.getName() ).thenReturn( username );
    when( sessionMock.getNodeByIdentifier( nullable( String.class ) ) ).thenReturn( mockNode );

    String[] mockVersionLabels = { "label1" };
    when( mockVersionHistory.getVersionLabels( mockVersion ) ).thenReturn( mockVersionLabels );
    when( mockVersionHistory.getVersionableIdentifier() ).thenReturn( versionableIdentifier );

    Version[] mockVersionsList = { mockVersion, mockVersion2 };
    Version[] mockVersionsList2 = { mockVersion };
    when( mockVersion.getSuccessors() ).thenReturn( mockVersionsList, mockVersionsList2, null );
    when( mockVersion.getNode( any() ) ).thenReturn( versionNode );
    when( mockVersion.getName() ).thenReturn( versionName );
    when( mockVersion.getCreated() ).thenReturn( cal );

    when( versionManager.getVersionHistory( mockNode.getPath() ) ).thenReturn( mockVersionHistory );
    when( workspaceMock.getVersionManager() ).thenReturn( versionManager );
    when( mockVersionHistory.getRootVersion() ).thenReturn( mockVersion );

    when( mockNode.getIdentifier() ).thenReturn( mockNodeId );

    PentahoJcrConstants pentahoJcrConstants = new PentahoJcrConstants( sessionMock );

    when( mockNode.isNodeType( pentahoJcrConstants.getPHO_MIX_VERSIONABLE() ) ).thenReturn( Boolean.TRUE );

    PentahoSessionHolder.setSession( pentahoSession );

    JcrRepositoryFileUtils
      .checkinNearestVersionableNodeIfNecessary( sessionMock, pentahoJcrConstants, mockNode, versionMessage, curDate,
        true );

    // verify checkin was called
    verify( versionManager ).checkin( mockNode.getPath() );
    // the backend dates the version from JcrIntendedValues while the check-in runs (CWBA-122)
    assertEquals( cal, dated[ 0 ] );

    // verify version is deleted
    verify( mockVersionHistory ).removeVersion( any() );
  }

  /**
   * When the voters need the ACL and the caller may not read it, the node is left out of the tree, without an error.
   */
  @Test
  public void testCheckNodeForTree() {
    IRepositoryAccessVoterManager voterManagerMock = mock( IRepositoryAccessVoterManager.class );
    when( voterManagerMock.isAclRequired( nullable( IPentahoSession.class ) ) ).thenReturn( true );

    List<RepositoryFileTree> children = runCheckNodeForTree( voterManagerMock, aclUtils ->
      aclUtils.when( () -> JcrRepositoryFileAclUtils.getAcl( sessionMock, pJcrConstMock, 1 ) )
        .thenThrow( new AccessDeniedException() ) );

    assertTrue( children.isEmpty() );
    verify( voterManagerMock, never() ).hasAccess( any(), any(), any(), any() );
  }

  /**
   * When no voter reads the ACL, the tree walk must not build it: it costs several repository calls per node.
   */
  @Test
  public void testCheckNodeForTreeSkipsAclWhenNotRequired() {
    IRepositoryAccessVoterManager voterManagerMock = mock( IRepositoryAccessVoterManager.class );
    when( voterManagerMock.isAclRequired( nullable( IPentahoSession.class ) ) ).thenReturn( false );
    when( voterManagerMock.hasAccess( any( RepositoryFile.class ), eq( RepositoryFilePermission.READ ), isNull(),
      nullable( IPentahoSession.class ) ) ).thenReturn( false );

    MockedStatic<JcrRepositoryFileAclUtils>[] aclUtilsSeen = new MockedStatic[ 1 ];
    List<RepositoryFileTree> children = runCheckNodeForTree( voterManagerMock, aclUtils -> aclUtilsSeen[ 0 ] = aclUtils,
      () -> aclUtilsSeen[ 0 ].verify( () -> JcrRepositoryFileAclUtils.getAcl( any(), any(), any() ), never() ) );

    assertTrue( children.isEmpty() );
    verify( voterManagerMock ).hasAccess( any( RepositoryFile.class ), eq( RepositoryFilePermission.READ ), isNull(),
      nullable( IPentahoSession.class ) );
  }

  private List<RepositoryFileTree> runCheckNodeForTree( IRepositoryAccessVoterManager voterManager,
      Consumer<MockedStatic<JcrRepositoryFileAclUtils>> aclUtilsSetup ) {
    return runCheckNodeForTree( voterManager, aclUtilsSetup, () -> { } );
  }

  private List<RepositoryFileTree> runCheckNodeForTree( IRepositoryAccessVoterManager voterManager,
      Consumer<MockedStatic<JcrRepositoryFileAclUtils>> aclUtilsSetup, Runnable aclUtilsCheck ) {
    List<RepositoryFileTree> children = new ArrayList<>();
    IPathConversionHelper pathConversionHelper = new DefaultPathConversionHelper();
    ILockHelper lockHelperMock = mock( ILockHelper.class );
    MutableBoolean foundFiltered = new MutableBoolean();
    RepositoryFile fileMock = mock( RepositoryFile.class );

    lenient().when( fileMock.getId() ).thenReturn( 1 );
    try ( MockedStatic<JcrRepositoryFileUtils> jcrRepositoryFileUtils = mockStatic( JcrRepositoryFileUtils.class ) ) {
      jcrRepositoryFileUtils.when( () -> JcrRepositoryFileUtils.checkNodeForTree( nodeMock, children, sessionMock,
        pJcrConstMock, pathConversionHelper, "childNodeFilter", lockHelperMock, 0, false,
        voterManager, RepositoryRequest.FILES_TYPE_FILTER.FOLDERS, foundFiltered,
        true, false, "/" ) ).thenCallRealMethod();
      jcrRepositoryFileUtils.when( () -> JcrRepositoryFileUtils.hasReadAccess( sessionMock, pJcrConstMock, fileMock,
        voterManager ) ).thenCallRealMethod();
      jcrRepositoryFileUtils.when( () -> JcrRepositoryFileUtils.nodeToFile( sessionMock, pJcrConstMock,
        pathConversionHelper, lockHelperMock, nodeMock ) ).thenReturn( fileMock );
      jcrRepositoryFileUtils.when( () -> JcrRepositoryFileUtils.isSupportedNodeType( pJcrConstMock, nodeMock ) )
        .thenReturn( true );

      try ( MockedStatic<JcrRepositoryFileAclUtils> jcrRepositoryFileAclUtils = mockStatic( JcrRepositoryFileAclUtils.class ) ) {
        aclUtilsSetup.accept( jcrRepositoryFileAclUtils );

        try {
          JcrRepositoryFileUtils.checkNodeForTree( nodeMock, children, sessionMock, pJcrConstMock, pathConversionHelper,
            "childNodeFilter", lockHelperMock, 0, false, voterManager,
            RepositoryRequest.FILES_TYPE_FILTER.FOLDERS, foundFiltered, true, false, "/" );
        } catch ( Exception e ) {
          fail( e.toString() );
        }
        aclUtilsCheck.run();
      }
    }
    return children;
  }
}
