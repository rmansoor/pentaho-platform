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
package org.pentaho.platform.security.sso;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The users the identity provider has signed in, with the roles mapped at their last sign-in. Lets
 * the repository, schedules and pickers know SSO users while they are signed out.
 * <p>
 * Kept by a {@link FederatedUserPersistence} (the repository) and answered from memory: role look-ups
 * happen on every scheduled run and permission check. Loaded on first use (the repository is not
 * ready when the plugin starts) and reloaded every few minutes, so servers sharing a repository see
 * each other's sign-ins. A name that isn't known is also looked up in the repository at once (CWBA-607),
 * so a schedule runs on server 2 for someone who signed in on server 1 a minute ago; a name found
 * missing isn't looked up again for {@link #MISS_RECHECK}. Each sign-in is written through at once.
 * <p>
 * Turned off ({@code sso.user-store=none}) the store remembers nobody: for sites whose configured
 * provider (e.g. LDAP) already knows every SSO user and their roles.
 * <p>
 * The interim properties file of earlier builds, if present, is imported once and renamed
 * {@code .imported}.
 */
public class FederatedUserStore {

  private static final Log logger = LogFactory.getLog( FederatedUserStore.class );

  static final Duration RELOAD_EVERY = Duration.ofMinutes( 5 );
  /** How long a name found missing in the repository is taken as missing; local users are looked up this often. */
  static final Duration MISS_RECHECK = Duration.ofSeconds( 30 );
  /** The most names remembered as missing; the oldest are forgotten first. */
  static final int MISSES_KEPT = 10_000;

  private final FederatedUserPersistence persistence;
  private final Path legacyFile;
  private final boolean enabled;
  private final Clock clock;
  private final Map<String, FederatedUser> users = new ConcurrentHashMap<>();
  private volatile Instant loadedAt;
  /** Set while this thread reads one user: the repository may ask about users itself, and is answered from memory. */
  private static final ThreadLocal<Boolean> LOOKING_UP = new ThreadLocal<>();
  /**
   * Set while this thread reads every user. Reading runs as the system user, and making that identity asks the
   * platform for roles, which may come back here: such a nested call is answered from memory (what is held so far)
   * instead of reading again, which would never end.
   */
  private final ThreadLocal<Boolean> loading = new ThreadLocal<>();
  /** Names looked up and not found, with when. */
  private final Map<String, Instant> missing = java.util.Collections.synchronizedMap(
    new java.util.LinkedHashMap<>( 16, 0.75f, false ) {
      @Override
      protected boolean removeEldestEntry( Map.Entry<String, Instant> eldest ) {
        return size() > MISSES_KEPT;
      }
    } );
  /** Which of a user's kept roles count now; asked each time, so the settings apply to everyone at once. */
  private volatile Function<FederatedUser, List<String>> roleFilter = FederatedUser::getRoles;

  public FederatedUserStore( FederatedUserPersistence persistence, String legacyFile, boolean enabled ) {
    this( persistence, legacyFile == null ? null : Path.of( legacyFile ), enabled, Clock.systemUTC() );
  }

  FederatedUserStore( FederatedUserPersistence persistence, Path legacyFile, boolean enabled, Clock clock ) {
    this.persistence = persistence;
    this.legacyFile = legacyFile;
    this.enabled = enabled;
    this.clock = clock;
    if ( !enabled ) {
      logger.info( "SSO federated user store is off (sso.user-store=none): the configured provider must know SSO users" );
    }
  }

  public boolean isEnabled() {
    return enabled;
  }

  /** The identity provider and subject a federated name is bound to; sub is null for older records. */
  public static final class Binding {
    public final String idp;
    public final String sub;

    Binding( String idp, String sub ) {
      this.idp = idp;
      this.sub = sub;
    }
  }

  /** Who a federated name belongs to, or null when the name is not federated (or the store is off). */
  public Binding binding( String user ) {
    FederatedUser u = find( user );
    return u == null ? null : new Binding( u.getIdp(), u.getSub() );
  }

  /**
   * The address the identity provider verified for exactly this user at their last sign-in, or null (not federated,
   * no address, or not verified). One user at a time: there is no way to list addresses.
   */
  public String verifiedEmail( String name ) {
    FederatedUser u = find( name );
    return u == null ? null : u.getVerifiedEmail();
  }

  /** The user of exactly this name, or null. */
  public FederatedUser user( String name ) {
    return find( name );
  }

