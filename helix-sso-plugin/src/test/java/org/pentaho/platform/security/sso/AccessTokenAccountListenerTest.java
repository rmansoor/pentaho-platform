/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.security.UserAccountChanges;
import com.crosswalkdata.platform.security.tokens.AccessTokenStore;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A user's access tokens end with the account: when any user is removed (local or SSO), or an account is created
 * under a name, the tokens kept for that name are revoked. The listener is the one the plugin's Spring file publishes.
 */
public class AccessTokenAccountListenerTest {

  private static final String LISTENER_TYPE = IUserAccountListener.class.getName();

  private final FederatedUserStoreTest.MutableClock clock = new FederatedUserStoreTest.MutableClock();
  private final InMemoryTokens saved = new InMemoryTokens();
  private final AccessTokenStore store = new AccessTokenStore( saved, clock, new SecureRandom() );
  private final Map<String, UserDetails> users = new HashMap<>();
  private final AccessTokenAuthenticationProvider provider = new AccessTokenAuthenticationProvider( store, name -> {
    UserDetails u = users.get( name );
    if ( u == null ) {
      throw new UsernameNotFoundException( name );
    }
    return u;
  }, name -> null, () -> new AccessTokenAuthenticationProvider.ApiRequest() {
    @Override
    public boolean basic() {
      return true;
    }

    @Override
    public String address() {
      return "10.0.0.9";
    }
  }, clock );
  private IPentahoObjectRegistration registration;

  @Before
  public void setUp() throws Exception {
    UserAccountChanges.useCountFile( Files.createTempDirectory( "account-changes" ).resolve( "count" ) );
    registration = PentahoSystem.registerObject( publishedListener( store ) );
  }

  @After
  public void tearDown() {
    if ( registration != null ) {
      registration.remove();
    }
    UserAccountChanges.useCountFile( null );
  }

  private static UserDetails local( String name ) {
    return User.withUsername( name ).password( "{bcrypt}x" ).authorities( "Authenticated" ).build();
  }

  private boolean signsIn( String user, String secret ) {
    try {
      return provider.authenticate( new UsernamePasswordAuthenticationToken( user, secret ) ) != null;
    } catch ( BadCredentialsException e ) {
      return false;
    }
  }

  @Test
  public void aRemovedLocalUsersTokenDoesNotWorkForANewUserWithTheSameName() throws Exception {
    users.put( "bob", local( "bob" ) );
    String secret = store.create( "bob", "Spoon", Duration.ofDays( 30 ) ).secret; // a local user: no binding
    assertTrue( signsIn( "bob", secret ) );

    users.remove( "bob" );
    UserAccountChanges.changed( "bob", Change.REMOVED );
    users.put( "bob", local( "bob" ) );
    UserAccountChanges.changed( "bob", Change.CREATED );

    assertTrue( !signsIn( "bob", secret ) );
    assertEquals( List.of(), store.tokensOf( "bob" ) );
    assertTrue( saved.saved.isEmpty() );
  }

  @Test
  public void removingAUserRevokesOnlyThatUsersTokens() throws Exception {
    users.put( "bob", local( "bob" ) );
    users.put( "carol", local( "carol" ) );
    store.create( "bob", "Spoon", Duration.ofDays( 30 ) );
    store.create( "bob", "Kitchen", Duration.ofDays( 30 ) );
    String carols = store.create( "carol", "Spoon", Duration.ofDays( 30 ) ).secret;

    UserAccountChanges.changed( "bob", Change.REMOVED );

    assertEquals( List.of(), store.tokensOf( "bob" ) );
    assertEquals( 1, store.tokensOf( "carol" ).size() );
    assertTrue( signsIn( "carol", carols ) );
  }

  @Test
  public void aNewAccountStartsWithoutTokensEvenWhenTheRemovalWasNotHeard() throws Exception {
    users.put( "bob", local( "bob" ) );
    String secret = store.create( "bob", "Spoon", Duration.ofDays( 30 ) ).secret;
    // removed while nothing was listening, then created again
    UserAccountChanges.changed( "bob", Change.CREATED );
    assertTrue( !signsIn( "bob", secret ) );
  }

  @Test
  public void otherChangesKeepTheTokens() throws Exception {
    users.put( "bob", local( "bob" ) );
    String secret = store.create( "bob", "Spoon", Duration.ofDays( 30 ) ).secret;
    UserAccountChanges.changed( "bob", Change.PASSWORD_SET );
    UserAccountChanges.changed( "bob", Change.ROLES_CHANGED );
    assertTrue( signsIn( "bob", secret ) );
  }

  /** The IUserAccountListener the plugin's Spring file publishes, built with the token store as the file does. */
  static IUserAccountListener publishedListener( AccessTokenStore store ) throws Exception {
    var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
      .parse( Path.of( "src/main/plugin/plugin.spring.xml" ).toFile() );
    NodeList beans = doc.getElementsByTagName( "bean" );
    for ( int i = 0; i < beans.getLength(); i++ ) {
      Element bean = (Element) beans.item( i );
      NodeList publishes = bean.getElementsByTagName( "pen:publish" );
      for ( int j = 0; j < publishes.getLength(); j++ ) {
        Element publish = (Element) publishes.item( j );
        if ( publish.getParentNode() == bean && LISTENER_TYPE.equals( publish.getAttribute( "as-type" ) ) ) {
          NodeList args = bean.getElementsByTagName( "constructor-arg" );
          assertEquals( "the listener is built with the token store", 1, args.getLength() );
          assertEquals( "accessTokenStore", ( (Element) args.item( 0 ) ).getAttribute( "ref" ) );
          Class<?> type = Class.forName( bean.getAttribute( "class" ) );
          Object listener = type.getConstructor( AccessTokenStore.class ).newInstance( store );
          assertNotNull( listener );
          return (IUserAccountListener) listener;
        }
      }
    }
    fail( "plugin.spring.xml publishes no " + LISTENER_TYPE );
    return null;
  }
}
