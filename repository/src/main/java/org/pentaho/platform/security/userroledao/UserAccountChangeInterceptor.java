/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.userroledao;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.security.UserAccountChanges;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Passes changes to users' accounts on to the published account-change listeners (CWBA-836). It is the outermost
 * interceptor of both published user and role store proxies ({@code userRoleDaoProxy} and {@code userRoleDaoTxn}), so
 * every way of changing an account goes through it (the REST services, the SOAP service, user import, and code using
 * the published store), and it runs after the transaction interceptor has committed. A call that fails fires nothing.
 *
 * <ul>
 *   <li>{@code setPassword}: PASSWORD_SET for the user;</li>
 *   <li>{@code setUserRoles}: ROLES_CHANGED for the user;</li>
 *   <li>{@code setRoleMembers}: ROLES_CHANGED for each user added to or removed from the role;</li>
 *   <li>{@code createRole} with members: ROLES_CHANGED for each member;</li>
 *   <li>{@code deleteRole}: ROLES_CHANGED for each member it had;</li>
 *   <li>{@code createUser}: CREATED; {@code deleteUser}: REMOVED.</li>
 * </ul>
 */
public class UserAccountChangeInterceptor implements MethodInterceptor {
  private static final Log LOG = LogFactory.getLog( UserAccountChangeInterceptor.class );

  @Override
  public Object invoke( MethodInvocation invocation ) throws Throwable {
    String method = invocation.getMethod().getName();
    Object[] a = invocation.getArguments();
    // who had a role before it changed: read now, from the store itself
    Set<String> before = null;
    if ( ( "setRoleMembers".equals( method ) && a.length == 3 ) || ( "deleteRole".equals( method ) && a.length == 1 ) ) {
      before = membersBefore( invocation, method, a );
    }
    Object result = invocation.proceed();
    try {
      fire( method, a, before );
    } catch ( RuntimeException e ) {
      LOG.warn( "An account change couldn't be passed on (" + method + "): " + e.getClass().getSimpleName() );
    }
    return result;
  }

  private void fire( String method, Object[] a, Set<String> before ) {
    switch ( method ) {
      case "setPassword":
        if ( a.length == 3 ) {
          UserAccountChanges.changed( (String) a[ 1 ], Change.PASSWORD_SET );
        }
        break;
      case "setUserRoles":
        if ( a.length == 3 ) {
          UserAccountChanges.changed( (String) a[ 1 ], Change.ROLES_CHANGED );
        }
        break;
      case "setRoleMembers":
        if ( a.length == 3 ) {
          Set<String> after = names( (String[]) a[ 2 ] );
          Set<String> changed = new LinkedHashSet<>();
          if ( before == null ) {
            changed.addAll( after ); // the members before couldn't be read: tell all of them
          } else {
            after.stream().filter( u -> !before.contains( u ) ).forEach( changed::add );
            before.stream().filter( u -> !after.contains( u ) ).forEach( changed::add );
          }
          changed.forEach( u -> UserAccountChanges.changed( u, Change.ROLES_CHANGED ) );
        }
        break;
      case "createRole":
        if ( a.length == 4 ) {
          names( (String[]) a[ 3 ] ).forEach( u -> UserAccountChanges.changed( u, Change.ROLES_CHANGED ) );
        }
        break;
      case "deleteRole":
        if ( before != null ) {
          before.forEach( u -> UserAccountChanges.changed( u, Change.ROLES_CHANGED ) );
        }
        break;
      case "createUser":
        if ( a.length == 5 ) {
          UserAccountChanges.changed( (String) a[ 1 ], Change.CREATED );
        }
        break;
      case "deleteUser":
        if ( a.length == 1 && a[ 0 ] instanceof IPentahoUser ) {
          UserAccountChanges.changed( ( (IPentahoUser) a[ 0 ] ).getUsername(), Change.REMOVED );
        }
        break;
      default:
        break;
    }
  }

  private static Set<String> membersBefore( MethodInvocation invocation, String method, Object[] a ) {
    try {
      Object target = invocation.getThis();
      if ( !( target instanceof IUserRoleDao ) ) {
        return null;
      }
      IUserRoleDao dao = (IUserRoleDao) target;
      ITenant tenant;
      String role;
      if ( "deleteRole".equals( method ) ) {
        org.pentaho.platform.api.engine.security.userroledao.IPentahoRole r =
          (org.pentaho.platform.api.engine.security.userroledao.IPentahoRole) a[ 0 ];
        tenant = r.getTenant();
        role = r.getName();
      } else {
        tenant = (ITenant) a[ 0 ];
        role = (String) a[ 1 ];
      }
      List<IPentahoUser> members = dao.getRoleMembers( tenant, role );
      Set<String> out = new LinkedHashSet<>();
      if ( members != null ) {
        members.forEach( m -> out.add( m.getUsername() ) );
      }
      return out;
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  private static Set<String> names( String[] names ) {
    return names == null ? new LinkedHashSet<>() : new LinkedHashSet<>( Arrays.asList( names ) );
  }
}
