/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/


package org.pentaho.platform.plugin.services.metadata;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.repository.DomainAlreadyExistsException;
import org.pentaho.metadata.repository.DomainStorageException;
import org.pentaho.metadata.util.XmiParser;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.repository2.unified.IAclNodeHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.unified.DataSourceFileRefusedException;
import org.pentaho.test.platform.repository2.unified.MockUnifiedRepository;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.pentaho.platform.api.repository2.unified.RepositoryFilePermission.READ;
import static org.pentaho.platform.api.repository2.unified.RepositoryFilePermission.WRITE;
import static org.pentaho.test.platform.repository2.unified.MockUnifiedRepository.everyone;

/**
 * The list of domains is shared by all sessions: it always has every domain, and each user gets the ones they may read.
 * "open" has no permission list, "kept" can be read by ann only.
 */
public class SharedDomainListTest {
  private static final String SYSTEM = "__root__";
  private static final Set<String> BOTH = new HashSet<>( Arrays.asList( "open", "kept" ) );
  private static final Set<String> OPEN = Collections.singleton( "open" );

  private static int priority;
  private MockUnifiedRepository files;
  private Lists lists;
  private PentahoMetadataDomainRepository repo;
  private SessionCachingMetadataDomainRepository cached;

  /** Permission lists by file: names of those who can read it. */
  private static class Lists implements IAclNodeHelper {
    final Map<Serializable, RepositoryFileAcl> byFile = new ConcurrentHashMap<>();

    @Override public boolean canAccess( RepositoryFile file, EnumSet<RepositoryFilePermission> permissions ) {
      if ( file == null ) {
        return false;
      }
      RepositoryFileAcl acl = byFile.get( file.getId() );
      return acl == null || SYSTEM.equals( user() ) || acl.getAces().stream().anyMatch(
        a -> a.getSid().getName().equals( user() ) && a.getPermissions().containsAll( permissions ) );
    }

    @Override public RepositoryFileAcl getAclFor( RepositoryFile file ) {
      return byFile.get( file.getId() );
    }

    @Override public void setAclFor( RepositoryFile file, RepositoryFileAcl acl ) {
      if ( acl == null ) {
        byFile.remove( file.getId() );
      } else {
        byFile.put( file.getId(), acl );
      }
    }

    @Override public void removeAclFor( RepositoryFile file ) {
      setAclFor( file, null );
    }
  }

  private static String user() {
    return PentahoSessionHolder.getSession().getName();
  }

  private static void as( String name ) {
    PentahoSessionHolder.setSession( new StandaloneSession( name, name ) );
  }

  /** Those named may read and change the domain. */
  private static RepositoryFileAcl list( String... names ) {
    RepositoryFileAcl.Builder b = new RepositoryFileAcl.Builder( SYSTEM );
    for ( String n : names ) {
      b.ace( n, RepositoryFileSid.Type.USER, READ, WRITE );
    }
    return b.build();
  }

  /** Those named may only read the domain. */
  private static RepositoryFileAcl readers( String... names ) {
    RepositoryFileAcl.Builder b = new RepositoryFileAcl.Builder( SYSTEM );
    for ( String n : names ) {
      b.ace( n, RepositoryFileSid.Type.USER, READ );
    }
    return b.build();
  }

  private static InputStream text( String s ) {
    return new ByteArrayInputStream( s.getBytes() );
  }

  @BeforeClass
  public static void security() {
    PentahoSystem.registerReference( new SingletonPentahoObjectReference.Builder<>( String.class ).object( SYSTEM )
      .attributes( Collections.singletonMap( "id", "singleTenantAdminUserName" ) ).build() );
    SecurityHelper.setMockInstance( new SecurityHelper() {
      @Override public <T> T runAsSystem( Callable<T> work ) throws Exception {
        var before = PentahoSessionHolder.getSession();
        as( SYSTEM );
        try {
          return work.call();
        } finally {
          PentahoSessionHolder.setSession( before );
        }
      }
    } );
  }

  @AfterClass
  public static void noSecurity() {
    SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
  }

  @Before
  public void setUp() throws Exception {
    as( SYSTEM );
    files = new MockUnifiedRepository( new MockUnifiedRepository.ICurrentUserProvider() {
      @Override public String getUser() {
        return user();
      }

      @Override public List<String> getRoles() {
        return new ArrayList<>( Collections.singletonList( "__everyone__" ) );
      }
    } ) {
      @Override public Map<String, Serializable> getFileMetadata( Serializable id ) {
        return new HashMap<>( super.getFileMetadata( id ) ); // the server's can be changed, too
      }
    };
    files.createFolder( files.getFile( "/etc" ).getId(), new RepositoryFile.Builder( "metadata" ).folder( true ).build(),
      new RepositoryFileAcl.Builder( MockUnifiedRepository.root() ).ace( everyone(), READ, WRITE ).build(), null );
    PentahoSystem.registerReference( new SingletonPentahoObjectReference.Builder<>( IUnifiedRepository.class )
      .object( files ).priority( ++priority ).build(), IUnifiedRepository.class ); // the file streams look it up
    lists = new Lists();
    restart();
    repo.storeDomain( text( "open 1" ), "open", false );
    repo.storeDomain( text( "kept 1" ), "kept", false, list( "ann" ) );
    repo.addLocalizationFile( "kept", "de", text( "a=b" ), false );
  }