  /** From memory; else, for a name not found missing a moment ago, from the repository at once. */
  private FederatedUser find( String name ) {
    if ( name == null || !enabled ) {
      return null;
    }
    FederatedUser held = current().get( name );
    if ( held != null ) {
      return held;
    }
    Instant now = clock.instant();
    Instant missedAt = missing.get( name );
    if ( missedAt != null && Duration.between( missedAt, now ).compareTo( MISS_RECHECK ) < 0 ) {
      return null;
    }
    if ( LOOKING_UP.get() != null || loading.get() != null ) {
      return null;
    }
    LOOKING_UP.set( Boolean.TRUE );
    try {
      FederatedUser read = persistence.load( name );
      if ( read == null ) {
        missing.put( name, now );
        return null;
      }
      missing.remove( name );
      // a sign-in here meanwhile wins over what was read
      return users.merge( name, read, ( mine, theirs ) -> mine );
    } catch ( Exception e ) {
      logger.debug( "Could not look up SSO user '" + name + "' in the repository", e );
      return null;
    } finally {
      LOOKING_UP.remove();
    }
  }

  /** The users the filter accepts, in no particular order. */
  List<FederatedUser> matching( Predicate<FederatedUser> filter ) {
    return current().values().stream().filter( filter ).toList();
  }

  /**
   * Reads the repository again now, so users who signed in on another server a moment ago are known.
   *
   * @return false when it could not be read: who a name belongs to is then not known
   */
  public boolean refresh() {
    if ( !enabled ) {
      return true;
    }
    synchronized ( this ) {
      return loadNow( clock.instant(), loadedAt == null );
    }
  }

  /** Records a sign-in; the roles replace those of the previous sign-in. */
  public void record( String user, Collection<String> roles, String idp, String sub, String email ) {
    record( user, roles, idp, sub, null, null, email );
  }

  /** Records a sign-in with Microsoft Entra ID's {@code tid} and {@code oid} (null for other providers). */
  public void record( String user, Collection<String> roles, String idp, String sub, String tid, String oid, String email ) {
    record( user, roles, idp, sub, tid, oid, email, false );
  }

  /** Records a sign-in, with whether the identity provider verified the email address ({@code email_verified}). */
  public void record( String user, Collection<String> roles, String idp, String sub, String tid, String oid, String email,
                      boolean emailVerified ) {
    if ( !enabled ) {
      return;
    }
    load();
    FederatedUser signedIn = new FederatedUser( user, new ArrayList<>( roles ), idp, sub, tid, oid, email, emailVerified, clock.instant() );
    users.put( user, signedIn );
    missing.remove( user );
    try {
      persistence.save( signedIn );
    } catch ( Exception e ) {
      logger.error( "Could not save SSO user '" + user + "' to the repository; their roles hold until restart", e );
    }
  }

  /** Forgets a user (admin): they no longer appear in pickers and their schedules run without roles. */
  public boolean remove( String user ) {
    if ( !enabled || user == null ) {
      return false;
    }
    load();
    boolean known = users.remove( user ) != null;
    try {
      persistence.delete( user );
    } catch ( Exception e ) {
      logger.error( "Could not delete SSO user '" + user + "' from the repository", e );
    }
    return known;
  }

  public boolean knows( String user ) {
    return find( user ) != null;
  }

  public List<String> rolesFor( String user ) {
    FederatedUser u = find( user );
    return u == null ? List.of() : roleFilter.apply( u );
  }

  public void setRoleFilter( Function<FederatedUser, List<String>> roleFilter ) {
    this.roleFilter = roleFilter;
  }

  /** Every federated user, sorted by name, with the roles that count now. */
  public List<FederatedUser> users() {
    List<FederatedUser> out = new ArrayList<>();
    for ( FederatedUser u : new TreeMap<>( current() ).values() ) {
      List<String> roles = roleFilter.apply( u );
      out.add( roles.equals( u.getRoles() ) ? u : new FederatedUser( u.getName(), roles, u.getIdp(), u.getSub(), u.getTid(),
        u.getOid(), u.getEmail(), u.getLastSignIn() ) );
    }
    return out;
  }

  public List<String> allUsers() {
    return new ArrayList<>( new TreeMap<>( current() ).keySet() );
  }

  public List<String> allRoles() {
    Set<String> out = new LinkedHashSet<>();
    for ( FederatedUser user : users() ) {
      out.addAll( user.getRoles() );
    }
    return new ArrayList<>( out );
  }

  public List<String> usersInRole( String role ) {
    List<String> out = new ArrayList<>();
    for ( FederatedUser user : users() ) {
      if ( user.getRoles().contains( role ) ) {
        out.add( user.getName() );
      }
    }
    return out;
  }

  private Map<String, FederatedUser> current() {
    if ( !enabled ) {
      return Map.of();
    }
    load();
    return users;
  }

