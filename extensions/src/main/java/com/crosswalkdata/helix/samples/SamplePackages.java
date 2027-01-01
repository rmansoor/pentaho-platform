/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * The samples packages' importer (CWBA-1119; design: Confluence 7799913, sections 4, 6 and 7). Runs once at every
 * start, after the plugins' default content, as the system.
 *
 * <p>A samples package is a plugin the Plugin Manager installed (so its signature was checked, or the server's own
 * {@code allow-unsigned} let it in) whose folder holds {@code samples/samples.json} (see
 * {@code assemblies/pentaho-samples}). For each one that is not disabled, the files are first checked against the
 * checksums the manager wrote at install, then each piece the package has never written is handled once:</p>
 *
 * <ul>
 *   <li>nothing at the target: it is imported (never over anything: the import doesn't overwrite);</li>
 *   <li>the target holds the package's version, or one of its earlier versions: it is adopted, as if imported;</li>
 *   <li>the target holds something else: the user's version is kept, and recorded as such ({@code kept}).</li>
 * </ul>
 *
 * <p>Every piece imported is read back; one that isn't in the repository afterwards is not recorded, and the package is
 * tried again at the next start. A package that fails at {@value #MAX_FAILED_STARTS} starts in a row (same version) is
 * not tried again, and its record and the log say so; a new version starts again. A failure never stops the other
 * packages or the start. What was done is in {@code /etc/samples/<id>.json} (administrators only) and in the audit log
 * {@value SamplesAudit#LOGGER}. A piece the record has is never touched again here: a deleted sample stays deleted, an
 * edited one stays edited (upgrade and removal are CWBA-1121).</p>
 */
public final class SamplePackages {

  /** A package that fails at this many starts in a row is not tried again until a new version is installed. */
  public static final int MAX_FAILED_STARTS = 3;
  static final int RECORD_FORMAT = 1;
  static final int SAMPLES_FORMAT = 1;
  /** CWBA-1123: a package with data roles ({@code kind: "role"} pieces, {@code samples/roles.json}) is format 2. */
  static final int SAMPLES_FORMAT_ROLES = 2;
  static final String ROLES_JSON = "samples/roles.json";
  /** A role's name as a package may give it: letters, digits, spaces and a few marks, never a path or a pattern. */
  private static final Pattern ROLE_NAME = Pattern.compile( "[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}" );
  /** A permission (logical role) as the server names them: {@code org.pentaho.repository.read} and the like. */
  private static final Pattern PERMISSION = Pattern.compile( "[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+" );
  /** Files the repository keeps as nodes, not bytes: their state is their version, not a hash. */
  static final Set<String> NODE_FILES = Set.of( "ktr", "kjb" );

  /** How long after its creation an imported file may still be "last modified" by the import itself. */
  static final long IMPORT_SLACK_MS = 5_000;
  private static final Pattern ID = Pattern.compile( "[a-z0-9][a-z0-9._-]{0,63}" );
  private static final Pattern ZIP_NAME = Pattern.compile( "[a-z0-9][a-z0-9_-]{0,63}\\.zip" );
  private static final ObjectMapper JSON = new ObjectMapper().enable( SerializationFeature.INDENT_OUTPUT )
    .enable( SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS );
  private static final Logger log = LoggerFactory.getLogger( SamplePackages.class );

  /** A samples package the Plugin Manager installed: its id, version and folder ({@code system/<id>}). */
  public record Installed( String id, String version, Path folder ) {
  }

  /** What the importer needs from the server; {@code PlatformSamplesEnvironment} is the real one. */
  public interface Environment {

    /** The installed, enabled samples packages (manager records, a {@code samples/samples.json}, no skip marker). */
    List<Installed> installed() throws IOException;

    /** The checksums the Plugin Manager wrote at install, by path relative to the plugin folder; empty when none. */
    Optional<Map<String, String>> installedChecksums( Path folder ) throws IOException;

    /**
     * The state of a repository file: {@code sha256:<hex>} of its bytes, or for a file kept as nodes
     * ({@link #NODE_FILES}) {@code node:<version id>:<last modified ms>}; empty when there is none.
     */
    Optional<String> fileState( String path ) throws IOException;

    /**
     * CWBA-1431: true when a file kept as nodes ({@link #NODE_FILES}) was never saved after it was imported (last
     * modified within {@link #IMPORT_SLACK_MS} of its creation): its bytes can't be compared, the server keeps it in
     * its own form, so this is how an earlier samples.zip's unchanged transformation is told apart.
     */
    default boolean savedOnlyByImport( String path ) throws IOException {
      return false;
    }

    /** {@code sha256:<hex>} of a metadata model's stored XMI; empty when there is none. */
    Optional<String> domainState( String domainId ) throws IOException;

    /** {@code sha256:<hex>} of a Mondrian catalog's stored schema; empty when there is none. */
    Optional<String> catalogState( String catalog ) throws IOException;

    /**
     * {@code sha256:<hex>} of a connection's identifying fields ({@link #connectionFields}), never its password or
     * port; empty when there is none.
     */
    Optional<String> connectionState( String name ) throws IOException;

    /** True when the repository has a folder at that path. */
    boolean folderExists( String path ) throws IOException;

    /**
     * The content types the server serves (file extensions, lower case): those of the plugins' content types,
     * registered from each plugin's {@code plugin.xml} (CWBA-1120).
     */
    Set<String> servedTypes() throws IOException;

    /**
     * The repository paths that schedules run (each schedule's input file); empty when the scheduler can't be asked.
     * An unchanged sample a schedule runs is never removed: the schedule would break.
     */
    Optional<Set<String>> scheduledFiles() throws IOException;

    /** Removes a repository file for good (an unchanged sample whose engine is gone). */
    void deleteFile( String path ) throws IOException;

    /** Removes a repository folder for good when it is there and empty; true when it removed it. */
    boolean deleteFolderIfEmpty( String path ) throws IOException;

    /** The record {@code /etc/samples/<id>.json}; empty when there is none. */
    Optional<String> readRecord( String id ) throws IOException;

    void writeRecord( String id, String json ) throws IOException;

    /** Imports a repository export zip; never overwrites what is there. */
    void importZip( String name, byte[] zip ) throws Exception;

    // ---------------------------------------------------------------------------------------------- CWBA-1121

    /** The ids of the records in {@code /etc/samples}. */
    List<String> recordIds() throws IOException;

    /**
     * True when the Plugin Manager still has the package, enabled or not (a turned-off package is left alone; only one
     * that was removed has its samples removed).
     */
    boolean isInstalled( String id ) throws IOException;

    void deleteRecord( String id ) throws IOException;

    /** Imports a repository export zip over what is there: only ever given the pieces to replace. */
    void replaceZip( String name, byte[] zip ) throws Exception;

    /** The repository file's id; empty when there is none. */
    Optional<String> fileId( String path ) throws IOException;

    /** True when replacing the file keeps it (same path, same id), as a schedule needs. */
    boolean replacesInPlace( String path ) throws IOException;

    /** The repository files whose content names each of {@code names} (outside {@code except} and the records). */
    Map<String, List<String>> uses( java.util.Collection<String> names, Set<String> except ) throws IOException;

    /** The catalogs and models, other than those given, whose data source is the connection. */
    List<String> modelsUsing( String connection, java.util.Collection<String> exceptCatalogs,
                              java.util.Collection<String> exceptDomains ) throws IOException;

    /** The repository files (transformations, jobs) that refer to the connection. */
    List<String> referrers( String connection ) throws IOException;

    void deleteCatalog( String name ) throws IOException;

    void deleteDomain( String id ) throws IOException;

    void deleteConnection( String name ) throws IOException;

    /**
     * {@code sha256} of the salt and the connection's password as stored now (decrypted in memory, never kept, logged
     * or returned); empty when there is no such connection.
     */
    Optional<String> connectionPasswordHash( String name, String salt ) throws IOException;

    /** {@code sha256} of the salt and a password as a package's manifest has it (plain, or encrypted). */
    String passwordHash( String salt, String password );

    default Instant now() {
      return Instant.now();
    }

    // ---------------------------------------------------------------------------------------------- CWBA-1123

    /** The role's permissions (logical role names), sorted; empty when there is no such role. */
    Optional<List<String>> rolePermissions( String role ) throws IOException;

    /**
     * Creates the role with those permissions. False, with nothing created, when this server's user store can't create
     * roles (LDAP, JDBC, single sign-on): the package's roles are then the user store's to make.
     */
    boolean createRole( String role, List<String> permissions ) throws IOException;

    /** Sets the role's permissions to exactly those (an upgrade of a role nobody changed). */
    void setRolePermissions( String role, List<String> permissions ) throws IOException;

    /** The role's members (user names); empty when it has none or there is no such role. */
    List<String> roleMembers( String role ) throws IOException;

    void deleteRole( String role ) throws IOException;

    // ---------------------------------------------------------------------------------------------- CWBA-1126

    /** data-access's installer of datasets; empty while none is registered (data-access missing, off, or older). */
    Optional<SampleDatasetInstaller> datasetInstaller();

    /**
     * The record data-access's old installer kept of the sample datasets it installed
     * ({@code /etc/datasets/samples-installed.json}); empty when there is none.
     */
    Optional<byte[]> oldDatasetsMarker() throws IOException;

    // ---------------------------------------------------------------------------------------------- CWBA-1468

    /**
     * The sample databases of packages the Plugin Manager no longer has, still served until this importer has removed
     * the package's samples and decided (name to the package's id); none by default.
     */
    default Map<String, String> retiringDatabases() throws IOException {
      return Map.of();
    }

    /**
     * Decides a database {@link #retiringDatabases} lists: {@code keep} (the package's connection stays) leaves its
     * files, served as a legacy database from the next start; otherwise it is stopped and its files are renamed
     * {@code *.removed}, never deleted.
     */
    default void decideDatabase( String name, boolean keep ) throws IOException {
    }
  }

  /** Something wrong with one package: logged, counted, and the package is tried again at the next start. */
  static final class Failure extends Exception {
    private static final long serialVersionUID = 1L;

    Failure( String message ) {
      super( message );
    }

    Failure( String message, Throwable cause ) {
      super( message, cause );
    }
  }

  private SamplePackages() {
  }

  /**
   * Handles every installed samples package. Never throws: a failure is logged, recorded and counted.
   *
   * @return one line per package, for the log
   */
  public static List<String> run( Environment env ) {
    List<String> lines = new ArrayList<>();
    List<Installed> packages;
    try {
      packages = env.installed();
    } catch ( IOException | RuntimeException e ) {
      log.error( "Samples packages: can't list the installed packages: {}", e.toString() );
      return lines;
    }
    for ( Installed p : packages ) {
      try {
        lines.add( handle( env, p ) );
      } catch ( RuntimeException | LinkageError e ) {
        // a bug, not a failure of the package: never stop the others or the start
        log.error( "Samples package {}: {}", p.id(), e.toString(), e );
        lines.add( p.id() + ": " + e );
      }
    }
    // CWBA-1121: a record whose package the Plugin Manager hasn't any more (removed, not turned off): its samples go
    Set<String> handled = new HashSet<>();
    packages.forEach( p -> handled.add( p.id() ) );
    List<String> records;
    try {
      records = env.recordIds();
    } catch ( IOException | RuntimeException e ) {
      log.error( "Samples packages: can't list the records: {}", e.toString() );
      return lines;
    }
    for ( String id : records ) {
      if ( handled.contains( id ) ) {
        continue;
      }
      try {
        if ( !env.isInstalled( id ) ) {
          lines.add( SampleRemovals.removePackage( env, id ) );
        }
      } catch ( IOException | RuntimeException | LinkageError e ) {
        log.error( "Samples package {}: its removal failed, and is tried again at the next start: {}", id, e.toString(), e );
        lines.add( id + ": removal failed (" + e + ")" );
      }
    }
    // CWBA-1468: a database whose package left the Plugin Manager without ever importing (no record): nothing is kept
    try {
      for ( Map.Entry<String, String> db : env.retiringDatabases().entrySet() ) {
        if ( !records.contains( db.getValue() ) && !env.isInstalled( db.getValue() ) ) {
          env.decideDatabase( db.getKey(), false );
          SamplesAudit.line( "database-renamed", db.getValue(), "", "database:" + db.getKey() + " (the package left without "
            + "importing; its files are renamed, not deleted)" );
        }
      }
    } catch ( IOException | RuntimeException e ) {
      log.error( "Samples packages: a sample database of a removed package can't be decided: {}", e.toString(), e );
    }
    return lines;
  }

  static String handle( Environment env, Installed p ) {
    ObjectNode record = readRecord( env, p.id() );
    boolean sameVersion = p.version().equals( record.path( "version" ).asText( null ) );
    // CWBA-1127: Restore samples is a request to try again, so it also starts a stopped package again
    JsonNode restore = record.path( SampleState.RESTORE ).isObject() ? record.get( SampleState.RESTORE ).deepCopy() : null;
    int failed = sameVersion && restore == null ? record.path( "failedStarts" ).asInt( 0 ) : 0;
    if ( failed >= MAX_FAILED_STARTS ) {
      String why = record.path( "lastFailure" ).asText( "" );
      log.warn( "Samples package {} {}: not tried again, it failed at {} starts in a row ({}). Install another version "
        + "of the package to try again.", p.id(), p.version(), failed, why );
      return p.id() + ": stopped after " + failed + " failed starts";
    }
    record.put( "formatVersion", RECORD_FORMAT );
    record.put( "id", p.id() );
    record.put( "version", p.version() );
    record.remove( "removing" );                       // installed again before its removal ended
    ObjectNode pieces = record.has( "pieces" ) && record.get( "pieces" ).isObject() ? (ObjectNode) record.get( "pieces" )
      : record.putObject( "pieces" );
    Counts counts = new Counts();
    if ( restore != null ) {
      record.remove( "stopped" );
      record.put( "failedStarts", 0 );
    }
    try {
      importNew( env, p, record, pieces, counts );
      record.put( "failedStarts", 0 );
      record.remove( "lastFailure" );
      record.remove( "stopped" );
      record.put( "lastStart", env.now().toString() );
      if ( counts.changed() ) {
        ObjectNode last = record.putObject( "lastChange" );
        last.put( "at", env.now().toString() );
        last.put( "imported", counts.imported );
        last.put( "adopted", counts.adopted );
        last.put( "kept", counts.kept );
        last.put( "replaced", counts.replaced );
        last.put( "removed", counts.removed );
      }
      record.remove( SampleState.RESTORE );
      writeRecord( env, p.id(), record );
      String line = p.id() + " " + p.version() + ": " + counts;
      if ( restore != null ) {
        auditRestore( p, restore, counts, null );
      }
      if ( counts.changed() ) {
        SamplesAudit.line( "import", p.id(), p.version(), counts.toString() );
        log.info( "Samples package {}", line );
      }
      return line;
    } catch ( Failure | IOException | RuntimeException e ) {
      int now = failed + 1;
      record.put( "failedStarts", now );
      record.put( "lastFailure", String.valueOf( e.getMessage() ) );
      record.put( "lastStart", env.now().toString() );
      if ( now >= MAX_FAILED_STARTS ) {
        record.put( "stopped", true );
      }
      // the request is used up either way: what it dropped from the record and didn't bring back yet is not in the
      // record any more, so the next starts import it as any new piece
      record.remove( SampleState.RESTORE );
      try {
        writeRecord( env, p.id(), record );          // with what was imported before the failure
      } catch ( IOException | RuntimeException w ) {
        log.error( "Samples package {}: can't write its record: {}", p.id(), w.toString() );
      }
      if ( restore != null ) {
        auditRestore( p, restore, counts, e.getMessage() );
      }
      String what = now >= MAX_FAILED_STARTS ? "stopped" : "failed";
      SamplesAudit.line( what, p.id(), p.version(), "start=" + now + " " + counts + " reason=" + e.getMessage() );
      log.error( "Samples package {} {}: {} (failed start {} of {}{}): {}", p.id(), p.version(),
        now >= MAX_FAILED_STARTS ? "stopped" : "will be tried again at the next start", now, MAX_FAILED_STARTS,
        now >= MAX_FAILED_STARTS ? "; not tried again until another version is installed" : "", e.getMessage() );
      return p.id() + ": " + what + " (" + e.getMessage() + ")";
    }
  }

  /** One audit line for a Restore samples request, at the start that used it, with who asked (CWBA-1127). */
  private static void auditRestore( Installed p, JsonNode restore, Counts counts, String failure ) {
    String detail = "requested by " + restore.path( "by" ).asText( "?" ) + " at " + restore.path( "requestedAt" ).asText( "?" )
      + "; missing=" + counts.restored.size() + " imported=" + counts.imported
      + ( failure == null ? "" : " failed=" + failure );
    SamplesAudit.line( "restore", p.id(), p.version(), detail );
    log.info( "Samples package {} {}: Restore samples {}", p.id(), p.version(), detail );
  }

  /** What one start did with a package. */
  static final class Counts {
    int imported;
    int adopted;
    int kept;
    int removed;
    int replaced;
    /** CWBA-1127: the record entries a Restore samples request dropped, as their piece was missing. */
    final List<String> restored = new ArrayList<>();

    boolean changed() {
      return imported + adopted + kept + removed + replaced > 0;
    }

    @Override
    public String toString() {
      return "imported=" + imported + " adopted=" + adopted + " kept=" + kept + ( replaced > 0 ? " replaced=" + replaced : "" )
        + ( removed > 0 ? " removed=" + removed : "" );
    }
  }

  // ------------------------------------------------------------------------------------------------ one package

  /** One piece of samples.json. */
  record Piece( String group, String kind, String name, String sha256, String dataSource ) {

    /** The piece's key in the record. */
    String key() {
      return kind + ":" + name;
    }
  }

  static void importNew( Environment env, Installed p, ObjectNode record, ObjectNode pieces, Counts counts )
    throws Failure, IOException {
    Path samples = p.folder().resolve( "samples" );
    byte[] indexBytes = readPlain( samples.resolve( "samples.json" ) );
    Map<String, String> sums = env.installedChecksums( p.folder() ).orElseThrow( () -> new Failure(
      "the Plugin Manager's checksums of the package are missing" ) );
    check( sums, "samples/samples.json", indexBytes );
    JsonNode index = parse( indexBytes );
    int format = index.path( "formatVersion" ).asInt( -1 );
    if ( format != SAMPLES_FORMAT && format != SAMPLES_FORMAT_ROLES ) {
      throw new Failure( "samples.json has format " + index.path( "formatVersion" ) + ", this server reads " + SAMPLES_FORMAT
        + " and " + SAMPLES_FORMAT_ROLES );
    }
    if ( !p.id().equals( index.path( "id" ).asText() ) ) {
      throw new Failure( "samples.json is for " + index.path( "id" ).asText() + ", not " + p.id() );
    }
    String folder = index.path( "folder" ).asText( "" );
    if ( !folder.startsWith( "/public/" ) || folder.contains( ".." ) || folder.contains( "\\" ) || folder.endsWith( "/" ) ) {
      throw new Failure( "samples.json names the folder '" + folder + "', which isn't a folder under /public" );
    }
    record.put( "folder", folder );                     // for the removal, when samples.json is gone with the package
    Map<String, List<String>> earlier = new TreeMap<>();
    index.path( "earlierVersions" ).fields().forEachRemaining( e -> {
      List<String> l = new ArrayList<>();
      e.getValue().forEach( h -> l.add( h.asText() ) );
      earlier.put( e.getKey(), l );
    } );
    Map<String, List<Piece>> byGroup = new LinkedHashMap<>();
    Map<String, String> zips = new LinkedHashMap<>();
    Map<String, List<String>> needs = new LinkedHashMap<>();
    for ( JsonNode g : index.path( "groups" ) ) {
      String zip = g.path( "zip" ).asText();
      if ( !ZIP_NAME.matcher( zip ).matches() ) {
        throw new Failure( "samples.json names the zip '" + zip + "'" );
      }
      zips.put( g.path( "id" ).asText(), zip );
      byGroup.put( g.path( "id" ).asText(), new ArrayList<>() );
      List<String> types = new ArrayList<>();
      g.path( "needs" ).forEach( t -> types.add( t.asText().toLowerCase( java.util.Locale.ROOT ) ) );
      needs.put( g.path( "id" ).asText(), types );
    }
    List<Piece> roles = new ArrayList<>();
    for ( JsonNode n : index.path( "pieces" ) ) {
      String kind = n.path( "kind" ).asText();
      String name = kind.equals( "file" ) ? n.path( "path" ).asText() : n.path( "id" ).asText();
      if ( kind.equals( "role" ) ) {
        // CWBA-1123: a data role is in no group zip; its permissions are in roles.json
        if ( format != SAMPLES_FORMAT_ROLES ) {
          throw new Failure( "samples.json has a role piece but format " + format + ", not " + SAMPLES_FORMAT_ROLES );
        }
        roles.add( new Piece( "roles", kind, name, n.path( "sha256" ).asText( "" ), "" ) );
        continue;
      }
      if ( kind.equals( "file" ) && !name.startsWith( folder + "/" ) ) {
        throw new Failure( "the piece " + name + " is outside the package's folder " + folder );
      }
      Piece piece = new Piece( n.path( "group" ).asText(), kind, name, n.path( "sha256" ).asText( "" ),
        n.path( "dataSource" ).asText( "" ) );
      List<Piece> list = byGroup.get( piece.group() );
      if ( list == null ) {
        throw new Failure( "the piece " + piece.key() + " is in the group " + piece.group() + ", which samples.json hasn't" );
      }
      list.add( piece );
    }
    // a connection has no checksum in samples.json: the package's own is its group's data source, by its fields; its
    // password is kept in memory only, to tell whether a user changed the server's (never stored, logged or returned)
    Map<String, String> passwords = new LinkedHashMap<>();
    for ( Map.Entry<String, List<Piece>> group : byGroup.entrySet() ) {
      List<Piece> list = group.getValue();
      for ( int i = 0; i < list.size(); i++ ) {
        Piece piece = list.get( i );
        if ( piece.kind().equals( "connection" ) && piece.sha256().isEmpty() ) {
          String zip = zips.get( group.getKey() );
          byte[] zipBytes = readPlain( samples.resolve( zip ) );
          check( sums, "samples/" + zip, zipBytes );
          list.set( i, new Piece( piece.group(), piece.kind(), piece.name(), packageConnection( zipBytes, piece.name() ),
            piece.dataSource() ) );
          passwords.put( piece.name(), packageConnectionPassword( zipBytes, piece.name() ) );
        }
      }
    }

    // CWBA-1120: a group is wanted when the server serves every content type it needs (shared needs none). One that
    // isn't waits: it is imported at the first start after its engine arrives, as nothing of it is in the record
    Set<String> served = new HashSet<>();
    for ( String t : env.servedTypes() ) {
      served.add( t.toLowerCase( java.util.Locale.ROOT ) );
    }
    ObjectNode waiting = JSON.createObjectNode();
    for ( Map.Entry<String, List<String>> n : needs.entrySet() ) {
      List<String> missing = n.getValue().stream().filter( t -> !served.contains( t ) ).sorted().toList();
      if ( !missing.isEmpty() ) {
        missing.forEach( waiting.putArray( n.getKey() )::add );
      }
    }
    // CWBA-1126: the datasets' entry is theirs (importDatasets), not a group's
    JsonNode datasetsWaited = record.path( "waiting" ).path( DATASETS_GROUP );
    ObjectNode groupsBefore = record.path( "waiting" ).isObject() ? ( (ObjectNode) record.get( "waiting" ) ).deepCopy()
      : JSON.createObjectNode();
    groupsBefore.remove( DATASETS_GROUP );
    if ( !waiting.equals( groupsBefore ) && !( waiting.isEmpty() && groupsBefore.isEmpty() ) ) {
      if ( waiting.isEmpty() ) {
        log.info( "Samples package {} {}: every group's engine is there", p.id(), p.version() );
      } else {
        log.info( "Samples package {} {}: waiting for the content types {} (by group)", p.id(), p.version(), waiting );
      }
    }
    if ( !datasetsWaited.isMissingNode() ) {
      waiting.set( DATASETS_GROUP, datasetsWaited );
    }
    if ( waiting.isEmpty() ) {
      record.remove( "waiting" );
    } else {
      record.set( "waiting", waiting );
    }

    // CWBA-1127: Restore samples forgets the missing pieces of what can be imported now, before anything else
    List<Piece> datasets = datasetPieces( index );
    if ( record.path( SampleState.RESTORE ).isObject() ) {
      List<Piece> all = new ArrayList<>( roles );
      byGroup.values().forEach( all::addAll );
      all.addAll( datasets );
      counts.restored.addAll( SampleState.dropMissing( env, all, waiting, pieces ) );
    }

    // CWBA-1123: the data roles before the models that name them
    if ( !roles.isEmpty() ) {
      importRoles( env, p, samples, sums, roles, pieces, counts );
    }

    // shared first (the folder, the data source, models and catalogs), then the others, in the index's order
    for ( Map.Entry<String, List<Piece>> group : byGroup.entrySet() ) {
      if ( waiting.has( group.getKey() ) ) {
        removeWithoutEngine( env, p, folder, group.getValue(), pieces, counts );
        continue;
      }
      List<Piece> toImport = new ArrayList<>();
      List<Piece> toReplace = new ArrayList<>();
      for ( Piece piece : group.getValue() ) {
        if ( pieces.has( piece.key() ) ) {
          // handled at an earlier start: only an upgrade (CWBA-1121) touches it again
          upgrade( env, p, piece, (ObjectNode) pieces.get( piece.key() ), passwords, pieces, toReplace, counts );
          continue;
        }
        Optional<String> now = state( env, piece );
        if ( now.isEmpty() ) {
          toImport.add( piece );
        } else if ( ( ours( piece, now.get(), earlier ) || unsavedEarlierNode( env, piece, now.get(), earlier ) )
          && !passwordChanged( env, piece, passwords ) ) {
          ObjectNode adopted = entry( piece, "owned", now.get(), "adopted" );
          passwordCheck( env, piece, passwords, adopted );
          pieces.set( piece.key(), adopted );
          counts.adopted++;
        } else {
          pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept user version" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept user version)" );
        }
      }
      if ( !toReplace.isEmpty() ) {
        String zip = zips.get( group.getKey() );
        byte[] zipBytes = readPlain( samples.resolve( zip ) );
        check( sums, "samples/" + zip, zipBytes );
        SampleRemovals.replace( env, p, group.getKey(), zip, zipBytes, toReplace, pieces, counts );
      }
      if ( toImport.isEmpty() ) {
        continue;
      }
      String zip = zips.get( group.getKey() );
      byte[] zipBytes = readPlain( samples.resolve( zip ) );
      check( sums, "samples/" + zip, zipBytes );
      byte[] filtered = filter( zipBytes, toImport, env::folderExists );
      try {
        env.importZip( p.id() + "-" + zip, filtered );
      } catch ( Exception e ) {
        throw new Failure( group.getKey() + ": the import failed: " + e.getMessage(), e );
      }
      // the importer logs and goes on when one piece fails: what isn't there now wasn't imported
      List<String> missing = new ArrayList<>();
      for ( Piece piece : toImport ) {
        Optional<String> now = state( env, piece );
        if ( now.isPresent() ) {
          ObjectNode imported = entry( piece, "owned", now.get(), "imported" );
          passwordCheck( env, piece, passwords, imported );
          pieces.set( piece.key(), imported );
          counts.imported++;
        } else {
          missing.add( piece.key() );
        }
      }
      if ( !missing.isEmpty() ) {
        throw new Failure( group.getKey() + ": not in the repository after the import: " + String.join( ", ", missing ) );
      }
    }

    // CWBA-1126: the datasets, once their connection (shared) is there
    if ( !datasets.isEmpty() ) {
      importDatasets( env, p, record, samples, sums, datasets, pieces, counts );
    } else {
      removeWaiting( record, DATASETS_GROUP );
    }

    // CWBA-1121: what the record has and this version hasn't any more goes as on a removal of the package
    Set<String> inIndex = new HashSet<>();
    byGroup.values().forEach( l -> l.forEach( pc -> inIndex.add( pc.key() ) ) );
    roles.forEach( pc -> inIndex.add( pc.key() ) );
    datasets.forEach( pc -> inIndex.add( pc.key() ) );
    List<String> gone = new ArrayList<>();
    pieces.fieldNames().forEachRemaining( k -> {
      if ( !inIndex.contains( k ) ) {
        gone.add( k );
      }
    } );
    if ( !gone.isEmpty() ) {
      SampleRemovals.remove( env, p.id(), p.version(), folder, gone, pieces, counts, false );
    }
  }

  /**
   * A piece the record has, at a later start (CWBA-1121). When the package's version of it changed (an upgrade):
   * unchanged in the repository, it is replaced; changed by a user, it is kept; deleted by a user, it stays deleted.
   * A connection is never replaced: one whose password a user changed is kept as edited.
   */
  static void upgrade( Environment env, Installed p, Piece piece, ObjectNode entry, Map<String, String> passwords,
                       ObjectNode pieces, List<Piece> toReplace, Counts counts ) throws IOException, Failure {
    if ( !"owned".equals( entry.path( "state" ).asText() ) ) {
      return;                                          // kept: never touched again
    }
    if ( piece.kind().equals( "connection" ) ) {
      if ( passwordChanged( env, piece, passwords, entry ) ) {
        Optional<String> now = state( env, piece );
        pieces.set( piece.key(), entry( piece, "kept", now.orElse( entry.path( "stored" ).asText() ), "kept user version" ) );
        counts.kept++;
        SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept user version: its password was changed)" );
      } else if ( !entry.has( "passwordCheck" ) ) {
        passwordCheck( env, piece, passwords, entry );  // a record from before CWBA-1121
      }
      if ( !piece.sha256().equals( entry.path( "packageSha256" ).asText() ) && pieces.path( piece.key() ).path( "state" )
        .asText().equals( "owned" ) ) {
        log.info( "Samples package {} {}: the package's connection {} changed; the server's isn't replaced", p.id(),
          p.version(), piece.name() );
        entry.put( "packageSha256", piece.sha256() );
      }
      return;
    }
    if ( piece.sha256().isEmpty() || piece.sha256().equals( entry.path( "packageSha256" ).asText() ) ) {
      return;                                          // the same in this version
    }
    Optional<String> now = state( env, piece );
    if ( now.isEmpty() ) {
      return;                                          // deleted by a user: stays deleted, also after an upgrade (Q4)
    }
    if ( now.get().equals( entry.path( "stored" ).asText() ) ) {
      toReplace.add( piece );
    } else {
      pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept user version" ) );
      counts.kept++;
      SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept, edited: not replaced by the new version)" );
    }
  }

  // ------------------------------------------------------------------------------------------------ sample users

  /** A sample user an installed package offers: its name and roles, never a password. */
  public record SampleUser( String name, List<String> roles ) {
  }

  /** An installed samples package and the sample users it offers (CWBA-1123). */
  public record Offer( String id, String version, String business, List<SampleUser> users ) {
  }

  private static final Pattern USER_NAME = Pattern.compile( "[a-z][a-z0-9_-]{0,30}" );

  /**
   * The installed, enabled samples packages and their {@code sampleUsers}, for the console's Sample users dialog. Only
   * a {@code samples.json} the Plugin Manager installed as it is; a package whose one can't be read or was changed is
   * left out, with a WARN. A user name or role that isn't one a package may give is left out too.
   */
  public static List<Offer> offers( Environment env ) throws IOException {
    List<Offer> out = new ArrayList<>();
    for ( Installed p : env.installed() ) {
      try {
        byte[] indexBytes = readPlain( p.folder().resolve( "samples" ).resolve( "samples.json" ) );
        Map<String, String> sums = env.installedChecksums( p.folder() ).orElseThrow( () -> new Failure(
          "the Plugin Manager's checksums of the package are missing" ) );
        check( sums, "samples/samples.json", indexBytes );
        JsonNode index = parse( indexBytes );
        List<SampleUser> users = new ArrayList<>();
        for ( JsonNode u : index.path( "sampleUsers" ) ) {
          String name = u.path( "name" ).asText( "" );
          if ( !USER_NAME.matcher( name ).matches() ) {
            continue;
          }
          List<String> roles = new ArrayList<>();
          u.path( "roles" ).forEach( r -> {
            if ( ROLE_NAME.matcher( r.asText() ).matches() ) {
              roles.add( r.asText() );
            }
          } );
          users.add( new SampleUser( name, List.copyOf( roles ) ) );
        }
        out.add( new Offer( p.id(), p.version(), index.path( "business" ).asText( "" ), List.copyOf( users ) ) );
      } catch ( Failure | IOException | RuntimeException e ) {
        log.warn( "Samples package {}: its sample users can't be offered: {}", p.id(), e.getMessage() );
      }
    }
    return out;
  }

  // ------------------------------------------------------------------------------------------------ datasets

  /** In {@code waiting}: the datasets, with what they wait for (data-access, an administrator, their connection). */
  static final String DATASETS_GROUP = "datasets";
  private static final Pattern DATASET_ID = Pattern.compile( "[a-z0-9][a-z0-9-]{0,63}" );

  /** samples.json's top-level {@code datasets}: one piece each (key {@code dataset:<id>}); their definitions are files. */
  static List<Piece> datasetPieces( JsonNode index ) throws Failure {
    List<Piece> out = new ArrayList<>();
    Set<String> ids = new HashSet<>();
    for ( JsonNode d : index.path( "datasets" ) ) {
      String id = d.path( "id" ).asText( "" );
      if ( !DATASET_ID.matcher( id ).matches() ) {
        throw new Failure( "samples.json names the dataset '" + id + "'" );
      }
      if ( !( "datasets/" + id + ".json" ).equals( d.path( "file" ).asText() ) ) {
        throw new Failure( "the dataset " + id + "'s definition must be samples/datasets/" + id + ".json" );
      }
      if ( !ids.add( id ) ) {
        throw new Failure( "samples.json has the dataset " + id + " twice" );
      }
      out.add( new Piece( DATASETS_GROUP, "dataset", id, d.path( "sha256" ).asText( "" ), d.path( "connection" ).asText( "" ) ) );
    }
    return out;
  }

  private static void waitFor( Installed p, ObjectNode record, String what ) {
    ObjectNode waiting = record.has( "waiting" ) && record.get( "waiting" ).isObject() ? (ObjectNode) record.get( "waiting" )
      : record.putObject( "waiting" );
    if ( !waiting.path( DATASETS_GROUP ).path( 0 ).asText( "" ).equals( what ) ) {
      log.info( "Samples package {} {}: its datasets wait for {}", p.id(), p.version(), what );
    }
    waiting.putArray( DATASETS_GROUP ).add( what );
  }

  private static void removeWaiting( ObjectNode record, String group ) {
    if ( record.path( "waiting" ).isObject() ) {
      ( (ObjectNode) record.get( "waiting" ) ).remove( group );
      if ( record.get( "waiting" ).isEmpty() ) {
        record.remove( "waiting" );
      }
    }
  }

  /**
   * CWBA-1126: the package's sample datasets, through data-access's installer, as the first administrator (who becomes
   * the owner). They wait, and nothing fails, while data-access isn't there, no administrator is, or a dataset's
   * connection isn't. A dataset data-access's old installer put there (its marker lists it) is adopted; one it had put
   * there that an administrator deleted is recorded so that it never comes back. A dataset of that id that is there
   * otherwise is kept as it is ("kept user version"). One in the record is never installed again; a new version of the
   * package replaces it only when nobody changed it (the CWBA-1121 rules).
   */
  static void importDatasets( Environment env, Installed p, ObjectNode record, Path samples, Map<String, String> sums,
                              List<Piece> datasets, ObjectNode pieces, Counts counts ) throws Failure, IOException {
    // the definitions are checked first, whether or not they can be installed at this start
    Map<String, byte[]> definitions = new LinkedHashMap<>();
    for ( Piece d : datasets ) {
      String path = "datasets/" + d.name() + ".json";
      byte[] bytes = readPlain( samples.resolve( path ) );
      check( sums, "samples/" + path, bytes );
      if ( !sha256( bytes ).equals( d.sha256() ) ) {
        throw new Failure( "the dataset " + d.name() + "'s definition isn't the one samples.json describes" );
      }
      definitions.put( d.name(), bytes );
    }
    Optional<SampleDatasetInstaller> hook = env.datasetInstaller();
    if ( hook.isEmpty() ) {
      waitFor( p, record, "data-access" );               // never installed twice: the old installer, if any, is on its own
      return;
    }
    SampleDatasetInstaller installer = hook.get();

    // once: what data-access's old installer put there (its marker), so a deleted one doesn't come back
    Set<String> marked = new HashSet<>();
    Optional<byte[]> marker = env.oldDatasetsMarker();
    if ( marker.isPresent() ) {
      try {
        JSON.readTree( marker.get() ).path( "installed" ).fieldNames().forEachRemaining( marked::add );
      } catch ( IOException e ) {
        log.warn( "Samples package {}: data-access's old record of the sample datasets can't be read; none is adopted: {}",
          p.id(), e.getMessage() );
      }
    }

    Optional<String> admin = Optional.empty();
    boolean waitingForConnection = false;
    for ( Piece d : datasets ) {
      JsonNode had = pieces.get( d.key() );
      Optional<String> now = installer.state( d.name() );
      if ( had != null ) {
        // in the record: never installed again; an upgrade replaces it only when nobody changed it
        if ( !"owned".equals( had.path( "state" ).asText() ) || d.sha256().equals( had.path( "packageSha256" ).asText() )
          || now.isEmpty() ) {
          continue;                                    // kept, the same in this version, or deleted by a user
        }
        if ( !now.get().equals( had.path( "stored" ).asText() ) ) {
          pieces.set( d.key(), entry( d, "kept", now.get(), "kept user version" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), d.key() + " (kept, edited: not replaced by the new version)" );
          continue;
        }
        if ( admin.isEmpty() && ( admin = installer.firstAdministrator() ).isEmpty() ) {
          waitFor( p, record, "an administrator" );
          return;
        }
        Optional<String> after = installer.install( d.name(), definitions.get( d.name() ), admin.get(), true );
        if ( after.isEmpty() ) {
          waitingForConnection = true;
          continue;
        }
        pieces.set( d.key(), entry( d, "owned", after.get(), "replaced" ) );
        counts.replaced++;
        SamplesAudit.line( "replaced", p.id(), p.version(), d.key() );
        continue;
      }
      if ( marked.contains( d.name() ) && !counts.restored.contains( d.key() ) ) {
        if ( now.isPresent() ) {
          pieces.set( d.key(), entry( d, "owned", now.get(), "adopted" ) );
          counts.adopted++;
        } else {
          pieces.set( d.key(), entry( d, "kept", "", "kept: deleted before the samples packages" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), d.key() + " (kept: deleted before the samples packages; "
            + "it doesn't come back)" );
        }
        continue;
      }
      if ( now.isPresent() ) {
        pieces.set( d.key(), entry( d, "kept", now.get(), "kept user version" ) );
        counts.kept++;
        SamplesAudit.line( "kept", p.id(), p.version(), d.key() + " (kept user version: a dataset of that id is there)" );
        continue;
      }
      if ( admin.isEmpty() && ( admin = installer.firstAdministrator() ).isEmpty() ) {
        waitFor( p, record, "an administrator" );
        return;
      }
      Optional<String> after;
      try {
        after = installer.install( d.name(), definitions.get( d.name() ), admin.get(), false );
      } catch ( IOException e ) {
        throw new Failure( "the dataset " + d.name() + " can't be installed: " + e.getMessage(), e );
      }
      if ( after.isEmpty() ) {
        waitingForConnection = true;
        continue;
      }
      pieces.set( d.key(), entry( d, "owned", after.get(), "imported" ) );
      counts.imported++;
      SamplesAudit.line( "import", p.id(), p.version(), d.key() + " (as " + admin.get() + ")" );
    }
    if ( waitingForConnection ) {
      waitFor( p, record, "their connection" );
    } else {
      removeWaiting( record, DATASETS_GROUP );
    }
  }

  // ------------------------------------------------------------------------------------------------ data roles

  /** {@code sha256} of a permission list, sorted and without repeats, one per line: a role's state and its piece's hash. */
  static String permissionsHash( java.util.Collection<String> permissions ) {
    return sha256( String.join( "\n", new java.util.TreeSet<>( permissions ) ).getBytes( StandardCharsets.UTF_8 ) );
  }

  /** {@code sha256:<hex>} of the role's permissions; empty when there is no such role. */
  static Optional<String> roleState( Environment env, String role ) throws IOException {
    return env.rolePermissions( role ).map( l -> "sha256:" + permissionsHash( l ) );
  }

  /** The package's roles.json, checked against the role pieces: name to permissions. */
  static Map<String, List<String>> readRoles( Path samples, Map<String, String> sums, List<Piece> roles )
    throws Failure, IOException {
    byte[] bytes = readPlain( samples.resolve( "roles.json" ) );
    check( sums, ROLES_JSON, bytes );
    JsonNode list;
    try {
      list = JSON.readTree( bytes ).path( "roles" );
    } catch ( IOException e ) {
      throw new Failure( "roles.json can't be read: " + e.getMessage(), e );
    }
    Map<String, List<String>> out = new LinkedHashMap<>();
    for ( JsonNode r : list ) {
      String name = r.path( "name" ).asText( "" );
      if ( !ROLE_NAME.matcher( name ).matches() ) {
        throw new Failure( "roles.json names the role '" + name + "'" );
      }
      List<String> permissions = new ArrayList<>();
      for ( JsonNode x : r.path( "permissions" ) ) {
        if ( !PERMISSION.matcher( x.asText() ).matches() ) {
          throw new Failure( "roles.json gives " + name + " the permission '" + x.asText() + "'" );
        }
        permissions.add( x.asText() );
      }
      if ( out.put( name, List.copyOf( new java.util.TreeSet<>( permissions ) ) ) != null ) {
        throw new Failure( "roles.json has the role " + name + " twice" );
      }
    }
    Set<String> declared = new HashSet<>();
    for ( Piece r : roles ) {
      List<String> permissions = out.get( r.name() );
      if ( permissions == null ) {
        throw new Failure( "samples.json has the role " + r.name() + ", which roles.json hasn't" );
      }
      if ( !permissionsHash( permissions ).equals( r.sha256() ) ) {
        throw new Failure( "the role " + r.name() + " in roles.json isn't the one samples.json describes" );
      }
      declared.add( r.name() );
    }
    if ( !declared.equals( out.keySet() ) ) {
      throw new Failure( "roles.json has roles samples.json doesn't describe" );
    }
    return out;
  }

  /**
   * CWBA-1123: the package's data roles, before its models. A missing role is created with its permissions and read
   * back ("imported"); an existing one is never changed: "adopted" when it has the package's permissions, "kept user
   * version" otherwise. Where the user store can't create roles, the role is recorded as kept, with one WARN, and the
   * package goes on: its models still import, their grants match nobody. At a later start, a role whose permissions
   * the new version changed gets them only when nobody changed the server's ("replaced"), as files are.
   */
  static void importRoles( Environment env, Installed p, Path samples, Map<String, String> sums, List<Piece> roles,
                           ObjectNode pieces, Counts counts ) throws Failure, IOException {
    Map<String, List<String>> permissions = readRoles( samples, sums, roles );
    boolean readOnlyLogged = false;
    for ( Piece r : roles ) {
      List<String> wanted = permissions.get( r.name() );
      JsonNode had = pieces.get( r.key() );
      if ( had != null ) {
        if ( !"owned".equals( had.path( "state" ).asText() ) || r.sha256().equals( had.path( "packageSha256" ).asText() ) ) {
          continue;                                    // kept, or the same in this version
        }
        Optional<String> now = roleState( env, r.name() );
        if ( now.isEmpty() ) {
          continue;                                    // deleted by a user: stays deleted
        }
        if ( now.get().equals( had.path( "stored" ).asText() ) ) {
          env.setRolePermissions( r.name(), wanted );
          Optional<String> after = roleState( env, r.name() );
          if ( after.isEmpty() || !after.get().equals( "sha256:" + r.sha256() ) ) {
            throw new Failure( "the role " + r.name() + " doesn't have the new version's permissions after the upgrade" );
          }
          pieces.set( r.key(), entry( r, "owned", after.get(), "replaced" ) );
          counts.replaced++;
          SamplesAudit.line( "replaced", p.id(), p.version(), r.key() );
        } else {
          pieces.set( r.key(), entry( r, "kept", now.get(), "kept user version" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), r.key() + " (kept, edited: not changed by the new version)" );
        }
        continue;
      }
      Optional<String> now = roleState( env, r.name() );
      if ( now.isPresent() ) {
        if ( now.get().equals( "sha256:" + r.sha256() ) ) {
          pieces.set( r.key(), entry( r, "owned", now.get(), "adopted" ) );
          counts.adopted++;
        } else {
          pieces.set( r.key(), entry( r, "kept", now.get(), "kept user version" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), r.key() + " (kept user version: the role is there already)" );
        }
        continue;
      }
      if ( !env.createRole( r.name(), wanted ) ) {
        if ( !readOnlyLogged ) {
          log.warn( "Samples package {} {}: this server's user store can't create roles, so the package's data roles "
            + "aren't created; its models are imported, and their role grants match only roles the user store has",
            p.id(), p.version() );
          readOnlyLogged = true;
        }
        pieces.set( r.key(), entry( r, "kept", "", "kept: roles are read-only here" ) );
        counts.kept++;
        SamplesAudit.line( "kept", p.id(), p.version(), r.key() + " (kept: the user store's roles are read-only)" );
        continue;
      }
      Optional<String> after = roleState( env, r.name() );
      if ( after.isEmpty() ) {
        throw new Failure( "the role " + r.name() + " isn't there after it was created" );
      }
      pieces.set( r.key(), entry( r, "owned", after.get(), "imported" ) );
      counts.imported++;
      SamplesAudit.line( "import", p.id(), p.version(), r.key() );
    }
  }

  /** Puts in the entry a salted hash of the package's connection password (a sample's, from the package). */
  static void passwordCheck( Environment env, Piece piece, Map<String, String> passwords, ObjectNode entry ) {
    if ( !piece.kind().equals( "connection" ) || !passwords.containsKey( piece.name() ) ) {
      return;
    }
    String salt = salt();
    entry.put( "passwordCheck", salt + ":" + env.passwordHash( salt, passwords.get( piece.name() ) ) );
  }

  /** True when the server's connection has a password other than the package's (a user set it). */
  static boolean passwordChanged( Environment env, Piece piece, Map<String, String> passwords ) throws IOException {
    if ( !piece.kind().equals( "connection" ) || !passwords.containsKey( piece.name() ) ) {
      return false;
    }
    String salt = salt();
    Optional<String> now = env.connectionPasswordHash( piece.name(), salt );
    return now.isPresent() && !now.get().equals( env.passwordHash( salt, passwords.get( piece.name() ) ) );
  }

  /** As above, against the entry's check when it has one. */
  static boolean passwordChanged( Environment env, Piece piece, Map<String, String> passwords, JsonNode entry )
    throws IOException {
    Optional<Boolean> byCheck = passwordChangedByRecord( env, piece.name(), entry );
    return byCheck.orElse( passwordChanged( env, piece, passwords ) );
  }

  /** From the entry's salted hash: changed or not; empty when the entry has no check, or the connection is gone. */
  static Optional<Boolean> passwordChangedByRecord( Environment env, String connection, JsonNode entry ) throws IOException {
    String check = entry.path( "passwordCheck" ).asText( "" );
    int colon = check.indexOf( ':' );
    if ( colon <= 0 ) {
      return Optional.empty();
    }
    Optional<String> now = env.connectionPasswordHash( connection, check.substring( 0, colon ) );
    return now.map( h -> !h.equals( check.substring( colon + 1 ) ) );
  }

  private static String salt() {
    byte[] b = new byte[16];
    new java.security.SecureRandom().nextBytes( b );
    return HexFormat.of().formatHex( b );
  }

  /**
   * A group whose engine is gone (CWBA-1120, with CWBA-1121's rules): each of its files the importer wrote is removed
   * when it is unchanged (its state is what the record stored) and dropped from the record, so it comes back with
   * the engine. One a user changed is kept ("kept user version"); one a user deleted stays deleted. Then the group's
   * folders inside the package's folder go, when empty.
   */
  static void removeWithoutEngine( Environment env, Installed p, String packageFolder, List<Piece> group,
                                   ObjectNode pieces, Counts counts ) throws IOException {
    Set<String> folders = new java.util.TreeSet<>( java.util.Comparator.reverseOrder() );   // deepest first
    Optional<Set<String>> scheduled = null;           // asked once, when there is something to remove
    for ( Piece piece : group ) {
      JsonNode entry = pieces.path( piece.key() );
      if ( !piece.kind().equals( "file" ) || !"owned".equals( entry.path( "state" ).asText() ) ) {
        continue;                                      // never written, or kept: nothing to do
      }
      Optional<String> now = env.fileState( piece.name() );
      if ( now.isEmpty() ) {
        continue;                                      // deleted by a user: stays deleted, and stays in the record
      }
      if ( now.get().equals( entry.path( "stored" ).asText() ) ) {
        if ( scheduled == null ) {
          scheduled = env.scheduledFiles();
        }
        if ( scheduled.isEmpty() ) {
          // nothing is removed without knowing: the record stays as it is, and the next start asks again
          log.warn( "Samples package {} {}: {} isn't removed, as the schedules can't be checked", p.id(), p.version(),
            piece.name() );
          continue;
        }
        if ( scheduled.get().contains( piece.name() ) ) {
          pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept: scheduled" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept: scheduled; its engine is gone)" );
          continue;
        }
        env.deleteFile( piece.name() );
        pieces.remove( piece.key() );
        counts.removed++;
        SamplesAudit.line( "removed", p.id(), p.version(), piece.key() + " (its engine is gone)" );
        for ( String f = parent( piece.name() ); f.startsWith( packageFolder + "/" ); f = parent( f ) ) {
          folders.add( f );
        }
      } else {
        pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept user version" ) );
        counts.kept++;
        SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept user version; its engine is gone)" );
      }
    }
    for ( String f : folders ) {
      env.deleteFolderIfEmpty( f );
    }
  }

  static String parent( String path ) {
    int slash = path.lastIndexOf( '/' );
    return slash <= 0 ? "" : path.substring( 0, slash );
  }

  /**
   * True when what is there is the package's version or one of its earlier ones (bytes only: never a node file). A
   * file's earlier versions are under its path, a catalog's under {@code catalog:<name>}, a model's under
   * {@code domain:<id>} (CWBA-1431).
   */
  static boolean ours( Piece piece, String state, Map<String, List<String>> earlier ) {
    if ( !state.startsWith( "sha256:" ) ) {
      return false;
    }
    String sha = state.substring( "sha256:".length() );
    if ( sha.equals( piece.sha256() ) ) {
      return true;
    }
    String key = earlierKey( piece );
    return key != null && earlier.getOrDefault( key, List.of() ).contains( sha );
  }

  /** The key of a piece's earlier versions in samples.json, or null for a kind that has none. */
  static String earlierKey( Piece piece ) {
    return switch ( piece.kind() ) {
      case "file" -> piece.name();
      case "catalog" -> "catalog:" + piece.name();
      case "domain" -> "domain:" + piece.name();
      default -> null;
    };
  }

  /**
   * CWBA-1431: a transformation or job an earlier samples.zip shipped (the package lists earlier versions for its path)
   * that nobody saved since the server imported it. The server keeps it as nodes, so no byte hash can match; the same
   * rule as the 1.0 samples clean-up ("as imported, never saved since").
   */
  static boolean unsavedEarlierNode( Environment env, Piece piece, String state, Map<String, List<String>> earlier )
    throws IOException {
    return piece.kind().equals( "file" ) && state.startsWith( "node:" ) && isNodeFile( piece.name() )
      && earlier.containsKey( piece.name() ) && env.savedOnlyByImport( piece.name() );
  }

  static boolean isNodeFile( String path ) {
    return NODE_FILES.contains( path.substring( path.lastIndexOf( '.' ) + 1 ).toLowerCase( java.util.Locale.ROOT ) );
  }

  static Optional<String> state( Environment env, Piece piece ) throws IOException, Failure {
    switch ( piece.kind() ) {
      case "file":
        return env.fileState( piece.name() );
      case "domain":
        return env.domainState( piece.name() );
      case "catalog":
        return env.catalogState( piece.name() );
      case "connection":
        return env.connectionState( piece.name() );
      default:
        throw new Failure( "samples.json has a piece of kind '" + piece.kind() + "', which this server doesn't know" );
    }
  }

  static ObjectNode entry( Piece piece, String state, String stored, String how ) {
    ObjectNode e = JSON.createObjectNode();
    e.put( "group", piece.group() );
    e.put( "state", state );
    e.put( "stored", stored );
    e.put( "how", how );
    if ( !piece.sha256().isEmpty() ) {
      e.put( "packageSha256", piece.sha256() );
    }
    return e;
  }

  // ------------------------------------------------------------------------------------------------ the zip

  /** Whether a repository folder exists, for {@link #filter}. */
  @FunctionalInterface
  interface FolderCheck {
    boolean exists( String path ) throws IOException;
  }

  /**
   * The group's zip with only the pieces to import: their manifest entries and files, the group's folders that aren't
   * there yet (entries and directory entries), and the information element. The data source, models and catalogs not
   * to import are left out of the manifest, so the import doesn't touch them. A folder that is there is left out too:
   * the importer never overwrites, and would only log that it exists.
   */
  static byte[] filter( byte[] zip, List<Piece> toImport ) throws Failure, IOException {
    return filter( zip, toImport, path -> false );
  }

  static byte[] filter( byte[] zip, List<Piece> toImport, FolderCheck folders ) throws Failure, IOException {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( zip ), StandardCharsets.UTF_8 ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        if ( entries.put( e.getName(), in.readAllBytes() ) != null ) {
          throw new Failure( "a group zip has " + e.getName() + " twice" );
        }
      }
    }
    byte[] manifestBytes = entries.get( "exportManifest.xml" );
    if ( manifestBytes == null ) {
      throw new Failure( "a group zip has no exportManifest.xml" );
    }
    Set<String> files = new HashSet<>();
    Set<String> domains = new HashSet<>();
    Set<String> catalogs = new HashSet<>();
    Set<String> connections = new HashSet<>();
    for ( Piece p : toImport ) {
      switch ( p.kind() ) {
        case "file" -> files.add( p.name().substring( 1 ) );
        case "domain" -> domains.add( p.name() );
        case "catalog" -> catalogs.add( p.name() );
        case "connection" -> connections.add( p.name() );
        default -> throw new Failure( "unknown piece kind " + p.kind() );
      }
    }
    Document manifest = parseXml( manifestBytes );
    Element root = manifest.getDocumentElement();
    Set<String> keepFiles = new HashSet<>();
    List<Node> drop = new ArrayList<>();
    for ( Node n = root.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( !( n instanceof Element ) ) {
        continue;
      }
      Element e = (Element) n;
      switch ( e.getTagName() ) {
        case "ExportManifestInformation":
          break;
        case "ExportManifestEntity": {
          String path = e.getAttribute( "path" );
          if ( isFolder( e ) ) {
            if ( folders.exists( "/" + path ) ) {
              drop.add( e );
            } else {
              keepFiles.add( path + "/" );
            }
          } else if ( files.contains( path ) ) {
            keepFiles.add( path );
          } else {
            drop.add( e );
          }
          break;
        }
        case "ExportManifestMetadata":
          if ( domains.contains( e.getAttribute( "domainId" ) ) ) {
            keepFiles.add( e.getAttribute( "file" ) );
          } else {
            drop.add( e );
          }
          break;
        case "ExportManifestMondrian":
          if ( catalogs.contains( text( e, "catalogName" ) ) ) {
            keepFiles.add( e.getAttribute( "file" ) );
          } else {
            drop.add( e );
          }
          break;
        case "ExportManifestDatasource":
          if ( !connections.contains( text( e, "name" ) ) ) {
            drop.add( e );
          }
          break;
        default:
          drop.add( e );                               // nothing else is taken from a samples package
      }
    }
    for ( Node n : drop ) {
      root.removeChild( n );
    }
    for ( String f : files ) {
      if ( !entries.containsKey( f ) ) {
        throw new Failure( "the group zip has no " + f );
      }
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out, StandardCharsets.UTF_8 ) ) {
      z.putNextEntry( new ZipEntry( "exportManifest.xml" ) );
      z.write( serialize( manifest ) );
      z.closeEntry();
      for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
        if ( keepFiles.contains( e.getKey() ) ) {
          z.putNextEntry( new ZipEntry( e.getKey() ) );
          z.write( e.getValue() );
          z.closeEntry();
        }
      }
    }
    return out.toByteArray();
  }

  private static boolean isFolder( Element entity ) {
    var md = entity.getElementsByTagName( "EntityMetaData" );
    return md.getLength() > 0 && "true".equals( ( (Element) md.item( 0 ) ).getAttribute( "isFolder" ) );
  }

  private static String text( Element e, String child ) {
    for ( Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName( (Element) n ).equals( child ) ) {
        return n.getTextContent().trim();
      }
    }
    return "";
  }

  private static Element childElement( Element e, String child ) {
    for ( Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName( (Element) n ).equals( child ) ) {
        return (Element) n;
      }
    }
    return null;
  }

  private static String localName( Element e ) {
    String tag = e.getTagName();
    return tag.substring( tag.indexOf( ':' ) + 1 );
  }

  /**
   * What identifies a connection, the same on the package's side and the server's: its type, host, database, user and
   * access, as {@code sha256:<hex>}. Never the password; never the port, which the server moves to its own HSQLDB port
   * for the bundled databases.
   */
  public static String connectionFields( String type, String host, String database, String user, String access ) {
    String joined = String.join( "\n", lower( type ), lower( host ), nz( database ), nz( user ), lower( access ) );
    return "sha256:" + sha256( joined.getBytes( StandardCharsets.UTF_8 ) );
  }

  private static String nz( String s ) {
    return s == null ? "" : s.trim();
  }

  private static String lower( String s ) {
    return nz( s ).toLowerCase( java.util.Locale.ROOT );
  }

  /** The password the package's connection {@code name} has in its group zip's manifest (a sample's). */
  static String packageConnectionPassword( byte[] zip, String name ) throws Failure, IOException {
    Element ds = packageDatasource( zip, name );
    return text( ds, "password" );
  }

  private static Element packageDatasource( byte[] zip, String name ) throws Failure, IOException {
    byte[] manifest = null;
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( zip ), StandardCharsets.UTF_8 ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        if ( e.getName().equals( "exportManifest.xml" ) ) {
          manifest = in.readAllBytes();
        }
      }
    }
    if ( manifest == null ) {
      throw new Failure( "a group zip has no exportManifest.xml" );
    }
    Element root = parseXml( manifest ).getDocumentElement();
    for ( Node n = root.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName( (Element) n ).equals( "ExportManifestDatasource" )
        && text( (Element) n, "name" ).equals( name ) ) {
        return (Element) n;
      }
    }
    throw new Failure( "the group zip's manifest has no data source " + name );
  }

  /** The package's own connection {@code name}: from its group zip's manifest, as {@link #connectionFields}. */
  static String packageConnection( byte[] zip, String name ) throws Failure, IOException {
    Element ds = packageDatasource( zip, name );
    Element type = childElement( ds, "databaseType" );
    String access = text( ds, "accessTypeValue" ).isEmpty() ? text( ds, "accessType" ) : text( ds, "accessTypeValue" );
    return connectionFields( type == null ? "" : text( type, "shortName" ), text( ds, "hostname" ),
      text( ds, "databaseName" ), text( ds, "username" ), access ).substring( "sha256:".length() );
  }

  static Document parseXml( byte[] xml ) throws Failure {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      f.setExpandEntityReferences( false );
      f.setNamespaceAware( true );   // the manifest's root is ns2:ExportManifest; keeps the namespace on the way out
      return f.newDocumentBuilder().parse( new ByteArrayInputStream( xml ) );
    } catch ( Exception e ) {
      throw new Failure( "a group's exportManifest.xml can't be read: " + e.getMessage(), e );
    }
  }

  static byte[] serialize( Document d ) throws Failure {
    try {
      TransformerFactory tf = TransformerFactory.newInstance();
      tf.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
      tf.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
      var t = tf.newTransformer();
      t.setOutputProperty( OutputKeys.ENCODING, "UTF-8" );
      StringWriter w = new StringWriter();
      t.transform( new DOMSource( d ), new StreamResult( w ) );
      return w.toString().getBytes( StandardCharsets.UTF_8 );
    } catch ( Exception e ) {
      throw new Failure( "can't write a group's manifest: " + e.getMessage(), e );
    }
  }

  // ------------------------------------------------------------------------------------------------ helpers

  static ObjectNode readRecord( Environment env, String id ) {
    try {
      Optional<String> text = env.readRecord( id );
      if ( text.isPresent() ) {
        JsonNode n = JSON.readTree( text.get() );
        if ( n instanceof ObjectNode && n.path( "formatVersion" ).asInt( -1 ) == RECORD_FORMAT ) {
          return (ObjectNode) n;
        }
        log.error( "Samples package {}: its record /etc/samples/{}.json isn't in a format this server reads; it is "
          + "started again, and nothing that is in the repository is overwritten", id, id );
      }
    } catch ( IOException | RuntimeException e ) {
      log.error( "Samples package {}: can't read its record ({}); nothing that is in the repository is overwritten",
        id, e.toString() );
    }
    return JSON.createObjectNode();
  }

  static void writeRecord( Environment env, String id, ObjectNode record ) throws IOException {
    env.writeRecord( id, JSON.writeValueAsString( record ) );
    // the record is in /etc, which the repository's REST API doesn't serve: DEBUG shows it (no secret is in it)
    log.debug( "Samples package {}: record {}", id, record );
  }

  /** A plain file of the package (no link), at most 64 MB. */
  static byte[] readPlain( Path file ) throws Failure, IOException {
    if ( !Files.isRegularFile( file, LinkOption.NOFOLLOW_LINKS ) ) {
      throw new Failure( file.getFileName() + " is missing from the package, or isn't a plain file" );
    }
    if ( Files.size( file ) > 64L << 20 ) {
      throw new Failure( file.getFileName() + " is larger than 64 MB" );
    }
    return Files.readAllBytes( file );
  }

  static void check( Map<String, String> sums, String path, byte[] bytes ) throws Failure {
    String want = sums.get( path );
    if ( want == null ) {
      throw new Failure( path + " isn't among the files the Plugin Manager installed" );
    }
    if ( !want.equalsIgnoreCase( sha256( bytes ) ) ) {
      throw new Failure( path + " was changed after the Plugin Manager installed it" );
    }
  }

  static JsonNode parse( byte[] json ) throws Failure {
    try {
      return JSON.readTree( json );
    } catch ( IOException e ) {
      throw new Failure( "samples.json can't be read: " + e.getMessage(), e );
    }
  }

  static boolean validId( String id ) {
    return id != null && ID.matcher( id ).matches();
  }

  static String sha256( byte[] b ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( b ) );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }
}
