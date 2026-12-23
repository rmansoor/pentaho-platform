/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.util.Collections;
import java.util.EnumSet;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class JcrAclNodeHelperTest {

  private static final EnumSet<RepositoryFilePermission> READ = EnumSet.of( RepositoryFilePermission.READ );
  private static final EnumSet<RepositoryFilePermission> WRITE = EnumSet.of( RepositoryFilePermission.WRITE );

  private final IUnifiedRepository repository = mock( IUnifiedRepository.class );
  private final RepositoryFile file = new RepositoryFile.Builder( "file", "file" ).path( "/etc/file" ).build();
  private final RepositoryFile node = new RepositoryFile.Builder( "node", "node" ).path( "/node" ).build();
  private final JcrAclNodeHelper helper = new JcrAclNodeHelper( repository );

  @Before
  public void setUp() throws Exception {
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );

    DataNode data = new DataNode( "acl node" );
    data.setProperty( "IS_ACL_NODE", true );
    when( repository.getReferrers( "file" ) ).thenReturn( Collections.singletonList( node ) );
    when( repository.getDataForRead( "node", NodeRepositoryFileData.class ) )
      .thenReturn( new NodeRepositoryFileData( data ) );
    when( repository.getFileById( "node" ) ).thenReturn( node );
    when( repository.hasAccess( eq( "/node" ), any() ) ).thenAnswer( call -> call.getArgument( 1 ).equals( READ ) );
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
  }

  @Test
  public void goesByThePermissionAskedFor() {
    assertTrue( helper.canAccess( file, READ ) );
    assertFalse( helper.canAccess( file, WRITE ) );
  }

  @Test
  public void aFileWithoutPermissionsOfItsOwnIsPublic() {
    when( repository.getReferrers( "file" ) ).thenReturn( Collections.emptyList() );
    assertTrue( helper.canAccess( file, WRITE ) );
  }

  @Test
  public void aRepositoryWithoutSuchPermissionsIsPublic() {
    when( repository.getReferrers( "file" ) ).thenThrow( new UnsupportedOperationException() );
    assertTrue( helper.canAccess( file, READ ) );
  }

  @Test
  public void closedWhenThePermissionsCannotBeFound() {
    when( repository.getReferrers( "file" ) ).thenThrow( new UnifiedRepositoryException( "broken" ) );
    assertFalse( helper.canAccess( file, READ ) );
    assertNull( helper.getAclFor( file ) );
  }

  @Test
  public void closedWhenThePermissionsCannotBeRead() {
    when( repository.hasAccess( eq( "/node" ), any() ) ).thenThrow( new UnifiedRepositoryException( "broken" ) );
    assertFalse( helper.canAccess( file, READ ) );
  }
}
