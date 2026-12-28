/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.vfs;

import java.util.List;

/**
 * One page of a folder listing.
 *
 * @param entries   at most the limit asked for (and never more than 1,000)
 * @param nextToken opaque; pass it back unchanged to get the next page; null when there is none
 */
public record VfsListing( List<VfsEntryInfo> entries, String nextToken ) {
  public VfsListing {
    entries = List.copyOf( entries );
  }
}
