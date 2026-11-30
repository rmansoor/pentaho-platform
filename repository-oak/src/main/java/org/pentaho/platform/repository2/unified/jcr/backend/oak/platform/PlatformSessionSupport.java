/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.jackrabbit.oak.spi.security.principal.EveryonePrincipal;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAccessEvaluator;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoMagicAces;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoSessionSupport;

/**
 * The platform's per-session input to access decisions on Oak (CWBA-121):
 * <ul>
 * <li>magic ACEs: the rules in jcr/config.yaml, for the user's tenant and the logical roles its roles are bound to
 * (as PentahoEntryCollector did with the role binding DAO);</li>
 * <li>owner names: qualified with the user's tenant when stored without one (JcrTenantUtils.getTenantedUser).</li>
 * </ul>
 * Logical roles are looked up on the session's first decision, not while Oak builds its permission provider, and
 * through the {@link LogicalRoleResolver} (an admin session), so building a session never needs another one.
 */
public class PlatformSessionSupport implements PentahoSessionSupport, AdminSessionAware {

  /** The logical roles bound to a tenant's runtime roles (the role binding DAO). */
  public interface LogicalRoleResolver {
    Set<String> boundLogicalRoles( ITenant tenant, List<String> runtimeRoles );
  }

  private final List<PentahoMagicAces.Rule> rules;

  private final ITenantedPrincipleNameResolver userNames;

  private final ITenantedPrincipleNameResolver roleNames;

  private final LogicalRoleResolver logicalRoles;

  public PlatformSessionSupport( List<PentahoMagicAces.Rule> rules, ITenantedPrincipleNameResolver userNames,
                                 ITenantedPrincipleNameResolver roleNames, LogicalRoleResolver logicalRoles ) {
    this.rules = rules;
    this.userNames = userNames;
    this.roleNames = roleNames;
    this.logicalRoles = logicalRoles;
  }

  /** Passes the backend's admin sessions on to the logical role resolver, if it needs them. */
  @Override
  public void setAdminSessions( java.util.concurrent.Callable<javax.jcr.Session> adminSessions ) {
    if ( logicalRoles instanceof AdminSessionAware ) {
      ( (AdminSessionAware) logicalRoles ).setAdminSessions( adminSessions );
    }
  }

  /** For Spring: the rules from jcr/config.yaml. */
  public PlatformSessionSupport( ITenantedPrincipleNameResolver userNames, ITenantedPrincipleNameResolver roleNames,
                                 LogicalRoleResolver logicalRoles ) throws java.io.IOException {
    this( PentahoMagicAces.loadRules(), userNames, roleNames, logicalRoles );
  }

  @Override
  public PentahoAccessEvaluator.MagicAceSource magicAces( String userPrincipal, Set<String> groups ) {
    ITenant tenant = userNames.getTenant( userPrincipal );
    if ( tenant == null || tenant.getRootFolderAbsolutePath() == null ) {
      return PentahoAccessEvaluator.MagicAceSource.NONE;
    }
    return new PentahoAccessEvaluator.MagicAceSource() {
      private PentahoMagicAces resolved;

      @Override
      public List<org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAce> magicAces(
        String path, String owner ) {
        if ( resolved == null ) {
          List<String> runtimeRoles = new ArrayList<>();
          for ( String group : groups ) {
            if ( !EveryonePrincipal.NAME.equals( group ) ) {
              runtimeRoles.add( roleNames.getPrincipleName( group ) );
            }
          }
          resolved = new PentahoMagicAces( rules, tenant.getRootFolderAbsolutePath(), userPrincipal,
            logicalRoles.boundLogicalRoles( tenant, runtimeRoles ) );
        }
        return resolved.magicAces( path, owner );
      }
    };
  }

  @Override
  public String tenantRootFolder( String userPrincipal ) {
    ITenant tenant = userNames.getTenant( userPrincipal );
    return tenant == null ? null : tenant.getRootFolderAbsolutePath();
  }

  @Override
  public String ownerPrincipal( String owner, String userPrincipal ) {
    if ( owner == null || userNames.isValid( owner ) ) {
      return owner;
    }
    ITenant tenant = userNames.getTenant( userPrincipal );
    return tenant == null ? owner : userNames.getPrincipleId( tenant, owner );
  }
}