  @After
  public void tearDown() {
    PentahoSessionHolder.removeSession();
  }

  /** A repository that has read nothing yet, as after a start. */
  private void restart() throws Exception {
    PentahoMetadataDomainRepository.forget( files );
    repo = newRepository();
    Map<Object, Object> cache = new ConcurrentHashMap<>();
    ICacheManager manager = mock( ICacheManager.class );
    when( manager.getFromRegionCache( anyString(), any() ) ).thenAnswer( i -> cache.get( i.getArgument( 1 ) ) );
    when( manager.getAllKeysFromRegionCache( anyString() ) ).thenAnswer( i -> new HashSet<>( cache.keySet() ) );
    org.mockito.Mockito.doAnswer( i -> cache.put( i.getArgument( 1 ), i.getArgument( 2 ) ) ).when( manager )
      .putInRegionCache( anyString(), any(), any() );
    org.mockito.Mockito.doAnswer( i -> cache.remove( i.getArgument( 1 ) ) ).when( manager )
      .removeFromRegionCache( anyString(), any() );
    cached = new SessionCachingMetadataDomainRepository( repo, manager, true, 1 );
  }

  private PentahoMetadataDomainRepository newRepository() throws Exception {
    XmiParser parser = mock( XmiParser.class );
    when( parser.parseXmi( any( InputStream.class ) ) ).thenAnswer( i -> {
      Domain d = new Domain();
      d.setLocales( new ArrayList<>() );
      d.addLogicalModel( new LogicalModel() );
      d.getLogicalModels().get( 0 ).setId( "m" );
      return d;
    } );
    when( parser.generateXmi( any( Domain.class ) ) ).thenReturn( "generated" );
    return new PentahoMetadataDomainRepository( files, null, parser, null ) {
      @Override protected synchronized IAclNodeHelper getAclHelper() {
        return lists;
      }
    };
  }

  private String stored( String id ) {
    as( SYSTEM );
    Serializable file = repo.getMetadataRepositoryFile( id ).getId();
    return file + " " + files.getDataForRead( file, SimpleRepositoryFileData.class ).getInputStream(); // a new one with each store
  }

  /** Everything that hands out a domain, for somebody who may read "open" only. */
  private void bobSeesOnlyOpen() {
    as( "bob" );
    assertEquals( OPEN, repo.getDomainIds() );
    Set<String> typed = new HashSet<>( repo.getMetadataDomainIds() );
    typed.addAll( repo.getDataSourceWizardDomainIds() );
    assertEquals( OPEN, typed );
    assertNotNull( repo.getDomain( "open" ) );
    assertNull( repo.getDomain( "kept" ) );
    assertTrue( repo.getDomainFilesData( "kept" ).isEmpty() );
    assertEquals( 1, repo.getDomainFilesData( "open" ).size() );
    assertNull( repo.loadAnnotationsXml( "kept" ) );
    assertEquals( OPEN, cached.getDomainIds() );
    assertEquals( OPEN, cached.getDomainIds() ); // from the cache
    assertNull( cached.getDomain( "kept" ) );
    assertTrue( cached.getDomainFilesData( "kept" ).isEmpty() );
    assertNull( cached.loadAnnotationsXml( "kept" ) );
  }

  private void annSeesBoth() {
    as( "ann" );
    assertEquals( BOTH, repo.getDomainIds() );
    assertNotNull( repo.getDomain( "kept" ) );
    assertEquals( 2, repo.getDomainFilesData( "kept" ).size() );
    assertEquals( BOTH, cached.getDomainIds() );
    assertEquals( BOTH, cached.getDomainIds() );
    assertNotNull( cached.getDomain( "kept" ) );
  }

  @Test
  public void whoeverReloadsTheListEveryUserSeesTheirOwn() {
    for ( String who : new String[] { "bob", "ann", SYSTEM } ) {
      as( who );
      repo.reloadDomains();
      bobSeesOnlyOpen();
      annSeesBoth();
      as( who );
      cached.reloadDomains();
      annSeesBoth();
      bobSeesOnlyOpen();
    }
  }

