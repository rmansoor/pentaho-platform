/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.actions;

import edu.umd.cs.findbugs.annotations.NonNull;
import org.pentaho.platform.security.policy.rolebased.actions.AbstractLocalizedAuthorizationAction;

/**
 * Manage Branding (CWBA-1482, epic CWBA-1477): change the server's brand pack (name, logos, colours, sign-in page,
 * links) in Administration &gt; Branding: save a draft, publish, revert, reset, export and import. Administrators have
 * it, as they have every permission; other roles only when given it in Administration &gt; Permissions. Reading the
 * published brand needs no permission (it is public, also before sign-in).
 */
public class ManageBrandingAction extends AbstractLocalizedAuthorizationAction {
  public static final String NAME = "org.pentaho.helix.branding.manage";

  @NonNull
  @Override
  public String getName() {
    return NAME;
  }
}
