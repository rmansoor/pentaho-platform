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
 * Copyright (c) 2002-2018 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.security.policy.rolebased;

import org.junit.Test;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoRegistrableObjectFactory;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.List;

import static org.mockito.Mockito.*;

/**
 * Created by nbaker on 2/23/16.
 */
public class AbstractJcrBackedRoleBindingDaoTest {

  @Test
  public void testDao() throws Exception {
    ICacheManager cm = mock( ICacheManager.class );
    PentahoSystem.registerObject( cm, IPentahoRegistrableObjectFactory.Types.INTERFACES );
    when( cm.cacheEnabled( "roleBindingCache" ) ).thenReturn( false );

    new AbstractJcrBackedRoleBindingDaoImpl();
    verify( cm, times( 1 ) ).addCacheRegion( "roleBindingCache");
  }

  // [helix] CWBA-1114: plugin permissions come and go with their plugins; the immutable roles follow at each reload
  @Test
  public void theImmutableRolesFollowTheActionsAtEveryReloadThatChangesThem() throws Exception {
    PentahoSystem.clearObjectFactory();
    ICacheManager cm = mock( ICacheManager.class );
    when( cm.cacheEnabled( "roleBindingCache" ) ).thenReturn( true );
    org.pentaho.platform.api.engine.IPluginManager pm = mock( org.pentaho.platform.api.engine.IPluginManager.class );
    org.mockito.ArgumentCaptor<org.pentaho.platform.api.engine.IPluginManagerListener> listener =
      org.mockito.ArgumentCaptor.forClass( org.pentaho.platform.api.engine.IPluginManagerListener.class );
    PentahoSystem.registerObject( cm, IPentahoRegistrableObjectFactory.Types.INTERFACES );
    PentahoSystem.registerObject( pm, IPentahoRegistrableObjectFactory.Types.INTERFACES );
    org.pentaho.platform.api.engine.IAuthorizationAction read = action( "org.pentaho.repository.read" );
    org.pentaho.platform.api.engine.IAuthorizationAction pipes = action( "pipes.use" );
    org.pentaho.platform.api.engine.IPentahoObjectRegistration r1 = PentahoSystem.registerReference(
      new org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference.Builder<>(
        org.pentaho.platform.api.engine.IAuthorizationAction.class ).object( read ).build() );
    org.pentaho.platform.api.engine.IPentahoObjectRegistration r2 = null;
    try {
      java.util.Map<String, List<org.pentaho.platform.api.engine.IAuthorizationAction>> immutable = new java.util.HashMap<>();
      immutable.put( "Administrator", new java.util.ArrayList<>() );
      Args dao = new Args( immutable );
      verify( pm ).addPluginManagerListener( listener.capture() );

      listener.getValue().onReload();
      org.junit.Assert.assertTrue( dao.immutableNames().contains( "org.pentaho.repository.read" ) );
      org.junit.Assert.assertFalse( dao.immutableNames().contains( "pipes.use" ) );

      // a plugin with a permission loaded
      r2 = PentahoSystem.registerReference(
        new org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference.Builder<>(
          org.pentaho.platform.api.engine.IAuthorizationAction.class ).object( pipes ).build() );
      listener.getValue().onReload();
      org.junit.Assert.assertTrue( dao.immutableNames().contains( "pipes.use" ) );
      long cleared = clears( cm );
      org.junit.Assert.assertTrue( cleared >= 2 );

      // nothing changed: nothing cleared
      listener.getValue().onReload();
      org.junit.Assert.assertEquals( cleared, clears( cm ) );

      // the plugin went
      r2.remove();
      r2 = null;
      listener.getValue().onReload();
      org.junit.Assert.assertFalse( dao.immutableNames().contains( "pipes.use" ) );
    } finally {
      r1.remove();
      if ( r2 != null ) {
        r2.remove();
      }
      PentahoSystem.clearObjectFactory();
    }
  }

  private static org.pentaho.platform.api.engine.IAuthorizationAction action( String name ) {
    return new org.pentaho.platform.api.engine.IAuthorizationAction() {
      @Override public String getName() {
        return name;
      }

      @Override public String getLocalizedDisplayName( String locale ) {
        return name;
      }
    };
  }

  private static long clears( ICacheManager cm ) {
    return org.mockito.Mockito.mockingDetails( cm ).getInvocations().stream()
      .filter( i -> i.getMethod().getName().equals( "removeRegionCache" ) ).count();
  }

  private static class Args extends AbstractJcrBackedRoleBindingDaoImpl {
    Args( java.util.Map<String, List<org.pentaho.platform.api.engine.IAuthorizationAction>> immutable ) {
      super( immutable );
    }

    List<String> immutableNames() {
      return immutableRoleBindingNames.get( "Administrator" );
    }
  }

  private static class AbstractJcrBackedRoleBindingDaoImpl extends AbstractJcrBackedRoleBindingDao {
    AbstractJcrBackedRoleBindingDaoImpl() {
    }

    AbstractJcrBackedRoleBindingDaoImpl( java.util.Map<String, List<org.pentaho.platform.api.engine.IAuthorizationAction>> immutable ) {
      super( immutable, new java.util.HashMap<>(), "superadmin", null, new java.util.ArrayList<>() );
    }

    @Override public RoleBindingStruct getRoleBindingStruct( String locale ) {
      return null;
    }

    @Override public RoleBindingStruct getRoleBindingStruct( ITenant tenant, String locale ) {
      return null;
    }

    @Override public void setRoleBindings( String runtimeRoleName, List<String> logicalRolesNames ) {

    }

    @Override public void setRoleBindings( ITenant tenant, String runtimeRoleName,
                                           List<String> logicalRolesNames ) {

    }

    @Override public List<String> getBoundLogicalRoleNames( List<String> runtimeRoleNames ) {
      return null;
    }

    @Override public List<String> getBoundLogicalRoleNames( ITenant tenant, List<String> runtimeRoleNames ) {
      return null;
    }
  }
}