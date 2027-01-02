/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU Lesser General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 *
 * Copyright (c) 2002-2018 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.plugin.services.security.userrole;

import org.apache.commons.collections.CollectionUtils;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * This class delgates calls to a configured list of IUserRoleListService delegates. The results are determined by the
 * STRATEGY in effect, either returning the results from the first delegate returning a non-empty value
 * (STRATEGY.FIRST_MATCH), or combining the results from all delegates together in an unique list (STRATEGY.ADDITIVE)
 * <p/>
 * [helix] Merged delegates (see {@link #setMergedDelegates}) are added to every list of users or roles whatever the
 * strategy, and asked for a user's roles only when no delegate knows the user. The user-source slot is one: users a
 * plugin knows (e.g. SSO users) then appear in pickers next to those of the configured provider, without changing
 * what the configured provider and the system provider return.
 * <p/>
 * Created by nbaker on 5/13/14.
 */
public class CompositeUserRoleListService implements IUserRoleListService {

  private List<IUserRoleListService> delegates = new ArrayList<IUserRoleListService>();
  private List<IUserRoleListService> mergedDelegates = new ArrayList<IUserRoleListService>();
  private static Logger logger = LoggerFactory.getLogger( CompositeUserRoleListService.class );

  public static enum STRATEGY {
    ADDITIVE,
    FIRST_MATCH
  }

  private STRATEGY activeStrategy = STRATEGY.FIRST_MATCH;

  public CompositeUserRoleListService( List<IUserRoleListService> delegates ) {
    this.delegates.addAll( delegates );
  }

  public void setStrategy( STRATEGY strategy ) {
    this.activeStrategy = strategy;
  }

  public void setStrategy( String strategy ) {
    setStrategy( STRATEGY.valueOf( strategy ) );
  }

  public STRATEGY getActiveStrategy() {
    return activeStrategy;
  }

  /** Delegates whose users and roles are always added to lists; see the class comment. */
  public void setMergedDelegates( List<IUserRoleListService> mergedDelegates ) {
    this.mergedDelegates = new ArrayList<IUserRoleListService>( mergedDelegates );
  }

  @Override public List<String> getAllRoles() {
    return collectResultsForOperation( MERGE, new CompositeOperation() {
      @Override public List<String> perform( IUserRoleListService service ) {
        return service.getAllRoles();
      }
    } );
  }

  @Override public List<String> getSystemRoles() {
    return collectResultsForOperation( new CompositeOperation() {
      @Override public List<String> perform( IUserRoleListService service ) {
        return service.getSystemRoles();
      }
    } );
  }

  @Override public List<String> getAllRoles( final ITenant tenant ) {
    return collectResultsForOperation( MERGE, new CompositeOperation() {
      @Override public List<String> perform( IUserRoleListService service ) {
        return service.getAllRoles( tenant );
      }
    } );
  }

  @Override
  public List<String> getAllUsers() {
    return collectResultsForOperation( MERGE, new CompositeOperation() {
      @Override
      public List<String> perform( IUserRoleListService service ) {
        return service.getAllUsers();
      }
    } );
  }

  @Override
  public List<String> getAllUsers( final ITenant tenant ) {
    return collectResultsForOperation( MERGE, new CompositeOperation() {
      @Override
      public List<String> perform( IUserRoleListService service ) {
        return service.getAllUsers( tenant );
      }
    } );
  }

  @Override public List<String> getUsersInRole( final ITenant tenant, final String role ) {
    return collectResultsForOperation( MERGE, new CompositeOperation() {
      @Override public List<String> perform( IUserRoleListService service ) {
        return service.getUsersInRole( tenant, role );
      }
    } );
  }

  @Override public List<String> getRolesForUser( final ITenant tenant, final String username ) {
    return collectResultsForOperation( FALLBACK, new CompositeOperation() {
      @Override public List<String> perform( IUserRoleListService service ) {
        return service.getRolesForUser( tenant, username );
      }
    } );
  }

  /** How merged delegates take part: not at all, always (lists), or when nothing else answered (a user's roles). */
  private static final int NONE = 0;
  private static final int MERGE = 1;
  private static final int FALLBACK = 2;

  private List<String> collectResultsForOperation( CompositeOperation operation ) {
    return collectResultsForOperation( NONE, operation );
  }

  private List<String> collectResultsForOperation( int merged, CompositeOperation operation ) {
    Set<String> returnVal = new HashSet<String>();
    for ( IUserRoleListService delegate : delegates ) {
      if ( collect( delegate, operation, returnVal ) && activeStrategy == STRATEGY.FIRST_MATCH ) {
        break;
      }
    }
    if ( merged == MERGE || ( merged == FALLBACK && returnVal.isEmpty() ) ) {
      for ( IUserRoleListService delegate : mergedDelegates ) {
        collect( delegate, operation, returnVal );
      }
    }
    return new ArrayList<String>( returnVal );
  }

  /** Adds what the delegate answers; true when it answered something. */
  private boolean collect( IUserRoleListService delegate, CompositeOperation operation, Set<String> into ) {
    try {
      List<String> allFromDelegate = operation.perform( delegate );
      if ( !CollectionUtils.isEmpty( allFromDelegate ) ) {
        into.addAll( allFromDelegate );
        return true;
      }
    } catch ( UnsupportedOperationException ignored ) {
      // next delegate
    } catch ( UsernameNotFoundException e ) {
      // [helix] this delegate does not know the user (e.g. an SSO user and the JCR provider): ask the next one
      logger.debug( "User/Role List: user not known to {}", delegate.getClass().getName() );
    } catch ( Exception e ) {
      //Log the exception if the method was supported
      logger.error( "User/Role List could not be obtained.", e );
    }
    return false;
  }

  private interface CompositeOperation {
    List<String> perform( IUserRoleListService service );
  }
}
