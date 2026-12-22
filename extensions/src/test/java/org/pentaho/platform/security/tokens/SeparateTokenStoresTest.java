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

package org.pentaho.platform.security.tokens;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/** Two kinds of token kept apart (CWBA-565): helix-sso's and the Plugin Manager's. */
public class SeparateTokenStoresTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  /** Tokens in memory. */
  static final class Memory implements AccessTokenPersistence {
    final List<AccessToken> saved = new ArrayList<>();

    @Override
    public List<AccessToken> loadAll() {
      return new ArrayList<>( saved );
    }

    @Override
    public void save( AccessToken token ) {
      saved.removeIf( t -> t.getId().equals( token.getId() ) );
      saved.add( token );
    }

    @Override
    public void delete( String id ) {
      saved.removeIf( t -> t.getId().equals( id ) );
    }
  }

  @Test
  public void aTokenOfOneStoreIsRefusedByTheOther() throws Exception {
    Memory shared = new Memory(); // even if both kept their records in one place
    AccessTokenStore sso = new AccessTokenStore( shared, "hlx_" );
    AccessTokenStore plugins = new AccessTokenStore( shared, "hpm_" );

    AccessTokenStore.Created forSso = sso.create( "admin", "laptop", Duration.ofDays( 1 ) );
    AccessTokenStore.Created forPlugins = plugins.create( "deploy-bot", "ci", Duration.ofDays( 1 ) );
    assertTrue( forSso.secret.startsWith( "hlx_" ) );
    assertTrue( forPlugins.secret.startsWith( "hpm_" ) );

    assertNotNull( sso.authenticate( "admin", forSso.secret ) );
    assertNotNull( plugins.authenticate( "deploy-bot", forPlugins.secret ) );
    assertNull( plugins.authenticate( "admin", forSso.secret ) );
    assertNull( sso.authenticate( "deploy-bot", forPlugins.secret ) );
    // the same secret with the other prefix is not a token either
    assertNull( sso.authenticate( "deploy-bot", "hlx_" + forPlugins.secret.substring( 4 ) ) );
  }

  @Test
  public void aRecordSealedWithOneKeyDoesNotHoldUnderTheOther() throws Exception {
    RecordSeal ssoSeal = new RecordSeal( RecordSeal.keyFile( tmp.getRoot().toPath().resolve( "helix-sso/record.key" ) ) );
    RecordSeal pmSeal = new RecordSeal( RecordSeal.keyFile( tmp.getRoot().toPath().resolve( ".plugin-manager/record.key" ) ) );
    AccessToken token = new AccessToken( "abc", "deploy-bot", "ci", "hash", java.time.Instant.EPOCH,
      java.time.Instant.EPOCH.plusSeconds( 60 ), null );

    DataNode sealedForPlugins = pmSeal.seal( RepositoryAccessTokenPersistence.toNode( token ) );
    assertTrue( pmSeal.holds( sealedForPlugins ) );
    assertFalse( ssoSeal.holds( sealedForPlugins ) );
    DataNode sealedForSso = ssoSeal.seal( RepositoryAccessTokenPersistence.toNode( token ) );
    assertFalse( pmSeal.holds( sealedForSso ) );
  }

  @Test
  public void theTokensFolderMustBeUnderEtc() {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    SystemRunner system = new SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        return work.call();
      }
    };
    RecordSeal seal = new RecordSeal( () -> new byte[ 32 ] );
    for ( String bad : new String[] { "/public/tokens", "/etc", "/etc/", "/etc/x/../../public", null } ) {
      assertThrows( bad, IllegalArgumentException.class, () -> new RepositoryAccessTokenPersistence( bad, () -> repo, system, seal ) );
    }
    new RepositoryAccessTokenPersistence( "/etc/plugin-manager/tokens", () -> repo, system, seal );
  }

  @Test
  public void aPrefixIsAFewLettersAndAnUnderscore() {
    for ( String bad : new String[] { "", "hlx", "HPM_", "h_", "a-b_", null } ) {
      assertThrows( String.valueOf( bad ), IllegalArgumentException.class, () -> new AccessTokenStore( new Memory(), bad ) );
    }
    assertEquals( "hpm_", new AccessTokenStore( new Memory(), "hpm_" ).prefix() );
  }
}
