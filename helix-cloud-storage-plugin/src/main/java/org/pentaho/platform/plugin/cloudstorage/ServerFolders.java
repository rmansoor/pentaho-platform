/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.cloudstorage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.rmansoor.vfs.Capability;
import io.github.rmansoor.vfs.VfsClient;
import io.github.rmansoor.vfs.VfsConnection;
import io.github.rmansoor.vfs.VfsException;
import io.github.rmansoor.vfs.VfsField;
import io.github.rmansoor.vfs.VfsPreset;
import io.github.rmansoor.vfs.VfsProvider;
import io.github.rmansoor.vfs.local.LocalProvider;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import com.crosswalkdata.platform.util.ServerFolderDenyList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Folders of the server as VFS connections of type {@code local} (CWBA-1080).
 * <ul>
 *   <li><b>The ceiling</b> is the server operator's: the system property {@value LocalProvider#ROOTS_PROPERTY} (folders
 *   separated by the platform's path separator). Unset, nothing is offered.</li>
 *   <li><b>The choice</b> is the administrators': folders inside the ceiling, kept in {@link Store}. A connection's
 *   folder (its container) must be one of them or inside one.</li>
 *   <li><b>The deny list</b> ({@link ServerFolderDenyList}): no folder may be inside one of the server's own folders,
 *   or contain one, since a connection's listings can't leave anything out.</li>
 * </ul>
 * All compared as real paths, so a symbolic link can't step out. The library's provider checks a connection's folder
 * again at every open. A chosen folder on a network file system (NFS, SMB) makes the type drop
 * {@link Capability#CONDITIONAL_CREATE} until that is shown to hold there.
 */
public final class ServerFolders {

  private static final Log LOG = LogFactory.getLog( ServerFolders.class );
  static final String TYPE = LocalProvider.TYPE;
  /** File system types of network shares (as {@link java.nio.file.FileStore#type()} names them). */
  private static final Set<String> NETWORK = Set.of( "nfs", "nfs4", "cifs", "smb", "smbfs", "smb3", "afpfs", "webdav",
    "fuse.sshfs", "9p" );

  /** Where the administrators' choice is kept. */
  interface Store {
    /** The chosen folders as saved; empty when nothing is saved or the saved file can't be trusted. */
    List<String> read() throws IOException;

    void write( List<String> folders ) throws IOException;
  }

  /** What the console shows: the ceiling, the choice, and which chosen folders are on a network share. */
  public static final class View {
    public final List<String> allowed;
    public final List<String> chosen;
    public final List<String> network;

    View( List<String> allowed, List<String> chosen, List<String> network ) {
      this.allowed = allowed;
      this.chosen = chosen;
      this.network = network;
    }
  }

  private final Supplier<String> ceilingProperty;
  private final Supplier<ServerFolderDenyList> deny;
  private final Store store;
  private volatile Cached cached;

  ServerFolders( Supplier<String> ceilingProperty, Supplier<ServerFolderDenyList> deny, Store store ) {
    this.ceilingProperty = ceilingProperty;
    this.deny = deny;
    this.store = store;
  }

  /** On the server: the operator's system property, the server's deny list, the administrators' file. */
  static ServerFolders onServer() {
    return new ServerFolders( () -> System.getProperty( LocalProvider.ROOTS_PROPERTY ), ServerFolderDenyList::forServer,
      new InRepository() );
  }

  /** The operator's folders that exist and don't overlap the server's own. */
  List<Path> ceiling() {
    String value = ceilingProperty.get();
    List<Path> out = new ArrayList<>();
    if ( value == null || value.isBlank() ) {
      return out;
    }
    ServerFolderDenyList d = deny.get();
    // asked on every VFS lookup: the operator hears about a left-out folder once per value of the property
    boolean tell = !value.equals( warnedFor );
    warnedFor = value;
    for ( String s : value.split( File.pathSeparator ) ) {
      if ( s.isBlank() ) {
        continue;
      }
      try {
        Path real = Path.of( s.strip() ).toRealPath();
        if ( !Files.isDirectory( real ) ) {
          warn( tell, s.strip() + " is not a folder; it is left out" );
        } else if ( d.overlap( real ) != null ) {
          warn( tell, s.strip() + " is or holds one of the server's own folders; it is left out" );
        } else {
          out.add( real );
        }
      } catch ( IOException | RuntimeException e ) {
        warn( tell, s.strip() + " doesn't exist; it is left out" );
      }
    }
    return out;
  }

  private volatile String warnedFor;

  private static void warn( boolean tell, String what ) {
    if ( tell ) {
      LOG.warn( LocalProvider.ROOTS_PROPERTY + ": " + what );
    }
  }

  /** The chosen folders that are still allowed (inside the ceiling, clear of the server's own, existing). */
  List<Path> chosen() {
    List<Path> ceiling = ceiling();
    if ( ceiling.isEmpty() ) {
      return List.of(); // the operator allows nothing: the saved choice isn't even read
    }
    List<String> saved = saved();
    Set<Path> out = new LinkedHashSet<>();
    for ( String s : saved ) {
      Path real = allowedFolder( s, ceiling );
      if ( real != null ) {
        out.add( real );
      }
    }
    return List.copyOf( out );
  }

  /** The saved choice, read once and again after each {@link #choose}: every VFS lookup asks for the provider. */
  private List<String> saved() {
    List<String> s = savedCache;
    if ( s != null ) {
      return s;
    }
    try {
      s = List.copyOf( store.read() );
    } catch ( IOException | RuntimeException | LinkageError e ) {
      LOG.warn( "The chosen server folders can't be read, so none is offered", e );
      return List.of();
    }
    savedCache = s;
    return s;
  }

  private volatile List<String> savedCache;

  /** {@code folder} as a real path when it may be chosen; null otherwise. */
  private Path allowedFolder( String folder, List<Path> ceiling ) {
    try {
      Path p = Path.of( folder );
      if ( !p.isAbsolute() ) {
        return null;
      }
      Path real = p.toRealPath();
      if ( !Files.isDirectory( real ) || deny.get().overlap( real ) != null ) {
        return null;
      }
      return ceiling.stream().anyMatch( real::startsWith ) ? real : null;
    } catch ( IOException | RuntimeException e ) {
      return null;
    }
  }

  /** The {@code local} provider over the chosen folders; empty when none is chosen (the type isn't offered). */
  Optional<VfsProvider> provider() {
    List<Path> chosen = chosen();
    Cached c = cached;
    if ( c != null && c.folders.equals( chosen ) ) {
      return c.provider;
    }
    Optional<VfsProvider> p = Optional.empty();
    if ( !chosen.isEmpty() ) {
      try {
        VfsProvider local = new LocalProvider( chosen );
        p = Optional.of( chosen.stream().anyMatch( ServerFolders::onNetwork ) ? new WithoutConditionalCreate( local ) : local );
      } catch ( IOException e ) {
        LOG.warn( "The chosen server folders can't be offered", e );
      }
    }
    cached = new Cached( chosen, p );
    return p;
  }

  /**
   * Why {@code container} can't be a local connection's folder, or null when it can. The message repeats nothing but
   * what the administrator typed.
   */
  String containerProblem( String container ) {
    if ( container == null || container.isBlank() ) {
      return "is required";
    }
    Path p;
    try {
      p = Path.of( container );
    } catch ( RuntimeException e ) {
      return "isn't a path";
    }
    if ( !p.isAbsolute() ) {
      return "must be the absolute path of a folder of the server";
    }
    Path real;
    try {
      real = p.toRealPath();
    } catch ( IOException e ) {
      return "isn't a folder of the server";
    }
    if ( !Files.isDirectory( real ) ) {
      return "isn't a folder of the server";
    }
    if ( deny.get().overlap( real ) != null ) {
      return "is or holds one of the server's own folders";
    }
    if ( chosen().stream().noneMatch( real::startsWith ) ) {
      return "must be one of the chosen server folders, or inside one";
    }
    return null;
  }

  View view() {
    List<Path> chosen = chosen();
    return new View( ceiling().stream().map( Path::toString ).toList(), chosen.stream().map( Path::toString ).toList(),
      chosen.stream().filter( ServerFolders::onNetwork ).map( Path::toString ).toList() );
  }

  /**
   * Replaces the choice.
   *
   * @throws IllegalArgumentException naming the first folder that can't be chosen, and why
   */
  View choose( List<String> folders ) throws IOException {
    List<Path> ceiling = ceiling();
    if ( ceiling.isEmpty() && folders != null && !folders.isEmpty() ) {
      throw new IllegalArgumentException( "The server's operator hasn't allowed any folder (system property "
        + LocalProvider.ROOTS_PROPERTY + "), so none can be chosen." );
    }
    Set<String> out = new LinkedHashSet<>();
    for ( String f : folders == null ? List.<String>of() : folders ) {
      String folder = f == null ? "" : f.strip();
      Path real = allowedFolder( folder, ceiling );
      if ( real == null ) {
        throw new IllegalArgumentException( "'" + folder + "' can't be chosen: it must be an existing folder inside one of "
          + "the folders the operator allowed, and must not be or hold one of the server's own folders." );
      }
      out.add( real.toString() );
    }
    store.write( List.copyOf( out ) );
    savedCache = null;
    cached = null;
    return view();
  }

  static boolean onNetwork( Path real ) {
    try {
      return NETWORK.contains( Files.getFileStore( real ).type().toLowerCase( Locale.ROOT ) );
    } catch ( IOException | RuntimeException e ) {
      return true; // unknown: claim nothing
    }
  }

  private record Cached( List<Path> folders, Optional<VfsProvider> provider ) {
  }

  /** The local provider without its claim of an atomic create without overwrite, for folders on a network share. */
  static final class WithoutConditionalCreate implements VfsProvider {
    private final VfsProvider local;

    WithoutConditionalCreate( VfsProvider local ) {
      this.local = local;
    }

    @Override public String type() {
      return local.type();
    }

    @Override public String label() {
      return local.label();
    }

    @Override public List<VfsField> fields() {
      return local.fields();
    }

    @Override public List<String> authMethods() {
      return local.authMethods();
    }

    @Override public Set<Capability> capabilities() {
      Set<Capability> c = EnumSet.noneOf( Capability.class );
      c.addAll( local.capabilities() );
      c.remove( Capability.CONDITIONAL_CREATE );
      return c;
    }

    @Override public List<VfsPreset> presets() {
      return local.presets();
    }

    @Override public OptionalLong maxObjectSize() {
      return local.maxObjectSize();
    }

    @Override public List<String> problems( VfsConnection connection, Map<String, String> secrets ) {
      return local.problems( connection, secrets );
    }

    @Override public VfsClient open( VfsConnection connection, Map<String, String> secrets ) throws VfsException {
      return local.open( connection, secrets );
    }
  }

  /**
   * The repository's {@code /etc/helix-cloud-storage/server-folders.json}. Like Studio Pipelines' file roots, it counts
   * only while the file and its folder are administrators-only (owned by an administrator, nothing inherited, no
   * entries but the administrator role's); otherwise nothing is chosen. Holds no secret.
   */
  static final class InRepository implements Store {
    static final String FOLDER = "/etc/helix-cloud-storage";
    static final String PATH = FOLDER + "/server-folders.json";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override public List<String> read() throws IOException {
      try {
        return RepositoryFiles.runAsSystem( () -> {
          Optional<byte[]> data = RepositoryFiles.readAdminOnly( FOLDER, PATH );
          if ( data.isEmpty() ) {
            return List.<String>of();
          }
          List<String> out = new ArrayList<>();
          JsonNode folders = JSON.readTree( new String( data.get(), StandardCharsets.UTF_8 ) ).path( "folders" );
          folders.forEach( n -> out.add( n.asText() ) );
          return out;
        } );
      } catch ( IOException e ) {
        throw e;
      } catch ( Exception e ) {
        throw new IOException( "The chosen server folders can't be read", e );
      }
    }

    @Override public void write( List<String> folders ) throws IOException {
      try {
        byte[] json = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes( Map.of( "folders", folders ) );
        RepositoryFiles.runAsSystem( () -> {
          RepositoryFiles.writeAdminOnly( FOLDER, PATH, json, "Server folders for VFS connections" );
          return null;
        } );
      } catch ( IOException e ) {
        throw e;
      } catch ( Exception e ) {
        throw new IOException( "The chosen server folders can't be saved", e );
      }
    }
  }
}
