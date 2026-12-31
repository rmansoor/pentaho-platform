/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package org.pentaho.platform.api.data;

import org.pentaho.database.model.IDatabaseConnection;

/**
 * The secrets of connector connections (CWBA-620): the settings a connector marks secret are stored encrypted, never
 * returned, and kept when an edit sends them back blank.
 *
 * <p>The platform provides it as an object of this type. A caller that finds none must refuse to save or open the
 * connection (fail closed): {@link IllegalStateException}.</p>
 */
public interface IConnectorSecrets {

  /** The connection attribute that names the connection's secrets. */
  String SECRETS_ID = "HELIX_SECRETS_ID";

  /** The name under which the connection's password field counts as a secret. */
  String PASSWORD = "password";

  /** Thrown when a connection can't be saved as sent; the message names settings, never values. */
  class Refused extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    public Refused( String message ) {
      super( message );
    }
  }

  /** Whether a value is one the server encrypted. */
  boolean isSealed( String value );

  /** The stored (encrypted) value of secret {@code name} of the connection, or null. */
  String stored( IDatabaseConnection connection, String name );

  /** The decrypted value of secret {@code name}. Never log it. */
  String reveal( IDatabaseConnection connection, String name );

  /**
   * Prepares {@code incoming} for saving over {@code saved} (null for a new connection): encrypts new secrets, keeps
   * the saved ones that were sent back blank, and refuses ({@link Refused}) what can't be saved.
   */
  void beforeSave( IConnectorDialect dialect, IDatabaseConnection incoming, IDatabaseConnection saved );

  /** Whether the two connections go to the same place as the same account, so a saved secret may be kept. */
  boolean sameDestination( IConnectorDialect dialect, IDatabaseConnection a, IDatabaseConnection b );
}
