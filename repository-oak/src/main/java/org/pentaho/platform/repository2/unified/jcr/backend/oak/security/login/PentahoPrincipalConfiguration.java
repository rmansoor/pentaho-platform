/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import java.util.Arrays;

import org.apache.jackrabbit.oak.api.Root;
import org.apache.jackrabbit.oak.namepath.NamePathMapper;
import org.apache.jackrabbit.oak.security.principal.PrincipalConfigurationImpl;
import org.apache.jackrabbit.oak.spi.security.principal.CompositePrincipalProvider;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalProvider;

/**
 * Oak's principals plus Pentaho's (CWBA-121): wherever the repository resolves a principal name (ACL management,
 * whether an owner still exists), Pentaho's users and roles are found first, then Oak's own (its admin and system
 * users).
 */
public class PentahoPrincipalConfiguration extends PrincipalConfigurationImpl {

  private final PentahoPrincipalProvider pentaho;

  public PentahoPrincipalConfiguration( PentahoPrincipalProvider pentaho ) {
    this.pentaho = pentaho;
  }

  @Override
  public PrincipalProvider getPrincipalProvider( Root root, NamePathMapper namePathMapper ) {
    return CompositePrincipalProvider.of( Arrays.asList( pentaho,
      super.getPrincipalProvider( root, namePathMapper ) ) );
  }
}
