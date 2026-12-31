/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.secrets;

import org.pentaho.platform.api.data.IConnectorSecrets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.data.IConnectorDialect;
import com.crosswalkdata.platform.secrets.ServerSecrets;

/**
 * The secrets of a connector connection (CWBA-620): the password and every setting its connector marks secret. They are
 * stored encrypted with the server's key ({@link ServerSecrets}), bound to the connection's secrets id and the
 * setting's name, so they never reach the repository, a URL or an export in clear. They are decrypted only to connect.
 *
 * <p>Saving follows the rules of the console's connection editors: a secret left empty (or sent back as stored) keeps the
 * saved one, but only while the connection still goes to the same place as the same user; otherwise it has to be typed
 * again, so a saved password can't be sent to another host.
 */
public final class ConnectorSecrets {

  /** The attribute with the random id a connection's secrets are bound to. Not a secret. */
  public static final String SECRETS_ID = IConnectorSecrets.SECRETS_ID;

  /** The secret that is the connection's password field. */
  public static final String PASSWORD = IConnectorSecrets.PASSWORD;

  private ConnectorSecrets() {
  }

  /** Whether a value is one the server encrypted. */
  public static boolean isSealed( String value ) {
    return ServerSecrets.isSealed( value );
  }

  /** A secret as the connection holds it: the password field or the attribute of that name. */
  public static String stored( IDatabaseConnection connection, String name ) {
    if ( PASSWORD.equals( name ) ) {
      return connection.getPassword();
    }
    Map<String, String> attributes = connection.getAttributes();
    return attributes == null ? null : attributes.get( name );
  }

  private static void store( IDatabaseConnection connection, String name, String value ) {
    if ( PASSWORD.equals( name ) ) {
      connection.setPassword( value );
    } else {
      attributes( connection ).put( name, value );
    }
  }

  private static Map<String, String> attributes( IDatabaseConnection connection ) {
    if ( connection.getAttributes() == null ) {
      connection.setAttributes( new HashMap<>() );
    }
    return connection.getAttributes();
  }

  /**
   * A secret in clear, to connect: a stored value is decrypted with the connection's secrets id; a value that was typed
   * and not saved yet (such as in a connection test) is as it is.
   *
   * @throws ServerSecrets.Unreadable when a stored value can't be decrypted
   */
  public static String reveal( IDatabaseConnection connection, String name ) {
    String value = stored( connection, name );
    if ( !isSealed( value ) ) {
      return value;
    }
    String id = connection.getAttributes() == null ? null : connection.getAttributes().get( SECRETS_ID );
    if ( id == null || id.isBlank() ) {
      throw new IllegalStateException( "The connection's secrets can't be read; enter them again" );
    }
    return ServerSecrets.server().unseal( value, context( id, name ) );
  }

  private static String context( String secretsId, String name ) {
    return "connector/" + secretsId + "/" + name;
  }

  /**
   * Makes {@code incoming} ready to be stored: typed secrets are encrypted, empty ones keep the saved value where that is
   * allowed. Called by the repository before it writes a connector connection.
   *
   * @param saved the connection as stored now, or null for a new one
   * @throws IConnectorSecrets.Refused when a saved secret would go elsewhere, or a value is encrypted but isn't the one saved
   */
  public static void beforeSave( IConnectorDialect dialect, IDatabaseConnection incoming, IDatabaseConnection saved ) {
    String savedId = saved == null || saved.getAttributes() == null ? null : saved.getAttributes().get( SECRETS_ID );
    boolean hasSaved = savedId != null && !savedId.isBlank();
    String id = hasSaved ? savedId : UUID.randomUUID().toString();
    // Never the id a client sent: secrets are bound to the connection they were saved for
    attributes( incoming ).put( SECRETS_ID, id );
    Boolean same = null;
    for ( String name : dialect.secretProperties() ) {
      String value = stored( incoming, name );
      String old = hasSaved ? stored( saved, name ) : null;
      if ( value != null && !value.isEmpty() && !isSealed( value ) ) {
        store( incoming, name, ServerSecrets.server().seal( value, context( id, name ) ) );
        continue;
      }
      if ( !isSealed( old ) ) {
        if ( isSealed( value ) ) {
          throw new IConnectorSecrets.Refused( "The value sent for " + name + " isn't one this connection saved; type it again" );
        }
        store( incoming, name, "" );
        continue;
      }
      if ( isSealed( value ) && !value.equals( old ) ) {
        throw new IConnectorSecrets.Refused( "The value sent for " + name + " isn't one this connection saved; type it again" );
      }
      if ( same == null ) {
        same = sameDestination( dialect, incoming, saved );
      }
      if ( !same ) {
        throw new IConnectorSecrets.Refused( "The connection now goes elsewhere or signs in as someone else: type " + name + " again" );
      }
      store( incoming, name, old );
    }
  }

  /** Whether both are connections of the same connector with the same non-secret settings. */
  public static boolean sameDestination( IConnectorDialect dialect, IDatabaseConnection a, IDatabaseConnection b ) {
    if ( a.getDatabaseType() == null || b.getDatabaseType() == null
      || !Objects.equals( a.getDatabaseType().getShortName(), b.getDatabaseType().getShortName() ) ) {
      return false;
    }
    try {
      return dialect.settings( a ).equals( dialect.settings( b ) );
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  /** {@link IConnectorSecrets} for the platform's lookups, registered in pentahoObjects.spring.xml. */
  public static final class Provider implements IConnectorSecrets {
    @Override
    public boolean isSealed( String value ) {
      return ConnectorSecrets.isSealed( value );
    }

    @Override
    public String stored( IDatabaseConnection connection, String name ) {
      return ConnectorSecrets.stored( connection, name );
    }

    @Override
    public String reveal( IDatabaseConnection connection, String name ) {
      return ConnectorSecrets.reveal( connection, name );
    }

    @Override
    public void beforeSave( IConnectorDialect dialect, IDatabaseConnection incoming, IDatabaseConnection saved ) {
      ConnectorSecrets.beforeSave( dialect, incoming, saved );
    }

    @Override
    public boolean sameDestination( IConnectorDialect dialect, IDatabaseConnection a, IDatabaseConnection b ) {
      return ConnectorSecrets.sameDestination( dialect, a, b );
    }
  }
}
