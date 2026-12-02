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
 * Logical roles are looked up through the {@link LogicalRoleResolver} (an admin session), for the runtime roles of the
 * thread's Spring Security authentication, as Jackrabbit 2 did (PentahoEntryCollector#getRuntimeRoleNames), or the
 * session's own roles without one; again when the authentication changes. They are first looked up when the session
 * is set up, before any decision, as on Jackrabbit 2: that also fills the role binding DAO's cache before platform code
 * asks it with the user's own session (ActionRoleBindingAuthorizationRule), which a user may not read (CWBA-124).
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
    final List<String> sessionRoles = new ArrayList<>();
    for ( String group : groups ) {
      if ( !EveryonePrincipal.NAME.equals( group ) ) {
        sessionRoles.add( roleNames.getPrincipleName( group ) );
      }
    }
    PentahoAccessEvaluator.MagicAceSource source = new PentahoAccessEvaluator.MagicAceSource() {
      private Object resolvedFor;

      private PentahoMagicAces resolved;

      @Override
      public synchronized List<org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAce>
        magicAces( String path, String owner ) {
        Object current = version();
        if ( resolved == null || current != resolvedFor ) {
          resolved = new PentahoMagicAces( rules, tenant.getRootFolderAbsolutePath(), userPrincipal,
            logicalRoles.boundLogicalRoles( tenant, runtimeRoles( sessionRoles, userPrincipal ) ) );
          resolvedFor = current;
        }
        return resolved.magicAces( path, owner );
      }

      @Override
      public Object version() {
        return currentAuthentication();
      }
    };
    // looked up now, before any decision, as Jackrabbit 2 did (see the class comment)
    source.magicAces( tenant.getRootFolderAbsolutePath(), null );
    return source;
  }

  /** The thread's Spring Security authentication, if it has authorities (overridable for tests). */
  protected Object currentAuthentication() {
    org.springframework.security.core.Authentication auth =
      org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    return auth == null || auth.getAuthorities() == null || auth.getAuthorities().isEmpty() ? null : auth;
  }

  /**
   * The runtime roles magic ACEs are decided for: the thread's Spring Security authorities, as Jackrabbit 2 took them
   * (PentahoEntryCollector#getRuntimeRoleNames), or the session's own roles when the thread has no authentication.
   */
  List<String> runtimeRoles( List<String> sessionRoles ) {
    return runtimeRoles( sessionRoles, null );
  }

  /**
   * As {@link #runtimeRoles(List)}, but the thread's authentication only counts if it is the session's own user:
   * Jackrabbit 2 gave magic ACEs to the current Pentaho user's principal, which another user's session does not have,
   * so a session must never decide with someone else's roles (security review, CWBA-120).
   */
  List<String> runtimeRoles( List<String> sessionRoles, String userPrincipal ) {
    Object current = currentAuthentication();
    if ( current == null
      || ( userPrincipal != null && !isSessionUser( (org.springframework.security.core.Authentication) current,
      userPrincipal ) ) ) {
      return sessionRoles;
    }
    List<String> roles = new ArrayList<>();
    for ( org.springframework.security.core.GrantedAuthority a
      : ( (org.springframework.security.core.Authentication) current ).getAuthorities() ) {
      roles.add( roleNames.getPrincipleName( a.getAuthority() ) );
    }
    return roles;
  }

  /** The authentication is the session's user: the same name, or the bare name in the user's tenant. */
  boolean isSessionUser( org.springframework.security.core.Authentication auth, String userPrincipal ) {
    String name = auth.getName();
    if ( name == null ) {
      return false;
    }
    if ( name.equals( userPrincipal ) ) {
      return true;
    }
    if ( userNames.isValid( name ) || !name.equals( userNames.getPrincipleName( userPrincipal ) ) ) {
      return false;
    }
    ITenant tenant = userNames.getTenant( userPrincipal );
    String sessionTenant = currentTenantId();
    return tenant != null && tenant.getId() != null && tenant.getId().equals( sessionTenant );
  }

  /** The current Pentaho session's tenant, or the default tenant (overridable for tests). */
  protected String currentTenantId() {
    org.pentaho.platform.api.engine.IPentahoSession session =
      org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    Object id = session == null ? null
      : session.getAttribute( org.pentaho.platform.api.engine.IPentahoSession.TENANT_ID_KEY );
    if ( id != null ) {
      return id.toString();
    }
    ITenant defaultTenant = org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils.getDefaultTenant();
    return defaultTenant == null ? null : defaultTenant.getId();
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
