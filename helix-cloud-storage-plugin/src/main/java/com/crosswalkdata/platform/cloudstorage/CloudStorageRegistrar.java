/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.cloudstorage;

import com.crosswalkdata.platform.access.PlatformAccess;
import io.github.rmansoor.vfs.VfsProvider;
import io.github.rmansoor.vfs.VfsProviders;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.engine.security.ISecureSettings;
import org.pentaho.platform.api.engine.security.ISecureSettingsProvider;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.vfs.IVfsConnectionService;
import org.pentaho.platform.api.vfs.IVfsConnectionUsage;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Starts cloud storage (CWBA-573): the VFS connections service, published in PentahoSystem as
 * {@link IVfsConnectionService} <b>only when none is registered yet</b>. An older data-access still registers its own
 * (the Plugin Manager refuses this plugin on one, and this is a second guard). The connections and their sealed secrets
 * stay where data-access kept them; this plugin reaches them through the secure settings handle data-access grants it.
 * Wired by the plugin's Spring context ({@code init-method="register"}).
 */
public class CloudStorageRegistrar {
  /** This plugin's id, which data-access grants the connections file to. */
  public static final String PLUGIN_ID = "helix-cloud-storage";
  private static final Log LOG = LogFactory.getLog( CloudStorageRegistrar.class );
  private static final String DEFAULT_ADMIN_ROLE = "Administrator";
  /** The permission that manages connections, as before the move. */
  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  /** Where the service is published: PentahoSystem on the server. */
  interface Registry {
    boolean has( Class<?> type );

    /** Publishes it as {@code type} and answers how to take it back. */
    <T> Runnable publish( T object, Class<T> type );
  }

  static final Registry PENTAHO_SYSTEM = new Registry() {
    @Override
    public boolean has( Class<?> type ) {
      return PlatformAccess.get( type ) != null;
    }

    @Override
    public <T> Runnable publish( T object, Class<T> type ) {
      // TODO CWBA-1290: publishing a service still goes to core; PlatformAccess has no register method yet.
      IPentahoObjectRegistration r = PentahoSystem.registerObject( object, type );
      return r::remove;
    }
  };

  private final Supplier<Optional<ISecureSettings>> handle;
  private final Supplier<List<VfsProvider>> providers;
  private final Registry registry;
  private final VfsConnectionAdmin.Platform platform;
  private Runnable registration;
  private Runnable outputRegistration;
  private VfsConnectionServiceImpl service;
  private List<VfsProvider> installed = List.of();

  public CloudStorageRegistrar() {
    this( CloudStorageRegistrar::platformHandle, () -> VfsProviders.load( CloudStorageRegistrar.class.getClassLoader() ),
      PENTAHO_SYSTEM, CloudStorageRegistrar::rolesOf, CloudStorageRegistrar.adminRole(), SERVER );
  }

  private final java.util.function.Function<String, List<String>> rolesOf;
  private final ServerFolders serverFolders;
  private final String adminRole;
  /** Why SMB can't run here, or null (CWBA-1046); a test gives its own. */
  Supplier<String> bouncyCastle = () -> BouncyCastle.problem( CloudStorageRegistrar.class.getClassLoader() );

  CloudStorageRegistrar( Supplier<Optional<ISecureSettings>> handle, Supplier<List<VfsProvider>> providers,
                         Registry registry, java.util.function.Function<String, List<String>> rolesOf, String adminRole,
                         VfsConnectionAdmin.Platform platform ) {
    this( handle, providers, registry, rolesOf, adminRole, platform, ServerFolders.onServer() );
  }

  CloudStorageRegistrar( Supplier<Optional<ISecureSettings>> handle, Supplier<List<VfsProvider>> providers,
                         Registry registry, java.util.function.Function<String, List<String>> rolesOf, String adminRole,
                         VfsConnectionAdmin.Platform platform, ServerFolders serverFolders ) {
    this.serverFolders = serverFolders;
    this.platform = platform;
    this.handle = handle;
    this.providers = providers;
    this.registry = registry;
    this.rolesOf = rolesOf;
    this.adminRole = adminRole;
  }

