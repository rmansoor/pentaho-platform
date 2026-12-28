/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.lifecycle;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.IPathConversionHelper;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-961: a server made before Report Author had Create Content gets it once at start-up, but only while the role
 * still has the permissions it was shipped with: a role an administrator has changed is left as it is.
 */
public class RolePermissionUpgradeRepositoryLifecycleManagerTest {

  private static final String CREATE = "org.pentaho.repository.create";
  private static final List<String> OLD = Arrays.asList( "org.pentaho.security.publish", "org.pentaho.scheduler.manage" );

  private IRoleAuthorizationPolicyRoleBindingDao dao;
  private final List<String> markers = new ArrayList<>();
  private RolePermissionUpgradeRepositoryLifecycleManager step;

  @Before
  public void setUp() {
    dao = mock( IRoleAuthorizationPolicyRoleBindingDao.class );
    step = new RolePermissionUpgradeRepositoryLifecycleManager( dao, mock( TransactionTemplate.class ), mock( JcrTemplate.class ),
      mock( IPathConversionHelper.class ) ) {
      @Override public Boolean doesMetadataExists( String m ) {
        return markers.contains( m );
      }

      @Override public void addMetadataToRepository( String m ) {
        markers.add( m );
      }
    };
    step.setMarker( "reportAuthorCreateAdded" );
    step.setRole( "Report Author" );
    step.setPermission( CREATE );
    step.setWhenRoleHas( OLD );
  }

  private void roleHas( String... perms ) {
    when( dao.getBoundLogicalRoleNames( any( ITenant.class ), eq( Arrays.asList( "Report Author" ) ) ) )
      .thenReturn( new ArrayList<>( Arrays.asList( perms ) ) );
  }

  @Test
  public void aRoleAsShippedGetsThePermissionOnce() {
    roleHas( "org.pentaho.scheduler.manage", "org.pentaho.security.publish" );
    step.startup();
    verify( dao ).setRoleBindings( any( ITenant.class ), eq( "Report Author" ),
      eq( Arrays.asList( "org.pentaho.scheduler.manage", "org.pentaho.security.publish", CREATE ) ) );
    assertEquals( Arrays.asList( "reportAuthorCreateAdded" ), markers );
  }

  @Test
  public void aRoleAnAdministratorChangedIsLeftAlone() {
    roleHas( "org.pentaho.security.publish" );
    step.startup();
    verify( dao, never() ).setRoleBindings( any(), anyString(), anyList() );
    assertEquals( "and it isn't looked at again", Arrays.asList( "reportAuthorCreateAdded" ), markers );
  }

  @Test
  public void itRunsOnlyOnce() {
    markers.add( "reportAuthorCreateAdded" );
    roleHas( "org.pentaho.scheduler.manage", "org.pentaho.security.publish" );
    step.startup();
    verify( dao, never() ).setRoleBindings( any(), anyString(), anyList() );
  }

  @Test
  public void aNewServerAlreadyHasIt() {
    // the role was just made from the shipped defaults, which now include Create Content
    roleHas( "org.pentaho.security.publish", "org.pentaho.scheduler.manage", CREATE );
    step.startup();
    verify( dao, never() ).setRoleBindings( any(), anyString(), anyList() );
    assertTrue( markers.contains( "reportAuthorCreateAdded" ) );
  }

  @Test
  public void noSuchRoleIsNoChange() {
    roleHas();
    step.startup();
    verify( dao, never() ).setRoleBindings( any(), anyString(), anyList() );
    assertEquals( new HashSet<>( Arrays.asList( "reportAuthorCreateAdded" ) ), new HashSet<>( markers ) );
  }
}
