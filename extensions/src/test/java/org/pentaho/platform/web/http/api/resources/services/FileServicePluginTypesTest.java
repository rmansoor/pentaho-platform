/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources.services;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import com.crosswalkdata.platform.repository.PluginFileTypes;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

import java.util.Optional;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** CWBA-1155: a copy through the REST API is a new file of the same type, so it needs the type's edit permission. */
public class FileServicePluginTypesTest {

  /** ktr guarded; this user may view it but not edit it. */
  private static final IPluginAccess VIEW_ONLY = new IPluginAccess() {
    @Override
    public Optional<Missing> missingToRun( String userName, String filePath ) {
      return Optional.empty();
    }

    @Override
    public Set<String> guardedTypes() {
      return Set.of( "ktr" );
    }

    @Override
    public Optional<Missing> missingForCurrentUser( String filePath, String action ) {
      return filePath.endsWith( ".ktr" ) && action.equals( "edit" )
        ? Optional.of( new Missing( "pipelines.design", "Design pipelines", "studio-pipelines" ) ) : Optional.empty();
    }
  };

  @Test
  public void copyingAFileOfAGuardedTypeNeedsItsEditPermission() {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    when( repo.getFileById( "load" ) )
      .thenReturn( new RepositoryFile.Builder( "load", "load.ktr" ).path( "/public/load.ktr" ).build() );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    FileService files = spy( new FileService() );
    doReturn( repo ).when( files ).getRepository();
    doReturn( policy ).when( files ).getPolicy();
    doReturn( new PluginFileTypes( repo, VIEW_ONLY, () -> false ) ).when( files ).pluginFileTypes();
    try {
      files.doCopyFiles( ":home:pat", 2, "load" );
      fail( "a copy of a .ktr needs edit" );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( "You need the Design pipelines permission", e.getMessage() );
    }
  }
}
