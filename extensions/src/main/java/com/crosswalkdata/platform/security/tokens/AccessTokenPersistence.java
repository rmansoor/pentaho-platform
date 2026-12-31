/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.tokens;

import java.util.List;

/** Where the {@link AccessTokenStore} keeps its tokens. */
public interface AccessTokenPersistence {

  List<AccessToken> loadAll() throws Exception;

  void save( AccessToken token ) throws Exception;

  void delete( String id ) throws Exception;
}