  @Test
  public void whoeverComesFirstAfterAStart() throws Exception {
    restart();
    bobSeesOnlyOpen();
    annSeesBoth();
    restart();
    as( "bob" );
    assertTrue( repo.getDomainFilesData( "kept" ).isEmpty() );
    annSeesBoth();
    restart();
    as( "ann" );
    assertEquals( 2, repo.getDomainFilesData( "kept" ).size() );
  }

  @Test
  public void aSaveByOneUserHidesNothingFromOthers() throws Exception {
    as( "bob" );
    cached.storeDomain( text( "open 2" ), "open", true );
    annSeesBoth();
    bobSeesOnlyOpen();
    as( "bob" );
    cached.removeModel( "open", "m" );
    annSeesBoth();
    bobSeesOnlyOpen();
  }

  @Test
  public void losingAccessChangesNothingForOthers() {
    annSeesBoth();
    lists.setAclFor( repo.getMetadataRepositoryFile( "kept" ), list( "ann", "bob" ) );
    as( "bob" );
    cached.reloadDomains();
    var bob = PentahoSessionHolder.getSession();
    assertEquals( BOTH, cached.getDomainIds() );
    assertNotNull( cached.getDomain( "kept" ) );
    annSeesBoth();
    lists.setAclFor( repo.getMetadataRepositoryFile( "kept" ), list( "ann" ) );
    PentahoSessionHolder.setSession( bob );
    assertNull( cached.getDomain( "kept" ) );
    assertEquals( OPEN, cached.getDomainIds() );
    annSeesBoth();
  }

