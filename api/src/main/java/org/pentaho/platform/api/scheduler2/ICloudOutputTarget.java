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

package org.pentaho.platform.api.scheduler2;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Where a scheduled or background run's output goes when its schedule names a cloud connection
 * (CWBA-377) rather than a repository folder. The platform can't depend on the data-access plugin that
 * owns cloud connections, so that plugin implements this and publishes it in PentahoSystem; the
 * platform uses it when a schedule's {@code outputFile} is {@code cloud:<connectionId>/<folder>}.
 *
 * <p>Folders and object keys are relative to the connection's root (its bucket and prefix); {@code ""}
 * is the root. Anything that could leave the root ({@code ..}, a leading {@code /}, {@code \}, encoded
 * forms of these) is {@link Check#BAD_PATH}.</p>
 */
public interface ICloudOutputTarget {

  /** The prefix of an {@code outputFile} that names a cloud connection. */
  String SCHEME = "cloud:";

  /** Whether {@code user} may write output under a folder of a connection, and if not, why. */
  enum Check {
    OK,
    /** There is no connection with that id. */
    NO_CONNECTION,
    /** An administrator hasn't allowed scheduled output on the connection. */
    OUTPUT_NOT_ALLOWED,
    /** The connection isn't shared with the user. */
    NOT_SHARED,
    /** The folder isn't under the connection's root. */
    BAD_PATH
  }

  /**
   * Checks, for {@code user}, a connection and a folder under its root. Used when a schedule is saved
   * (by its owner) and again before every run.
   */
  Check check( String connectionId, String folder, String user );

  /** The connection's name, for messages and the audit; never a secret. Null when there is none. */
  String describe( String connectionId );

  /**
   * Opens {@code <root>/<objectKey>} for writing as {@code user}, checking access again. The returned
   * stream may spool and upload on {@link OutputStream#close()}, so a failed close is a failed write.
   * The implementation audits the write (user, schedule, connection, key, size; never a secret).
   *
   * @param overwrite whether an existing object may be replaced; when false, an existing object is
   *                  refused, by {@code open} or, if another writer made it meanwhile, by {@code close}
   * @throws java.nio.file.FileAlreadyExistsException when the object exists and {@code overwrite} is false
   * @throws IOException                              when the check fails or the write can't be made,
   *                                                  with a message fit for the run's history
   */
  OutputStream open( String connectionId, String objectKey, String user, String scheduleName, boolean overwrite )
    throws IOException;
}