  /** The installed providers and, when server folders are chosen, the {@code local} one over them. */
  List<VfsProvider> all() {
    List<VfsProvider> out = new java.util.ArrayList<>( installed );
    serverFolders.provider().ifPresent( out::add );
    return out;
  }

  /** The service this plugin made; null before {@link #register} or when another one was already registered. */
  public VfsConnectionServiceImpl service() {
    return service;
  }

  /** Spring's init-method. */
  public void register() {
    // CWBA-791: the cloud SDKs send tokens and keys over HTTP clients whose loggers write headers below INFO
    // (Google Cloud Storage over HttpTransport); held before any connection is opened
    org.pentaho.helix.connector.spi.HttpHeaderLogs.hold();
    try {
      if ( registry.has( IVfsConnectionService.class ) ) {
        LOG.error( "Cloud storage didn't start its VFS connections service: another one is registered (an older "
          + "data-access that still has it). Upgrade data-access, or remove this plugin." );
        return;
      }
      // the library's local provider (found by ServiceLoader) reads the operator's property alone: the server folders'
      // own provider (the operator's ceiling and the administrators' choice, CWBA-1080) stands in for it
      List<VfsProvider> found = providers.get().stream().filter( p -> !ServerFolders.TYPE.equals( p.type() ) )
        .filter( p -> !VfsConnectionAdmin.SMB.equals( p.type() ) || smbCanRun() ).toList();
      installed = found;
      VfsConnectionStore store = new VfsConnectionStore.InSecureSettings( handle );
      service = new VfsConnectionServiceImpl( store, this::open, rolesOf, adminRole,
        type -> all().stream().filter( p -> p.type().equals( type ) ).findFirst() );
      registration = registry.publish( service, IVfsConnectionService.class );
      if ( registry.has( ICloudOutputTarget.class ) ) {
        LOG.error( "Cloud storage didn't turn on scheduled output: another target is registered" );
      } else {
        outputRegistration = registry.publish( new CloudOutputTarget( this::output ), ICloudOutputTarget.class );
      }
      LOG.info( "Cloud storage is on: PentahoSystem hands the VFS connections service to other plugins; providers: "
        + found.stream().map( VfsProvider::type ).sorted().collect( Collectors.joining( ", " ) )
        + ( granted() ? "" : ". No settings file is granted (data-access is missing or too old), so "
        + "there are no connections" ) );
    } catch ( RuntimeException | LinkageError e ) {
      LOG.error( "Cloud storage couldn't start its VFS connections service", e );
    }
  }

  /** Whether the server's Bouncy Castle lets SMB sign in (CWBA-1046); when it doesn't, SMB isn't offered and the log says why. */
  private boolean smbCanRun() {
    String problem = bouncyCastle.get();
    if ( problem != null ) {
      LOG.warn( "Cloud storage doesn't offer SMB (Windows and Samba shares): " + problem );
    }
    return problem == null;
  }

  /**
   * Whether data-access grants this plugin its settings file. Asked only for the start-up line: the service is already
   * published, and a handle that can't be had now (a data-access that reads the file when it hands it out, while the
   * repository doesn't let the system in yet) is asked for again at each use.
   */
  private boolean granted() {
    try {
      return handle.get().isPresent();
    } catch ( RuntimeException | LinkageError e ) {
      LOG.debug( "The settings file can't be had yet (the server is starting); it is asked for again at its first use", e );
      return true;
    }
  }

  /** Spring's destroy-method. */
  public void unregister() {
    if ( outputRegistration != null ) {
      outputRegistration.run();
      outputRegistration = null;
    }
    if ( registration != null ) {
      registration.run();
      registration = null;
    }
    service = null;
  }

  /**
   * The administrators' side for one request (each request builds its own, as before the move); null when this plugin
   * didn't start its service.
   */
  public VfsConnectionAdmin admin() {
    VfsConnectionServiceImpl s = service;
    if ( s == null ) {
      return null;
    }
    return new VfsConnectionAdmin( platform, new VfsConnectionStore.InSecureSettings( handle ), this::seal, s, this::all,
      VfsConnectionServiceImpl.AUDIT_LINES ).withPrincipals( () -> platformList( true ), () -> platformList( false ) )
      .withServerFolders( serverFolders );
  }

