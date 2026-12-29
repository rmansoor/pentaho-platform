/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.vfs;

import java.util.Set;

/**
 * A connection as a user who may use it sees it: no root, no settings, no secrets.
 *
 * @param id     stable for the life of the connection (survives a rename); what the other methods take
 * @param name   what people see; unique, case-insensitive; the name in {@code vfsc://<name>/...}
 * @param type   the provider type, such as {@code s3}, {@code azure} or {@code gcs}
 * @param access what the acting user may do with it, read when the list was made
 */
public record VfsConnectionSummary( String id, String name, String type, Set<VfsAccess> access ) {
  public VfsConnectionSummary {
    access = Set.copyOf( access );
  }
}
