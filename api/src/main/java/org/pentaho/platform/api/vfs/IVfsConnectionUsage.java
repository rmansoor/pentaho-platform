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

import java.util.List;

/**
 * Which datasets read from a VFS connection (CWBA-573, keeping the checks of CWBA-393 and CWBA-489): what deleting or
 * renaming it would break. Registered in {@code PentahoSystem} by the plugin that keeps datasets (data-access); the
 * plugin that manages connections asks it before a delete or a rename, and skips the check when none is registered.
 */
public interface IVfsConnectionUsage {

  /**
   * The datasets that read from the connection: those that keep its id, and those saved before ids were kept that name
   * it (ignoring case). A dataset that keeps another connection's id doesn't read from this one, whatever name it shows.
   *
   * @param connectionId   the connection's id
   * @param connectionName its current name
   */
  List<VfsConnectionUse> uses( String connectionId, String connectionName );

  /**
   * Names a VFS connection can't take, because datasets already name other connections that way: the PDI file
   * connections. None by default.
   */
  default List<String> reservedNames() {
    return List.of();
  }

  /**
   * A dataset that reads from a connection.
   *
   * @param byId whether the dataset keeps the connection's id; then a rename doesn't break it, and only the others
   *             hold a rename back until they are saved again
   */
  record VfsConnectionUse( String datasetId, String datasetName, String owner, boolean byId ) {
  }
}
