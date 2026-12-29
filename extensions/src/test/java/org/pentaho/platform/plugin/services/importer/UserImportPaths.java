/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importer;

import org.apache.commons.logging.Log;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.platform.api.engine.security.userroledao.AlreadyExistsException;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.platform.plugin.services.importexport.UserExport;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** CWBA-836 test help: runs user import (a protected step) from another package's test. */
public final class UserImportPaths {

  private UserImportPaths() {
  }

  /**
   * Imports "bo" (new) and "cy" (already there, overwrite on) through the published store, whose target is {@code
   * target}. Returns what went wrong, or "".
   */
  public static String importTwoUsersOneExisting( IUserRoleDao target ) {
    doThrow( new AlreadyExistsException( "cy" ) ).when( target )
      .createUser( nullable( ITenant.class ), eq( "cy" ), anyString(), any(), any( String[].class ) );
    SolutionImportHandler handler;
    try ( MockedStatic<PentahoSystem> ps = Mockito.mockStatic( PentahoSystem.class ) ) {
      ps.when( () -> PentahoSystem.get( IPlatformMimeResolver.class ) ).thenReturn( mock( IPlatformMimeResolver.class ) );
      handler = spy( new SolutionImportHandler( new ArrayList<>() ) );
    }
    when( handler.getImportSession() ).thenReturn( mock( ImportSession.class ) );
    when( handler.getLogger() ).thenReturn( mock( Log.class ) );

    List<UserExport> users = new ArrayList<>();
    UserExport bo = new UserExport();
    bo.setUsername( "bo" );
    bo.setPassword( "pw" );
    users.add( bo );
    UserExport cy = new UserExport();
    cy.setUsername( "cy" );
    cy.setRole( "Power User" );
    cy.setPassword( "pw" );
    users.add( cy );

    SolutionImportHandler.ImportState state = new SolutionImportHandler.ImportState();
    state.overwriteFile = true;
    try {
      handler.importUsers( users, state );
      return "";
    } catch ( RuntimeException e ) {
      return e.toString();
    }
  }
}
