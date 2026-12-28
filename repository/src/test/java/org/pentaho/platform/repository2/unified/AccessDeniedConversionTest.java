/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.unified.exception.AccessDeniedExceptionConverter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;

import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-989: the repository refusing a caller is converted to an access-denied error, whichever subclass Spring
 * Security throws. Spring Security 6 throws AuthorizationDeniedException, a subclass of the AccessDeniedException the
 * converter is registered for; looked up by exact class name it was missed, and a non-admin creating a folder or file
 * where they may only read got a 500 instead of a 403.
 */
public class AccessDeniedConversionTest {
  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );
  private final IUnifiedRepository repository = new ExceptionLoggingDecorator( stored,
    Map.of( AccessDeniedException.class.getName(), new AccessDeniedExceptionConverter() ) );
  private final RepositoryFile folder = new RepositoryFile.Builder( "/public", "public" ).path( "/public" ).folder( true ).build();
  private final RepositoryFile created = new RepositoryFile.Builder( "new" ).folder( true ).build();

  @Before
  public void setUp() {
    ISecurityHelper security = mock( ISecurityHelper.class );
    try {
      when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
    SecurityHelper.setMockInstance( security );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    PentahoSystem.registerObject( policy );
    when( stored.getFileById( "/public" ) ).thenReturn( folder );
    when( stored.getFile( "/public" ) ).thenReturn( folder );
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
  }

  @Test
  public void aSubclassOfTheRegisteredExceptionIsConvertedToo() {
    when( stored.createFolder( any(), any(), any() ) ).thenThrow( new AuthorizationDeniedException( "Access Denied" ) );
    assertThrows( UnifiedRepositoryAccessDeniedException.class, () -> repository.createFolder( "/public", created, null ) );
  }

  @Test
  public void theRegisteredExceptionItselfIsStillConverted() {
    when( stored.createFolder( any(), any(), any() ) ).thenThrow( new AccessDeniedException( "Access Denied" ) );
    assertThrows( UnifiedRepositoryAccessDeniedException.class, () -> repository.createFolder( "/public", created, null ) );
  }

  @Test
  public void anUnrelatedErrorIsNotAnAccessDenial() {
    when( stored.createFolder( any(), any(), any() ) ).thenThrow( new IllegalStateException( "disk full" ) );
    UnifiedRepositoryException e = assertThrows( UnifiedRepositoryException.class, () -> repository.createFolder( "/public", created, null ) );
    assertFalse( e instanceof UnifiedRepositoryAccessDeniedException );
    assertEquals( IllegalStateException.class, e.getCause().getClass() );
  }

  /**
   * CWBA-1067: a user who may read a file but doesn't own it (no permission to manage its permissions) changes its
   * permissions. The repository refuses with its own access-denied error; the decorator passed it on wrapped as a
   * general error, and the REST call answered 500 instead of 403.
   */
  @Test
  public void aNonOwnerChangingPermissionsIsRefusedAsSuch() {
    IRepositoryFileDao files = mock( IRepositoryFileDao.class );
    IRepositoryFileAclDao acls = mock( IRepositoryFileAclDao.class );
    RepositoryFile report = new RepositoryFile.Builder( "r1", "report.prpt" ).path( "/public/report.prpt" ).build();
    when( files.getFileById( "r1", false ) ).thenReturn( report );
    when( acls.hasAccess( "/public/report.prpt", EnumSet.of( RepositoryFilePermission.ACL_MANAGEMENT ) ) ).thenReturn( false );
    IUnifiedRepository decorated = new ExceptionLoggingDecorator( new DefaultUnifiedRepository( files, acls ),
      Map.of( AccessDeniedException.class.getName(), new AccessDeniedExceptionConverter() ) );
    RepositoryFileAcl change = new RepositoryFileAcl.Builder( new RepositoryFileSid( "bob" ) ).id( "r1" ).build();

    UnifiedRepositoryException e = assertThrows( UnifiedRepositoryException.class, () -> decorated.updateAcl( change ) );

    assertEquals( UnifiedRepositoryAccessDeniedException.class, e.getClass() );
    verify( acls, never() ).updateAcl( eq( change ) );
  }

  @Test
  public void aRefusalFromTheRepositoryItselfIsPassedOnUnchanged() {
    UnifiedRepositoryAccessDeniedException refused = new UnifiedRepositoryAccessDeniedException( "Access denied" );
    when( stored.createFolder( any(), any(), any() ) ).thenThrow( refused );
    assertEquals( refused, assertThrows( UnifiedRepositoryAccessDeniedException.class,
      () -> repository.createFolder( "/public", created, null ) ) );
  }
}
