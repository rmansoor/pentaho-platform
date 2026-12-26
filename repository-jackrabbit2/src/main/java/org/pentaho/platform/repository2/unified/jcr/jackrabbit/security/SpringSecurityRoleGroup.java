/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.jackrabbit.security;

import org.springframework.security.core.GrantedAuthority;

import java.security.acl.Group;

/**
 * A {@link SpringSecurityRolePrincipal} that is also a {@link java.security.acl.Group}, which is what Jackrabbit 2
 * core needs to treat a principal as a group. {@code java.security.acl} was removed in Java 14, so only this module
 * (which still runs Jackrabbit 2 on Java 11) refers to it. Equality and hash follow the role name, so an instance
 * equals a plain {@link SpringSecurityRolePrincipal} with the same name.
 */
public class SpringSecurityRoleGroup extends SpringSecurityRolePrincipal implements Group {

  public SpringSecurityRoleGroup( final String name ) {
    super( name );
  }

  public SpringSecurityRoleGroup( final GrantedAuthority authority ) {
    super( authority );
  }
}
