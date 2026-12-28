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
    PluginFileTypes types = new PluginFileTypes( repo(), NONE, () -> false );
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
    PluginFileTypes types = new PluginFileTypes( repo(), VIEW_ONLY, () -> false );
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

  /** Nothing guarded. */
  private static final IPluginAccess NOTHING = ( user, file ) -> Optional.empty();

  private static IPluginAccess failing( boolean typesFail ) {
    return new IPluginAccess() {
      @Override
      public Optional<Missing> missingToRun( String userName, String filePath ) {
        return Optional.empty();
      }

      @Override
      public Set<String> guardedTypes() {
        if ( typesFail ) {
          throw new IllegalStateException( "plugin registry down" );
        }
        return Set.of( "ktr" );
      }

      @Override
      public Optional<Missing> missingForCurrentUser( String filePath, String action ) {
        throw new IllegalStateException( "role service down" );
      }
    };
  }

  private static void refusedAsUnchecked( Runnable call ) {
    try {
      call.run();
      fail( "refused" );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( PluginFileTypes.CANNOT_CHECK, e.getMessage() );
    }
  }

  @Test
  public void nothingGuardedCostsNoLookup() {
    IUnifiedRepository repo = repo();
    PluginFileTypes types = new PluginFileTypes( repo, NOTHING, () -> false );
    types.checkViewById( "f1" );
    types.checkEditById( "f1" );
    types.checkDestination( "f1", "/public/x.ktr" );
    assertTrue( types.listed().test( "/public/load.ktr" ) );
    verify( repo, never() ).getFileById( any() );
  }

  // CWBA-1155 review: a new name can give a file a guarded type

  @Test
  public void aMoveOrCopyToANewNameOfAGuardedTypeNeedsItsEditPermission() {
    IUnifiedRepository repo = repo();
    when( repo.getFile( "/public" ) ).thenReturn( new RepositoryFile.Builder( "p", "public" ).folder( true ).build() );
    PluginFileTypes types = new PluginFileTypes( repo, VIEW_ONLY, () -> false );
    try {
      types.checkDestination( "f2", "/public/x.ktr" ); // notes.txt to x.ktr
      fail( "a .ktr made by renaming needs edit" );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( "You need the Design pipelines permission", e.getMessage() );
    }
    types.checkDestination( "f2", "/public" ); // into a folder: keeps its name and type
    types.checkDestination( "f2", "/public/notes2.txt" );
    types.checkDestination( "d1", "/public/y.ktr" ); // folders are never affected
  }

  // CWBA-1155 review: what can't be checked is refused, as at the web filter

  @Test
  public void withoutThePluginAccessFilesAreRefusedToAllButAdministrators() {
    PluginFileTypes types = new PluginFileTypes( repo(), null, () -> false );
    assertTrue( "listings still show the files", types.listed().test( "/public/load.ktr" ) );
    refusedAsUnchecked( () -> types.checkViewById( "f2" ) );
    refusedAsUnchecked( () -> types.checkEditById( "f1" ) );
    refusedAsUnchecked( () -> types.checkEdit( "new.txt" ) );
    types.checkViewById( "d1" ); // folders are never affected

    PluginFileTypes admin = new PluginFileTypes( repo(), null, () -> true );
    admin.checkViewById( "f1" );
    admin.checkEditById( "f1" );
  }

  @Test
  public void guardedTypesThatCantBeReadRefuseFiles() {
    PluginFileTypes types = new PluginFileTypes( repo(), failing( true ), () -> false );
    refusedAsUnchecked( () -> types.checkViewById( "f2" ) );
    assertTrue( types.listed().test( "/public/load.ktr" ) );
    new PluginFileTypes( repo(), failing( true ), () -> true ).checkEditById( "f1" );
  }

  @Test
  public void aPermissionThatCantBeCheckedIsRefused() {
    PluginFileTypes types = new PluginFileTypes( repo(), failing( false ), () -> false );
    refusedAsUnchecked( () -> types.checkViewById( "f1" ) );
    types.checkViewById( "f2" ); // an unguarded type needs no check
    new PluginFileTypes( repo(), failing( false ), () -> true ).checkViewById( "f1" );
  }
}