  @Test
  public void twoUsersAtTheSameTime() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool( 4 );
    try {
      List<Callable<Void>> work = Arrays.asList(
        () -> repeat( "ann", BOTH, false ), () -> repeat( "bob", OPEN, false ),
        () -> repeat( "ann", BOTH, true ), () -> repeat( "bob", OPEN, true ) );
      for ( Future<Void> f : pool.invokeAll( work ) ) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }
  }

  private Void repeat( String who, Set<String> expected, boolean saves ) throws Exception {
    for ( int i = 0; i < 150; i++ ) {
      as( who );
      if ( saves ) {
        cached.storeDomain( text( "open " + i ), "open", true );
      }
      assertEquals( expected, repo.getDomainIds() );
      assertEquals( expected, cached.getDomainIds() );
      assertEquals( expected.contains( "kept" ), !repo.getDomainFilesData( "kept" ).isEmpty() );
    }
    return null;
  }

  @Test
  public void aStoreWithoutAListKeepsTheOneThereIs() throws Exception {
    RepositoryFile file = repo.getMetadataRepositoryFile( "kept" );
    RepositoryFileAcl before = lists.getAclFor( file );
    as( "ann" );
    repo.storeDomain( text( "kept 2" ), "kept", true );
    repo.storeDomain( text( "kept 3" ), "kept", true, null );
    Domain d = new Domain();
    d.setId( "kept" );
    cached.storeDomain( d, true );
    assertEquals( file.getId(), repo.getMetadataRepositoryFile( "kept" ).getId() );
    assertEquals( before, lists.getAclFor( file ) );
    bobSeesOnlyOpen();
    as( "ann" );
    repo.storeDomain( text( "open 2" ), "open", true );
    assertNull( lists.getAclFor( repo.getMetadataRepositoryFile( "open" ) ) );
  }

  @Test
  public void aListIsReplacedOrTakenOffOnPurpose() throws Exception {
    as( SYSTEM );
    repo.storeDomain( text( "kept 2" ), "kept", true, list( "bob" ) );
    as( "bob" );
    assertEquals( BOTH, repo.getDomainIds() );
    as( "ann" );
    assertEquals( OPEN, repo.getDomainIds() );
    as( SYSTEM );
    cached.setAclFor( "kept", null );
    as( "ann" );
    assertEquals( BOTH, repo.getDomainIds() );
  }

  @Test
  public void aDomainThatSomebodyCannotSeeIsNotReplacedNorStoredTwice() throws Exception {
    String before = stored( "kept" );
    int count = files.getChildren( files.getFile( "/etc/metadata" ).getId() ).size();
    as( "bob" );
    for ( String id : new String[] { "kept", "kept.xmi" } ) {
      try {
        repo.storeDomain( text( "other" ), id, true );
        fail( id );
      } catch ( DomainAlreadyExistsException expected ) {
        // refused
      }
    }
    try {
      repo.addLocalizationFile( "kept", "de", text( "a=c" ), true );
      fail( "locale" );
    } catch ( DomainStorageException expected ) {
      // refused
    }
    repo.removeDomain( "kept" );
    assertEquals( before, stored( "kept" ) );
    assertEquals( count, files.getChildren( files.getFile( "/etc/metadata" ).getId() ).size() );
    annSeesBoth();
  }

  @Test
  public void theSameNewDomainFromTwoCallersIsOneFile() throws Exception {
    int count = files.getChildren( files.getFile( "/etc/metadata" ).getId() ).size();
    ExecutorService pool = Executors.newFixedThreadPool( 4 );
    try {
      Callable<Void> store = () -> {
        as( "ann" );
        newRepository().storeDomain( text( "new" ), "new", true ); // some callers make their own
        return null;
      };
      for ( Future<Void> f : pool.invokeAll( Arrays.asList( store, store, store, store ) ) ) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }
    assertEquals( count + 1, files.getChildren( files.getFile( "/etc/metadata" ).getId() ).size() );
  }

  @Test
  public void ofTwoFilesTheOneWithAListCountsAndBothAreRemoved() throws Exception {
    RepositoryFile kept = repo.getMetadataRepositoryFile( "kept" );
    for ( String name : new String[] { "0-first", "zz-last" } ) {
      RepositoryFile copy = files.createFile( files.getFile( "/etc/metadata" ).getId(),
        new RepositoryFile.Builder( name ).build(), new SimpleRepositoryFileData( text( "copy" ), "UTF-8", "text/xml" ), null );
      files.setFileMetadata( copy.getId(), new HashMap<>( files.getFileMetadata( kept.getId() ) ) );
    }
    repo.reloadDomains();
    assertEquals( kept.getId(), repo.getMetadataRepositoryFile( "kept" ).getId() );
    bobSeesOnlyOpen();
    annSeesBoth();
    as( SYSTEM );
    repo.removeDomain( "kept" );
    repo.reloadDomains();
    assertEquals( OPEN, repo.getDomainIds() );
    assertEquals( 1, files.getChildren( files.getFile( "/etc/metadata" ).getId() ).size() );
  }

  @Test
  public void rightAfterAStartADomainCanBeRemoved() throws Exception {
    PentahoMetadataDomainRepository.forget( files );
    as( "ann" );
    newRepository().removeDomain( "kept" );
    assertEquals( OPEN, newRepository().getDomainIds() );
  }

  /** Replacing, changing or removing a domain takes write permission on it; reading doesn't. */
  @Test
  public void readingIsNotChanging() throws Exception {
    lists.setAclFor( repo.getMetadataRepositoryFile( "kept" ), readers( "ann" ) );
    String before = stored( "kept" );
    as( "ann" );
    List<ThrowingRunnable> changes = Arrays.asList(
      () -> repo.storeDomain( text( "kept 2" ), "kept", true ),
      () -> cached.storeDomain( text( "kept 2" ), "kept", true, null ),
      () -> cached.storeDomain( repo.getDomain( "kept" ), true ),
      () -> repo.addLocalizationFile( "kept", "fr", text( "a=c" ), true ),
      () -> repo.storeAnnotationsXml( "kept", "<annotations/>" ),
      () -> cached.removeModel( "kept", "m" ),
      () -> cached.removeDomain( "kept" ),
      () -> repo.checkMayChange( "kept" ) );
    for ( ThrowingRunnable change : changes ) {
      DataSourceFileRefusedException e = assertThrows( DataSourceFileRefusedException.class, change );
      assertTrue( e.getMessage(), e.getMessage().contains( "kept" ) && e.getMessage().contains( "write permission" ) );
    }
    assertEquals( before, stored( "kept" ) );
    annSeesBoth();
    as( "bob" ); // can't read it: nothing changes, and it stays hidden as before
    assertThrows( DomainAlreadyExistsException.class, () -> repo.storeDomain( text( "kept 2" ), "kept", true ) );
    cached.removeDomain( "kept" );
    assertEquals( before, stored( "kept" ) );
    annSeesBoth(); // from the lists kept for the sessions
    as( "bob" );
    repo.checkMayChange( "open" ); // without permissions of its own
    repo.checkMayChange( "new" );
    repo.storeDomain( text( "open 2" ), "open", true );
    lists.setAclFor( repo.getMetadataRepositoryFile( "kept" ), list( "ann" ) );
    as( "ann" );
    repo.addLocalizationFile( "kept", "fr", text( "a=c" ), true );
    repo.storeDomain( text( "kept 2" ), "kept", true );
    cached.removeDomain( "kept" );
    assertEquals( OPEN, cached.getDomainIds() );
  }

  @Test
  public void theSystemChangesADomainThatOthersMayOnlyRead() throws Exception {
    lists.setAclFor( repo.getMetadataRepositoryFile( "kept" ), readers( "ann" ) );
    as( SYSTEM );
    repo.storeDomain( text( "kept 2" ), "kept", true );
    repo.removeDomain( "kept" );
    assertEquals( OPEN, repo.getDomainIds() );
  }
}
