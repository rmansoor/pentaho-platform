/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.plugin.services.security.userrole;

import net.sf.ehcache.Cache;
import net.sf.ehcache.CacheManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.beans.factory.config.PropertyPlaceholderConfigurer;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collections;
import java.util.Properties;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PentahoEhCacheBasedUserCacheWiringTest {

  private static final String CONTEXT =
    "org/pentaho/platform/plugin/services/security/userrole/PentahoEhCacheBasedUserCacheWiringTest-context.xml";

  private CacheManager manager;

  @Before
  public void setUp() {
    manager = CacheManager.create();
    if ( !manager.cacheExists( "userCache" ) ) {
      manager.addCache( new Cache( "userCache", 100, false, false, 60, 60 ) );
    }
  }

  @After
  public void tearDown() {
    CacheManager.getInstance().shutdown();
  }

  private GenericApplicationContext load( String cacheName ) {
    GenericApplicationContext ctx = new GenericApplicationContext();
    Properties props = new Properties();
    props.setProperty( "cacheName", cacheName );
    PropertyPlaceholderConfigurer ppc = new PropertyPlaceholderConfigurer();
    ppc.setProperties( props );
    ctx.addBeanFactoryPostProcessor( ppc );
    new XmlBeanDefinitionReader( ctx ).loadBeanDefinitions( new ClassPathResource( CONTEXT ) );
    ctx.refresh();
    return ctx;
  }

  private static UserDetails user( String name ) {
    return new User( name, "pw", Collections.emptyList() );
  }

  @Test
  public void testBeanUsesSharedUserCache() {
    try ( GenericApplicationContext ctx = load( "userCache" ) ) {
      PentahoEhCacheBasedUserCache bean = ctx.getBean( PentahoEhCacheBasedUserCache.class );
      assertSame( CacheManager.create().getCache( "userCache" ), bean.getCache() );
      assertTrue( bean.isCaseSensitive() );
    }
  }

  @Test
  public void testMissingCacheFailsStartup() {
    try ( GenericApplicationContext ctx = load( "noSuchCache" ) ) {
      fail( "startup should fail" );
    } catch ( BeanCreationException e ) {
      assertTrue( String.valueOf( e.getMostSpecificCause().getMessage() ).contains( "userCache" ) );
    }
  }

  @Test
  public void testCaseInsensitiveHit() {
    PentahoEhCacheBasedUserCache c = new PentahoEhCacheBasedUserCache();
    c.setCache( manager.getCache( "userCache" ) );
    c.setCaseSensitive( false );
    UserDetails u = user( "Admin" );
    c.putUserInCache( u );
    assertSame( u, c.getUserFromCache( "admin" ) );
    assertSame( u, c.getUserFromCache( "ADMIN" ) );
  }

  @Test
  public void testCaseSensitiveMiss() {
    PentahoEhCacheBasedUserCache c = new PentahoEhCacheBasedUserCache();
    c.setCache( manager.getCache( "userCache" ) );
    c.setCaseSensitive( true );
    UserDetails u = user( "Admin" );
    c.putUserInCache( u );
    assertNull( c.getUserFromCache( "admin" ) );
    assertSame( u, c.getUserFromCache( "Admin" ) );
  }

  @Test
  public void testMissReturnsNull() {
    PentahoEhCacheBasedUserCache c = new PentahoEhCacheBasedUserCache();
    c.setCache( manager.getCache( "userCache" ) );
    assertNull( c.getUserFromCache( "nobody" ) );
  }

  @Test
  public void testRemove() {
    PentahoEhCacheBasedUserCache c = new PentahoEhCacheBasedUserCache();
    c.setCache( manager.getCache( "userCache" ) );
    c.putUserInCache( user( "Bob" ) );
    assertNotNull( c.getUserFromCache( "BOB" ) );
    c.removeUserFromCache( "BOB" );
    assertNull( c.getUserFromCache( "bob" ) );
  }
}
