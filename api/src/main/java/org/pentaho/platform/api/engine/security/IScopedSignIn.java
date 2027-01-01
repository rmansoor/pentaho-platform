/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package org.pentaho.platform.api.engine.security;

import org.springframework.security.core.Authentication;

/**
 * Sign-ins that may use only one part of the API (CWBA-565), such as a script account with a Plugin Manager token.
 *
 * <p>The platform provides it as an object of this type. A caller that finds none must not treat the sign-in as a
 * plain user's (fail closed): {@link IllegalStateException}.</p>
 */
public interface IScopedSignIn {

  /** The scope of a Plugin Manager token. */
  String PLUGIN_MANAGER = "plugin-manager";

  /** The scope of the sign-in, or null for a plain user's. */
  String scopeOf( Authentication authentication );
}
