/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.lifecycle;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.IPathConversionHelper;
import org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/**
 * Gives a role one more permission once, on a server made before the shipped defaults gave it (CWBA-961: Report Author's
 * Create Content). Start-up writes the shipped defaults only when it makes a role, so a server that already has the role
 * would otherwise keep the old ones. The role is changed only while it still has exactly the permissions it was shipped
 * with: a role an administrator has changed is left as it is. Either way it runs once, so a permission an administrator
 * takes away later stays away.
 */
public class RolePermissionUpgradeRepositoryLifecycleManager extends AbstractBackingRepositoryLifecycleManager {

  private static final Log LOG = LogFactory.getLog( RolePermissionUpgradeRepositoryLifecycleManager.class );

  private final IRoleAuthorizationPolicyRoleBindingDao roleBindingDao;
  private String marker;
  private String role;
  private String permission;
  private List<String> whenRoleHas = Collections.emptyList();

  public RolePermissionUpgradeRepositoryLifecycleManager( final IRoleAuthorizationPolicyRoleBindingDao roleBindingDao,
      final TransactionTemplate txnTemplate, final JcrTemplate adminJcrTemplate,
      final IPathConversionHelper pathConversionHelper ) {
    super( txnTemplate, adminJcrTemplate, pathConversionHelper );
    this.roleBindingDao = roleBindingDao;
  }

  @Override
  public void startup() {
    if ( Boolean.TRUE.equals( doesMetadataExists( marker ) ) ) {
      return;
    }
    ITenant tenant = JcrTenantUtils.getDefaultTenant();
    List<String> has = roleBindingDao.getBoundLogicalRoleNames( tenant, Collections.singletonList( role ) );
    if ( has != null && !has.isEmpty() && new HashSet<>( has ).equals( new HashSet<>( whenRoleHas ) ) ) {
      List<String> now = new ArrayList<>( has );
      now.add( permission );
      roleBindingDao.setRoleBindings( tenant, role, now );
      LOG.info( "Role \"" + role + "\" now has " + permission + " (shipped default since CWBA-961)" );
    } else if ( has != null && !has.isEmpty() && !has.contains( permission ) ) {
      LOG.info( "Role \"" + role + "\" was changed on this server, so " + permission + " was not added to it" );
    }
    addMetadataToRepository( marker );
  }

  @Override
  public void newTenant() {
  }

  @Override
  public void newTenant( ITenant tenant ) {
  }

  @Override
  public void newUser() {
  }

  @Override
  public void newUser( ITenant tenant, String username ) {
  }

  @Override
  public void shutdown() {
  }

  public void setMarker( String marker ) {
    this.marker = marker;
  }

  public void setRole( String role ) {
    this.role = role;
  }

  public void setPermission( String permission ) {
    this.permission = permission;
  }

  /** The permissions the role was shipped with before: only a role with exactly these gets the new one. */
  public void setWhenRoleHas( List<String> whenRoleHas ) {
    this.whenRoleHas = whenRoleHas == null ? Collections.<String>emptyList() : whenRoleHas;
  }
}