  /** Loads on first use and when the copy in memory is older than {@link #RELOAD_EVERY}. */
  private void load() {
    if ( loading.get() != null ) {
      return; // asked from within this thread's own read: answer from memory
    }
    Instant now = clock.instant();
    Instant last = loadedAt;
    if ( last != null && Duration.between( last, now ).compareTo( RELOAD_EVERY ) < 0 ) {
      return;
    }
    synchronized ( this ) {
      if ( loadedAt != last ) {
        return; // another thread reloaded meanwhile
      }
      loadNow( now, last == null );
    }
  }

  /** Call with the lock held; false when the repository could not be read. */
  private boolean loadNow( Instant now, boolean first ) {
    if ( loading.get() != null ) {
      return false; // already reading on this thread; the outer read finishes the job
    }
    loading.set( Boolean.TRUE );
    try {
      List<FederatedUser> stored = persistence.loadAll();
      if ( first ) {
        stored = importLegacyFile( stored );
      }
      Map<String, FederatedUser> fresh = new ConcurrentHashMap<>();
      for ( FederatedUser user : stored ) {
        fresh.put( user.getName(), user );
      }
      // someone who signed in while the repository was being read may be missing from it: keep them
      users.values().removeIf( user -> !fresh.containsKey( user.getName() ) && !signedInSince( user, now ) );
      fresh.forEach( ( name, user ) -> users.merge( name, user, ( held, read ) -> signedInSince( held, now ) ? held : read ) );
      loadedAt = now;
      return true;
    } catch ( Exception e ) {
      // Not ready yet (start-up) or a repository failure: answer from memory, retry on the next call.
      logger.debug( "Could not load SSO users from the repository yet", e );
      return false;
    } finally {
      loading.remove();
    }
  }

  private static boolean signedInSince( FederatedUser user, Instant start ) {
    return user.getLastSignIn() != null && !user.getLastSignIn().isBefore( start );
  }

  private List<FederatedUser> importLegacyFile( List<FederatedUser> stored ) {
    if ( legacyFile == null || !Files.exists( legacyFile ) ) {
      return stored;
    }
    Map<String, FederatedUser> merged = new TreeMap<>();
    for ( FederatedUser user : stored ) {
      merged.put( user.getName(), user );
    }
    int imported = 0;
    try {
      for ( FederatedUser user : readLegacyFile( legacyFile ) ) {
        if ( !merged.containsKey( user.getName() ) ) {
          persistence.save( user );
          merged.put( user.getName(), user );
          imported++;
        }
      }
      Path done = legacyFile.resolveSibling( legacyFile.getFileName() + ".imported" );
      if ( Files.exists( done ) ) {
        // an earlier import left its copy: keep both
        done = legacyFile.resolveSibling( legacyFile.getFileName() + ".imported-" + clock.instant().toEpochMilli() );
      }
      Files.move( legacyFile, done );
      logger.info( "Imported " + imported + " SSO user(s) from " + legacyFile + " into the repository" );
    } catch ( Exception e ) {
      logger.error( "Could not import SSO users from " + legacyFile + "; will retry at the next start", e );
    }
    return new ArrayList<>( merged.values() );
  }

  /** The interim format: {@code <user>.roles=a|b}, {@code .idp}, {@code .sub}, {@code .email}, {@code .last-sign-in}. */
  static List<FederatedUser> readLegacyFile( Path file ) throws IOException {
    Properties p = new Properties();
    try ( InputStream in = Files.newInputStream( file ) ) {
      p.load( in );
    }
    List<FederatedUser> out = new ArrayList<>();
    for ( String key : p.stringPropertyNames() ) {
      if ( !key.endsWith( ".roles" ) ) {
        continue;
      }
      String name = key.substring( 0, key.length() - ".roles".length() );
      String roles = p.getProperty( key );
      String last = p.getProperty( name + ".last-sign-in" );
      Instant lastSignIn = null;
      try {
        lastSignIn = last == null || last.isEmpty() ? null : Instant.parse( last );
      } catch ( RuntimeException ignored ) {
        // keep null
      }
      out.add( new FederatedUser( name,
        roles == null || roles.isEmpty() ? List.of() : Arrays.asList( roles.split( "\\|" ) ),
        blankToNull( p.getProperty( name + ".idp" ) ), blankToNull( p.getProperty( name + ".sub" ) ),
        blankToNull( p.getProperty( name + ".email" ) ), lastSignIn ) );
    }
    return out;
  }

  private static String blankToNull( String value ) {
    return value == null || value.isEmpty() ? null : value;
  }
}
