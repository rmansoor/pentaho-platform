/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import org.pentaho.platform.api.engine.security.userroledao.UserRoleDaoException;

/** CWBA-951: a new user or role was refused for its name. The message says which characters are allowed. */
public class InvalidAccountNameException extends UserRoleDaoException {

  private static final long serialVersionUID = 1L;

  public InvalidAccountNameException( String message ) {
    super( message );
  }
}
