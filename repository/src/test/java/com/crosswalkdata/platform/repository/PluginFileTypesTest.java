/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-1155: the repository's own services see the plugin-guarded file types as the REST API does. */
public class PluginFileTypesTest {

  /** ktr guarded: this user may view but not edit. */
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
    public Set<String> hiddenTypesForCurrentUser() {
      return Set.of();
    }

    @Override
    public Optional<Missing> missingForCurrentUser( String filePath, String action ) {
      return filePath.toLowerCase().endsWith( ".ktr" ) && action.equals( "edit" )
        ? Optional.of( new Missing( "pipelines.design", "Design pipelines", "studio-pipelines" ) ) : Optional.empty();
    }
  };

  /** ktr guarded: this user may do nothing with it. */
  private static final IPluginAccess NONE = new IPluginAccess() {
    @Override
    public Optional<Missing> missingToRun( String userName, String filePath ) {
      return Optional.empty();
    }

    @Override
    public Set<String> guardedTypes() {
      return Set.of( "ktr" );
    }

    @Override
    public Set<String> hiddenTypesForCurrentUser() {
      return Set.of( "ktr" );
    }

    @Override
    public Optional<Missing> missingForCurrentUser( String filePath, String action ) {
      return filePath.toLowerCase().endsWith( ".ktr" )
        ? Optional.of( new Missing( "pipelines.use", "Use pipelines", "studio-pipelines" ) ) : Optional.empty();
    }
  };

  private static IUnifiedRepository repo() {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    when( repo.getFileById( "f1" ) ).thenReturn( new RepositoryFile.Builder( "f1", "load.KTR" ).build() );
    when( repo.getFileById( "f2" ) ).thenReturn( new RepositoryFile.Builder( "f2", "notes.txt" ).build() );
    when( repo.getFileById( "d1" ) ).thenReturn( new RepositoryFile.Builder( "d1", "etl.ktr" ).folder( true ).build() );
    return repo;
  }

  @Test
  public void withoutTheViewPermissionTheTypeIsNotListedNorRead() {
    PluginFileTypes types = new PluginFileTypes( repo(), NONE );
    Predicate<String> listed = types.listed();
    assertFalse( listed.test( "/public/load.ktr" ) );
    assertTrue( listed.test( "/public/notes.txt" ) );
    try {
      types.checkViewById( "f1" );
      fail( "refused" );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( "You need the Use pipelines permission", e.getMessage() );
    }
    types.checkViewById( "f2" );
    types.checkViewById( "d1" ); // a folder named like a file is a folder
  }

  @Test
  public void viewingIsNotEditing() {
    PluginFileTypes types = new PluginFileTypes( repo(), VIEW_ONLY );
    assertTrue( types.listed().test( "/public/load.ktr" ) );
    types.checkViewById( "f1" );
    try {
      types.checkEditById( "f1" );
      fail( "refused" );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( "You need the Design pipelines permission", e.getMessage() );
    }
    try {
      types.checkEdit( "new.ktr" );
      fail( "a new file of the type needs edit too" );
    } catch ( UnifiedRepositoryAccessDeniedException expected ) {
      // refused
    }
    types.checkEdit( "new.txt" );
  }

  @Test
  public void nothingGuardedCostsNoLookup() {
    IUnifiedRepository repo = repo();
    PluginFileTypes types = new PluginFileTypes( repo, null );
    types.checkViewById( "f1" );
    types.checkEditById( "f1" );
    assertTrue( types.listed().test( "/public/load.ktr" ) );
    verify( repo, never() ).getFileById( any() );
  }
}
