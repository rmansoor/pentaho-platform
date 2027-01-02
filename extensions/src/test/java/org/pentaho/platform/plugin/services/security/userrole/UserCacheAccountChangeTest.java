/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.security.userrole;

import org.pentaho.platform.api.engine.security.userroledao.UserCaches;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import javax.cache.Cache;
import java.util.AbstractMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The platform's user cache (600 s) and an account change, made on this server or reported from another cluster
 * node: the next sign-in must see the account as it is now.
 */
@SuppressWarnings( "unchecked" )
public class UserCacheAccountChangeTest {

  private final Map<String, UserDetails> entries = new ConcurrentHashMap<>();

  /** The user store: what the delegate answers now. */
  private final AtomicReference<UserDetails> stored = new AtomicReference<>();

  private PentahoJCacheBasedUserCache userCache;

  private PentahoCachingUserDetailsService service;

  private Runnable duringLoad = () -> { };

  @Before
  public void setUp() {
    Cache<String, UserDetails> jcache = mock( Cache.class );
    when( jcache.get( anyString() ) ).thenAnswer( i -> entries.get( i.<String>getArgument( 0 ) ) );
    doAnswer( i -> entries.put( i.getArgument( 0 ), i.getArgument( 1 ) ) ).when( jcache ).put( anyString(), any() );
    when( jcache.remove( anyString() ) ).thenAnswer( i -> entries.remove( i.<String>getArgument( 0 ) ) != null );
    doAnswer( i -> {
      entries.clear();
      return null;
    } ).when( jcache ).clear();
    when( jcache.iterator() ).thenAnswer( i -> {
      Iterator<Map.Entry<String, UserDetails>> it = entries.entrySet().iterator();
      return new Iterator<Cache.Entry<String, UserDetails>>() {
        @Override
        public boolean hasNext() {
          return it.hasNext();
        }

        @Override
        public Cache.Entry<String, UserDetails> next() {
          Map.Entry<String, UserDetails> e = new AbstractMap.SimpleEntry<>( it.next() );
          Cache.Entry<String, UserDetails> entry = mock( Cache.Entry.class );
          when( entry.getKey() ).thenReturn( e.getKey() );
          when( entry.getValue() ).thenReturn( e.getValue() );
          return entry;
        }
      };
    } );
    userCache = new PentahoJCacheBasedUserCache( jcache, true );

    UserDetailsService store = name -> {
      duringLoad.run();
      UserDetails u = stored.get();
      if ( u == null ) {
        throw new UsernameNotFoundException( name );
      }
      return u;
    };
    ITenantedPrincipleNameResolver names = mock( ITenantedPrincipleNameResolver.class );
    when( names.getPrincipleId( any(), anyString() ) ).thenAnswer( i -> i.getArgument( 1 ) + "-/pentaho/tenant0" );
    service = new PentahoCachingUserDetailsService( store, names );
    service.setUserCache( userCache );
  }

  private static UserDetails suzy( String password, String... roles ) {
    return new User( "suzy", password, true, true, true, true,
      java.util.Arrays.stream( roles ).map( SimpleGrantedAuthority::new ).toList() );
  }

  private static List<String> roles( UserDetails u ) {
    return u.getAuthorities().stream().map( a -> a.getAuthority() ).sorted().toList();
  }

  @Test
  public void aUserRemovedElsewhereCannotSignInOnceTheChangeIsReported() {
    stored.set( suzy( "pw", "Authenticated" ) );
    service.loadUserByUsername( "suzy" );
    stored.set( null ); // removed, on another node: this server's cache still has her

    UserCaches.forget( "suzy-/pentaho/tenant0" ); // as the repository reports it

    try {
      service.loadUserByUsername( "suzy" );
      fail( "a removed user signed in" );
    } catch ( UsernameNotFoundException expected ) {
      // refused
    }
  }

  @Test
  public void aPasswordAndRolesChangedElsewhereApplyOnceTheChangeIsReported() {
    stored.set( suzy( "old", "Authenticated", "Finance" ) );
    service.loadUserByUsername( "suzy" );
    stored.set( suzy( "new", "Authenticated" ) );

    UserCaches.forget( "suzy-/pentaho/tenant0" );

    UserDetails now = service.loadUserByUsername( "suzy" );
    assertEquals( "new", now.getPassword() );
    assertEquals( List.of( "Authenticated" ), roles( now ) );
  }

  @Test
  public void aUserCreatedAfterAFailedSignInCanSignInOnceTheChangeIsReported() {
    try {
      service.loadUserByUsername( "suzy" ); // not there yet: "not found" is cached
      fail();
    } catch ( UsernameNotFoundException expected ) {
      // not yet
    }
    stored.set( suzy( "pw", "Authenticated" ) ); // created on another node

    UserCaches.forget( "suzy-/pentaho/tenant0" );

    assertEquals( "pw", service.loadUserByUsername( "suzy" ).getPassword() );
  }

  @Test
  public void aLoadThatRacedAChangeIsNotKept() {
    stored.set( suzy( "old", "Authenticated", "Finance" ) );
    // the change lands while the old account is being read
    duringLoad = () -> {
      duringLoad = () -> { };
      UserCaches.forget( "suzy" );
    };
    service.loadUserByUsername( "suzy" );
    stored.set( suzy( "new", "Authenticated" ) );

    assertEquals( "the old account was not cached", "new", service.loadUserByUsername( "suzy" ).getPassword() );
  }

  @Test
  public void forgettingEveryoneClearsTheCache() {
    stored.set( suzy( "old", "Authenticated" ) );
    service.loadUserByUsername( "suzy" );
    stored.set( suzy( "new", "Authenticated" ) );

    UserCaches.forgetAll();

    assertEquals( "new", service.loadUserByUsername( "suzy" ).getPassword() );
  }
}