  /** Scheduled output on this plugin's service, checked as the current user; null before {@link #register}. */
  public VfsOutput output() {
    VfsConnectionServiceImpl s = service;
    if ( s == null ) {
      return null;
    }
    VfsConnectionStore store = new VfsConnectionStore.InSecureSettings( handle );
    return new VfsOutput( platform::currentUser, () -> s, id -> store.byId( id ).map( c -> new VfsOutput.Place( c.getName(),
      c.getContainer(), c.getPrefix() ) ), platform::canAdminister, s::refused );
  }

  /** Encrypts a secret through the handle, bound to the connection and field. */
  private String seal( String connectionId, String field, String plain ) {
    ISecureSettings h = handle.get().orElseThrow( () -> new ApiException( ApiException.Code.CONFLICT, "Cloud storage has no settings "
      + "file: data-access isn't installed, or is older than the release that grants it" ) );
    try {
      return h.seal( connectionId, field, plain );
    } catch ( RuntimeException e ) {
      if ( VfsConnectionServiceImpl.keyLocked( e ) ) {
        throw new ApiException( ApiException.Code.CONFLICT, "The secrets can't be saved: " + VfsConnectionServiceImpl.KEY_LOCKED );
      }
      throw e;
    }
  }

  /** What the server answers for the administrators' side. */
  static final VfsConnectionAdmin.Platform SERVER = new VfsConnectionAdmin.Platform() {
    @Override
    public boolean canAdminister() {
      IAuthorizationPolicy policy = PlatformAccess.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
    }

    @Override
    public String currentUser() {
      IPentahoSession session = PlatformAccess.session();
      return session == null ? null : session.getName();
    }

    @Override
    public String adminRole() {
      return CloudStorageRegistrar.adminRole();
    }

    @Override
    public List<String> reservedNames() {
      IVfsConnectionUsage usage = PlatformAccess.get( IVfsConnectionUsage.class );
      return usage == null ? List.of() : usage.reservedNames();
    }

    @Override
    public List<IVfsConnectionUsage.VfsConnectionUse> uses( String connectionId, String connectionName ) {
      IVfsConnectionUsage usage = PlatformAccess.get( IVfsConnectionUsage.class );
      return usage == null ? List.of() : usage.uses( connectionId, connectionName );
    }
  };

  /** The platform's roles or users, for "Shared with". */
  private static List<String> platformList( boolean roles ) {
    IUserRoleListService list = PlatformAccess.get( IUserRoleListService.class );
    if ( list == null ) {
      return List.of();
    }
    List<String> got = roles ? list.getAllRoles() : list.getAllUsers();
    return got == null ? List.of() : got;
  }

  /** A stored secret, opened through the handle, which reads it from the plugin's own file. */
  private String open( VfsConnectionRecord record, String field ) {
    ISecureSettings h = handle.get().orElseThrow( () -> new IllegalStateException( "Cloud storage has no settings file" ) );
    try {
      return h.open( record.getId(), field ).orElse( "" );
    } catch ( java.io.IOException e ) {
      throw new IllegalStateException( "The VFS connections file can't be read", e );
    }
  }

  private static Optional<ISecureSettings> platformHandle() {
    ISecureSettingsProvider p = PlatformAccess.get( ISecureSettingsProvider.class );
    return p == null ? Optional.empty() : p.forPlugin( PLUGIN_ID );
  }

  /** A user's roles, read now from the platform's user and role service. */
  static List<String> rolesOf( String user ) {
    IUserRoleListService roles = PlatformAccess.get( IUserRoleListService.class );
    if ( roles == null ) {
      return List.of();
    }
    List<String> got = roles.getRolesForUser( null, user );
    return got == null ? List.of() : got;
  }

  /** The platform's administrator role: {@code singleTenantAdminAuthorityName} in repository.spring.properties. */
  static String adminRole() {
    String v = null;
    try {
      v = PlatformAccess.get( String.class, "singleTenantAdminAuthorityName", null );
    } catch ( RuntimeException e ) {
      // no such bean: the default
    }
    return v == null || v.isBlank() ? DEFAULT_ADMIN_ROLE : v;
  }
}
