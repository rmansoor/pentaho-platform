/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.api.pipelines;

/**
 * Tells on whose behalf a worker calls. A worker that runs a pipeline shows a token that belongs to this one run. Code
 * in the server that serves workers, such as the one that reads and writes file storage, asks here who that is, and
 * then acts as this user, with this user's rights and no others. One implementation registers itself in
 * {@code PentahoSystem}; get it with {@code PentahoSystem.get( IPipelineRunTokens.class )}.
 *
 * <p><b>Ask for each call.</b> A token ends with its run, and it can end earlier. Don't keep the answer, don't keep the
 * token, and never write it to a log, an error message or an address.
 */
public interface IPipelineRunTokens {

  /** The request header that carries the token. */
  String HEADER = "X-Helix-Run-Token";

  /**
   * The run a token belongs to.
   *
   * @param token as received; may be null
   * @param scope what the call is about to do
   * @throws RunTokenRefused when the token is missing, unknown or ended, isn't good for {@code scope}, or the user may
   *                         not run pipelines any more. The caller gets the same answer in each of these cases.
   */
  RunIdentity resolve( String token, RunTokenScope scope ) throws RunTokenRefused;
}
