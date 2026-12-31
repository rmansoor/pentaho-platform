/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package org.pentaho.platform.api.engine.security.userroledao;

import java.io.IOException;
import java.util.OptionalLong;

/**
 * The server's count of account changes (CWBA-836), for a plugin to tell on start whether it missed some while it
 * wasn't running: compare with the highest {@link IUserAccountListener.AccountChange#getNumber()} it heard.
 *
 * <p>The platform provides it as an object of this type. A caller that finds none must assume it may have missed
 * changes (fail closed), as when the count can't be read.</p>
 */
public interface IUserAccountChanges {

  /**
   * How many account changes this server has counted; empty when it has never counted one.
   *
   * @throws IOException when the count can't be read: treat that as "may have missed changes"
   */
  OptionalLong count() throws IOException;
}
