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

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenPersistence;
import org.pentaho.platform.security.tokens.AccessTokenStore;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Tokens for scripts on the Plugin Manager's API (CWBA-565). */
public class PluginManagerTokensResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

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

  private final AccessTokenStore store = new AccessTokenStore( new Memory(), "hpm_" );

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  PluginManagerV1Resource resource( boolean managePlugins ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return scriptCaller() || managePlugins;
      }

      @Override
      protected String user() {
        return scriptCaller() ? "script:deploy-bot" : "admin";
      }

      @Override
      protected AccessTokenStore tokens() {
        return store;
      }
    };
  }

  static void signInAsScript() {
    UsernamePasswordAuthenticationToken a = UsernamePasswordAuthenticationToken.authenticated( "script:deploy-bot", null,
      List.of( new SimpleGrantedAuthority( "Authenticated" ) ) );
    a.setDetails( Map.of( ScopedSignIn.DETAIL_SCOPE, ScopedSignIn.PLUGIN_MANAGER ) );
    SecurityContextHolder.getContext().setAuthentication( a );
  }

  @Test
  public void anAdministratorMakesListsAndRevokesTokensAndSeesTheSecretOnce() throws Exception {
    PluginManagerV1Resource r = resource( true );
    Response made = r.createToken( "{\"account\":\"deploy-bot\",\"name\":\"CI\",\"validDays\":90}" );
    assertEquals( 200, made.getStatus() );
    JsonNode token = JSON.readTree( (String) made.getEntity() );
    assertTrue( token.path( "secret" ).asText().startsWith( "hpm_" ) );
    assertEquals( "deploy-bot", token.path( "account" ).asText() );
    assertNotNull( store.authenticate( "deploy-bot", token.path( "secret" ).asText() ) );

    JsonNode list = JSON.readTree( (String) r.listTokens().getEntity() );
    assertEquals( 1, list.path( "tokens" ).size() );
    assertFalse( "never the secret again", list.toString().contains( token.path( "secret" ).asText() ) );
    assertFalse( list.toString().contains( "hash" ) );

    assertEquals( 204, r.revokeToken( token.path( "id" ).asText() ).getStatus() );
    assertNull( store.authenticate( "deploy-bot", token.path( "secret" ).asText() ) );
    assertEquals( 404, r.revokeToken( token.path( "id" ).asText() ).getStatus() );
  }

  @Test
  public void aTokenNeedsAnAccountANameAndAnExpiryOfAtMostAYear() {
    PluginManagerV1Resource r = resource( true );
    for ( String bad : new String[] {
      "{\"account\":\"Deploy\",\"name\":\"CI\",\"validDays\":90}",
      "{\"account\":\"script:x\",\"name\":\"CI\",\"validDays\":90}",
      "{\"account\":\"deploy-bot\",\"name\":\"\",\"validDays\":90}",
      "{\"account\":\"deploy-bot\",\"name\":\"CI\"}",
      "{\"account\":\"deploy-bot\",\"name\":\"CI\",\"validDays\":367}",
      "not json" } ) {
      assertEquals( bad, 422, r.createToken( bad ).getStatus() );
    }
    assertEquals( 200, r.createToken( "{\"account\":\"deploy-bot\",\"name\":\"CI\",\"validDays\":366}" ).getStatus() );
  }

  @Test
  public void withoutManagePluginsThereAreNoTokens() {
    PluginManagerV1Resource r = resource( false );
    assertEquals( 403, r.listTokens().getStatus() );
    assertEquals( 403, r.createToken( "{\"account\":\"deploy-bot\",\"name\":\"CI\",\"validDays\":9}" ).getStatus() );
    assertEquals( 403, r.revokeToken( "x" ).getStatus() );
  }

  @Test
  public void aScriptManagesPluginsButNotTokensNorTheSignInCheck() {
    signInAsScript();
    PluginManagerV1Resource r = resource( false );
    assertTrue( r.allowed() );
    assertEquals( 403, r.listTokens().getStatus() );
    assertEquals( 403, r.createToken( "{\"account\":\"other\",\"name\":\"CI\",\"validDays\":9}" ).getStatus() );
    assertEquals( 403, r.revokeToken( "x" ).getStatus() );
    assertEquals( 403, r.signInCheck( "{\"user\":\"admin\",\"password\":\"x\"}" ).getStatus() );
  }
}
