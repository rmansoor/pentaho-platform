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
package org.pentaho.platform.api.vfs;

import java.time.Instant;

/**
 * A file or folder, by its path relative to the connection's root ({@code reports/2026/q1.pdf}, never starting with a
 * slash and never reaching outside the root).
 *
 * @param path     relative to the root; "" is the root itself
 * @param name     the last segment of the path
 * @param folder   whether this is a folder
 * @param size     in bytes; -1 for a folder or when the storage does not say
 * @param modified null when the storage does not say
 */
public record VfsEntryInfo( String path, String name, boolean folder, long size, Instant modified ) {
}
