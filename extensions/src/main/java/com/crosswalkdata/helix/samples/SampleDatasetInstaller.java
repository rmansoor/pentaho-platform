/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * CWBA-1126: how the samples importer installs a samples package's datasets. A dataset isn't a repository file: the
 * data-access plugin makes it ({@code /etc/datasets/<id>/dataset.json}), checks it and publishes its model, as a real
 * administrator who becomes its owner. data-access registers its implementation in {@code PentahoSystem} when it starts;
 * while none is registered (data-access missing, turned off, or a version from before CWBA-1126), the importer waits and
 * installs nothing, so the datasets are never installed twice.
 */
public interface SampleDatasetInstaller {

  /** The administrator datasets are installed as: the lowest name, ignoring case, of the administrators; empty when none. */
  Optional<String> firstAdministrator();

  /** {@code sha256:<hex>} of the dataset's stored definition; empty when there is no dataset of that id. */
  Optional<String> state( String id ) throws IOException;

  /**
   * Installs the definition as {@code user}, and publishes it. With {@code replace}, updates the dataset of that id that is
   * there (a new version of the package, for a dataset nobody changed).
   *
   * @return the state after it, as {@link #state}; empty when it can't be installed yet because its connection isn't
   * there (the importer tries again at the next start)
   * @throws IOException when the definition is refused or the install fails
   */
  Optional<String> install( String id, byte[] definition, String user, boolean replace ) throws IOException;

  /**
   * Removes the dataset (to the trash), with what it published, unless reports still use that: data-access's own rule.
   *
   * @return the reports that use it, nothing removed then; empty when it was removed
   */
  List<String> delete( String id ) throws IOException;
}
