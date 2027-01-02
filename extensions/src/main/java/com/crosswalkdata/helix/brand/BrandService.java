/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's brand (CWBA-1480, epic CWBA-1477): reads the published pack of a tenant from the brand folder, checks
 * it, works out brand.css and keeps the result in memory with a hash. Anything wrong with the stored pack (unreadable,
 * a newer schema, invalid) gives the Helix default and a problem flag for the administrators' banner; sign-in never
 * depends on the pack. Also the draft, publish, revert and reset, each as a new revision (the last {@value
 * BrandStore#KEEP} earlier ones are kept).
 *
 * <p>The folder is system/helix-brand, or the one in the {@value #ENV} environment variable (containers with a mounted
 * volume). Several server nodes share it through that folder; each node re-reads the published pointer at most every
 * {@link #RECHECK} and whenever it changed.
 */
public class BrandService {

  public static final String ENV = "HELIX_BRAND_DIR";
  public static final String DEFAULT_HASH = "0000000000000000";
  static final Duration RECHECK = Duration.ofSeconds( 2 );
  static final String TOKEN_MAP = "/com/crosswalkdata/helix/brand/token-map-v1.json";

  /** The problem codes of {@link Snapshot#problem()}. */
  public static final String UNREADABLE = "UNREADABLE";
  public static final String NEWER_SCHEMA = "NEWER_SCHEMA";
  public static final String INVALID = "INVALID";

  private static final Logger log = LoggerFactory.getLogger( BrandService.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static volatile BrandService server;

  /**
   * What is served: the published pack (or the Helix default), its revision and hash, brand.css and the served name of
   * every file. {@code problem} is set when the stored pack could not be used.
   */
  public record Snapshot( String tenant, int revision, String hash, boolean isDefault, BrandPack pack,
                          Map<String, String> assets, String css, String problem, String problemMessage,
                          JsonNode meta, Map<String, String> pngAssets, Map<String, byte[]> renditions ) {
    /** The served name of a pack file ({@code <sha256-32>.png}), or null. */
    public String asset( String path ) {
      return assets.get( path );
    }

    /**
     * The served name of a pack file as PNG or JPEG, for places that can't show SVG (e-mail, PDF, Keycloak, favicons):
     * the file itself, or for an SVG logo its PNG drawing (CWBA-1494). Null when there is none.
     */
    public String rasterAsset( String path ) {
      String svgPng = pngAssets.get( path );
      if ( svgPng != null ) {
        return svgPng;
      }
      String a = assets.get( path );
      return a == null || a.endsWith( ".svg" ) ? null : a;
    }

    /** The bytes of {@link #rasterAsset}: PNG or JPEG, never SVG; null when there is none. */
    public byte[] raster( String path ) {
      String svgPng = pngAssets.get( path );
      if ( svgPng != null ) {
        return renditions.get( svgPng ).clone();
      }
      byte[] b = pack.file( path );
      return b == null || "svg".equals( BrandPack.type( b ) ) ? null : b;
    }
  }

  /** A file to serve: its bytes and type (png, jpg, woff2, ico). */
  public record Asset( byte[] bytes, String type ) {
  }

  /** The draft (or, when there is none, a copy of the published pack), as the Branding page edits it. */
  public record DraftView( boolean draft, BrandPack pack, JsonNode meta, BrandValidator.Result validation ) {
  }

  public static class NotFoundException extends Exception {
    public NotFoundException( String message ) {
      super( message );
    }
  }

  public static class InvalidException extends Exception {
    public final BrandValidator.Result result;

    public InvalidException( BrandValidator.Result result ) {
      super( "The brand pack has errors" );
      this.result = result;
    }
  }

  private final BrandStore store;
  private final String tenant;
  private final Path folder;
  private final Clock clock;
  private final JsonNode tokenMap;
  private final BrandValidator validator;

  private volatile Snapshot cached;
  /** What current.json said when {@link #cached} was loaded: the revision, 0 for none, -1 unreadable. */
  private volatile int cachedPointer;
  private volatile Instant checkedAt = Instant.EPOCH;
  private volatile Map<String, Asset> olderAssets;

  public BrandService( Path folder, String tenant, Clock clock, BrandValidator validator ) {
    this.folder = folder;
    this.tenant = tenant;
    this.store = new BrandStore( folder, tenant );
    this.clock = clock;
    this.validator = validator;
    this.tokenMap = loadTokenMap();
  }

  /** The brand folder: {@value #ENV} when set, else system/helix-brand. */
  public static Path folder( Path systemDir, Map<String, String> env ) {
    String v = env.get( ENV );
    if ( v != null && !v.isBlank() ) {
      return Paths.get( v.trim() );
    }
    return systemDir.resolve( "helix-brand" );
  }

  /** The server's role names, for the navigation rules' warnings (CWBA-1498); null when they can't be listed. */
  static java.util.Collection<String> serverRoles() {
    org.pentaho.platform.api.engine.IUserRoleListService list =
      PentahoSystem.get( org.pentaho.platform.api.engine.IUserRoleListService.class );
    return list == null ? null : list.getAllRoles();
  }

  /** The running server's service, for tenant {@value BrandStore#DEFAULT_TENANT}. */
  public static BrandService forServer() {
    BrandService s = server;
    if ( s == null ) {
      synchronized ( BrandService.class ) {
        s = server;
        if ( s == null ) {
          Path system = Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
          s = new BrandService( folder( system, System.getenv() ), BrandStore.DEFAULT_TENANT, Clock.systemUTC(),
            new BrandValidator().withRoles( BrandService::serverRoles ) );
          server = s;
        }
      }
    }
    return s;
  }

  static JsonNode loadTokenMap() {
    try ( InputStream in = BrandService.class.getResourceAsStream( TOKEN_MAP ) ) {
      if ( in == null ) {
        throw new IllegalStateException( "Missing " + TOKEN_MAP );
      }
      return JSON.readTree( in );
    } catch ( IOException e ) {
      throw new UncheckedIOException( e );
    }
  }

  public JsonNode tokenMap() {
    return tokenMap;
  }

  public Path folder() {
    return folder;
  }

  public String tenant() {
    return tenant;
  }

  public BrandValidator validator() {
    return validator;
  }

  // ------------------------------------------------------------------ published

  /** The published brand, from memory; re-read when the published revision changed. Never throws. */
  public Snapshot published() {
    Snapshot s = cached;
    Instant now = clock.instant();
    if ( s != null && now.isBefore( checkedAt.plus( RECHECK ) ) ) {
      return s;
    }
    synchronized ( this ) {
      s = cached;
      if ( s != null && now.isBefore( checkedAt.plus( RECHECK ) ) ) {
        return s;
      }
      int want;
      try {
        want = store.current().orElse( 0 );
      } catch ( IOException | RuntimeException e ) {
        want = -1;
      }
      if ( s == null || want != cachedPointer ) {
        s = load();
        cached = s;
        cachedPointer = want;
        olderAssets = null;
      }
      checkedAt = now;
      return s;
    }
  }

  /** Forgets the cache, so the next call reads the folder again. */
  public void refresh() {
    synchronized ( this ) {
      cached = null;
      olderAssets = null;
      checkedAt = Instant.EPOCH;
    }
  }

  Snapshot load() {
    OptionalInt cur;
    try {
      cur = store.current();
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Brand: the published brand's pointer ({}) can't be read; serving the Helix default", store.pointer(), e );
      return helixDefault( UNREADABLE, "current.json can't be read: " + e.getMessage() );
    }
    if ( cur.isEmpty() ) {
      return helixDefault( null, null );
    }
    int n = cur.getAsInt();
    BrandStore.Revision rev;
    try {
      Optional<BrandStore.Revision> r = store.revision( n );
      if ( r.isEmpty() ) {
        log.warn( "Brand: published revision {} is missing; serving the Helix default", n );
        return helixDefault( UNREADABLE, "Revision " + n + " is missing" );
      }
      rev = r.get();
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Brand: published revision {} can't be read; serving the Helix default", n, e );
      return helixDefault( UNREADABLE, "Revision " + n + " can't be read: " + e.getMessage() );
    }
    int schema = BrandValidator.schemaNumber( rev.pack() );
    if ( schema > BrandSchema.VERSION ) {
      log.warn( "Brand: revision {} has schema {}, newer than this server reads ({}); serving the Helix default", n,
        schema, BrandSchema.VERSION );
      return helixDefault( NEWER_SCHEMA, "Revision " + n + " has brand pack schema " + schema + "; this server reads "
        + BrandSchema.VERSION + " and older" );
    }
    List<BrandProblem> problems = BrandValidator.structure( rev.pack() );
    if ( !problems.isEmpty() ) {
      log.warn( "Brand: revision {} is not a valid brand pack ({}); serving the Helix default", n,
        problems.get( 0 ).message() );
      return helixDefault( INVALID, "Revision " + n + ": " + problems.get( 0 ).message() );
    }
    return snapshot( n, rev.pack(), rev.meta(), null, null );
  }

  Snapshot helixDefault( String problem, String message ) {
    BrandPack pack = BrandPack.helixDefault();
    return new Snapshot( tenant, 0, DEFAULT_HASH, true, pack, Map.of(), "/* Helix brand: default */\n", problem,
      message, JSON.createObjectNode(), Map.of(), Map.of() );
  }

  Snapshot snapshot( int revision, BrandPack pack, JsonNode meta, String problem, String message ) {
    String hash = pack.hash( revision );
    Map<String, String> assets = new LinkedHashMap<>();
    pack.files().forEach( ( path, bytes ) -> assets.put( path, BrandPack.assetName( bytes ) ) );
    // CWBA-1494: SVG logos are also drawn as PNG once, for e-mail, PDF, Keycloak and favicons
    Map<String, String> pngAssets = new LinkedHashMap<>();
    Map<String, byte[]> renditions = new HashMap<>();
    pack.files().forEach( ( path, bytes ) -> {
      if ( "svg".equals( BrandPack.type( bytes ) ) ) {
        try {
          byte[] png = BrandSvg.toPng( bytes, BrandSvg.PNG_SIDE );
          String name = BrandPack.assetName( png );
          pngAssets.put( path, name );
          renditions.put( name, png );
        } catch ( IOException | RuntimeException e ) {
          log.warn( "Brand: {} can't be drawn as PNG; places that need PNG show the Helix image", path, e );
        }
      }
    } );
    boolean isDefault = pack.isDefault();
    String id = pack.brand().path( "id" ).asText( "" );
    String css = isDefault ? "/* Helix brand: default */\n"
      : BrandCss.render( pack.brand(), tokenMap, "Helix brand " + ( id.isEmpty() ? "" : id + " " ) + "revision "
        + revision + " (" + hash + ")", path -> "brand/assets/" + assets.get( path ) );
    return new Snapshot( tenant, revision, hash, isDefault, pack, Collections.unmodifiableMap( assets ), css, problem,
      message, meta, Collections.unmodifiableMap( pngAssets ), Collections.unmodifiableMap( renditions ) );
  }

  /** A served file by name: the published pack's, or one of a kept revision's (old pages may still ask for it). */
  public Optional<Asset> asset( String name ) {
    if ( name == null || !name.matches( "[0-9a-f]{32}\\.(png|jpg|svg|woff2|ico)" ) ) {
      return Optional.empty();
    }
    Snapshot s = published();
    byte[] drawn = s.renditions().get( name );
    if ( drawn != null ) {
      return Optional.of( new Asset( drawn.clone(), "png" ) );
    }
    for ( Map.Entry<String, String> e : s.assets().entrySet() ) {
      if ( e.getValue().equals( name ) ) {
        byte[] b = s.pack().file( e.getKey() );
        return Optional.of( new Asset( b, BrandPack.type( b ) ) );
      }
    }
    Map<String, Asset> older = olderAssets;
    if ( older == null ) {
      older = new HashMap<>();
      try {
        for ( int n : store.revisions() ) {
          if ( n == s.revision() ) {
            continue;
          }
          try {
            Optional<BrandStore.Revision> r = store.revision( n );
            if ( r.isPresent() ) {
              for ( byte[] b : r.get().pack().files().values() ) {
                older.putIfAbsent( BrandPack.assetName( b ), new Asset( b, BrandPack.type( b ) ) );
              }
            }
          } catch ( IOException | RuntimeException e ) {
            log.debug( "Brand: revision {} can't be read for its files", n, e );
          }
        }
      } catch ( IOException e ) {
        log.debug( "Brand: revisions can't be listed", e );
      }
      olderAssets = older;
    }
    Asset a = older.get( name );
    return a == null ? Optional.empty() : Optional.of( new Asset( a.bytes().clone(), a.type() ) );
  }

  // ------------------------------------------------------------------ draft

  /** The published pack to start a draft from: the Helix default when the stored one can't be used. */
  private BrandPack publishedPack() {
    return published().pack();
  }

  public DraftView draft() throws IOException {
    Optional<BrandStore.Draft> d = store.draft();
    if ( d.isPresent() ) {
      return new DraftView( true, d.get().pack(), d.get().meta(), validator.validate( d.get().pack() ) );
    }
    Snapshot s = published();
    ObjectNode brand = s.pack().brand();
    brand.remove( "revision" );
    BrandPack copy = s.pack().withBrand( brand );
    return new DraftView( false, copy, JSON.createObjectNode().put( "baseRevision", s.revision() ),
      validator.validate( copy ) );
  }

  /**
   * Saves the draft's brand.json. Refused only when it is not a brand.json at all (not an object, no or another schema
   * number); other problems are kept in the draft and block Publish.
   */
  public DraftView saveDraft( JsonNode brand, String user ) throws IOException, InvalidException {
    if ( brand == null || !brand.isObject() || !brand.path( "schema" ).canConvertToInt()
      || brand.path( "schema" ).asInt() != BrandSchema.VERSION ) {
      throw new InvalidException( new BrandValidator.Result( List.of( BrandProblem.of( "schema", "SCHEMA",
        "brand.json must be an object with \"schema\": " + BrandSchema.VERSION ) ), List.of() ) );
    }
    store.saveDraft( brand, publishedPack(), published().revision(), user, clock.instant() );
    return draft();
  }

  /**
   * Checks one uploaded file ({@link BrandImages}: type by its bytes, size, pixels), re-encodes it as PNG and stores it
   * in the draft. Refused files are not stored.
   */
  public DraftView putDraftFile( String path, byte[] bytes, String user ) throws IOException, InvalidException {
    if ( !BrandPack.PATH.matcher( path ).matches() ) {
      throw new IllegalArgumentException( "Not a pack path: " + path );
    }
    BrandImages.Result r = BrandImages.accept( path, bytes );
    if ( !r.ok() ) {
      throw new InvalidException( new BrandValidator.Result( r.problems(), List.of() ) );
    }
    store.draftFile( path, r.bytes(), publishedPack(), published().revision(), user, clock.instant() );
    return draft();
  }

  public DraftView deleteDraftFile( String path, String user ) throws IOException {
    store.draftFile( path, null, publishedPack(), published().revision(), user, clock.instant() );
    return draft();
  }

  /** Makes {@code pack} the draft (import). */
  public DraftView replaceDraft( BrandPack pack, String user ) throws IOException {
    store.replaceDraft( pack, published().revision(), user, clock.instant() );
    return draft();
  }

  /** What an import did or would do: the pack's validation and what differs from the draft (or published pack). */
  public record ImportResult( boolean applied, BrandValidator.Result validation, List<Map<String, Object>> changes ) {
  }

  /**
   * Reads a brand-pack.zip ({@link BrandZip}: limits, paths, images re-encoded). Refused when it breaks a zip, schema or
   * image rule. Otherwise, unless {@code dryRun}, it becomes the draft; it is never published here. Contrast problems
   * don't refuse an import (they block Publish).
   */
  public ImportResult importZip( java.io.InputStream zip, String user, boolean dryRun )
    throws IOException, InvalidException {
    BrandZip.Result r = BrandZip.read( zip );
    if ( !r.ok() ) {
      throw new InvalidException( new BrandValidator.Result( r.problems(), List.of() ) );
    }
    BrandValidator.Result v = validator.validate( r.pack() );
    List<Map<String, Object>> changes = BrandDiff.changes( draft().pack(), r.pack() );
    if ( !dryRun ) {
      replaceDraft( r.pack(), user );
    }
    return new ImportResult( !dryRun, v, changes );
  }

  /** brand-pack.zip of the published pack, the draft, or a kept revision. Empty when there is no such pack. */
  public Optional<BrandPack> exportPack( String which, Integer revision ) throws IOException {
    if ( revision != null ) {
      return store.revision( revision ).map( BrandStore.Revision::pack );
    }
    if ( "draft".equals( which ) ) {
      return store.draft().map( BrandStore.Draft::pack );
    }
    return Optional.of( published().pack() );
  }

  public void discardDraft() throws IOException {
    store.discardDraft();
  }

  /** The draft's brand.css, for the preview. */
  public String draftCss() throws IOException {
    DraftView d = draft();
    BrandPack p = d.pack();
    if ( p.isDefault() || !BrandSchema.get().validate( p.brand() ).isEmpty() ) {
      return "/* Helix brand: draft (default) */\n";
    }
    return BrandCss.render( p.brand(), tokenMap, "Helix brand draft", path -> "files/" + path );
  }

  // ------------------------------------------------------------------ publishing

  /** Publishes the draft as the next revision and removes the draft. */
  public int publish( String user, Integer expectedRevision )
    throws IOException, NotFoundException, InvalidException, BrandStore.ConflictException {
    Optional<BrandStore.Draft> d = store.draft();
    if ( d.isEmpty() ) {
      throw new NotFoundException( "There is no draft to publish" );
    }
    BrandValidator.Result r = validator.validate( d.get().pack() );
    if ( !r.ok() ) {
      throw new InvalidException( r );
    }
    int n = store.commit( d.get().pack(), "publish", user, null, expectedRevision, clock.instant() );
    store.discardDraft();
    refresh();
    return n;
  }

  /** Publishes a copy of a kept revision as the next revision. The draft is kept. */
  public int revert( int revision, String user, Integer expectedRevision )
    throws IOException, NotFoundException, InvalidException, BrandStore.ConflictException {
    Optional<BrandStore.Revision> r = store.revision( revision );
    if ( r.isEmpty() ) {
      throw new NotFoundException( "Revision " + revision + " is not kept" );
    }
    BrandValidator.Result check = new BrandValidator.Result( BrandValidator.structure( r.get().pack() ), List.of() );
    if ( !check.ok() ) {
      throw new InvalidException( check );
    }
    int n = store.commit( r.get().pack(), "revert", user, revision, expectedRevision, clock.instant() );
    refresh();
    return n;
  }

  /** Publishes the Helix default as the next revision (so a reset can be reverted). The draft is kept. */
  public int reset( String user, Integer expectedRevision ) throws IOException, BrandStore.ConflictException {
    int n = store.commit( BrandPack.helixDefault(), "reset", user, null, expectedRevision, clock.instant() );
    refresh();
    return n;
  }

  /** The kept revisions' meta (revision, action, by, at, from) plus name and isDefault, newest first. */
  public List<JsonNode> revisions() throws IOException {
    int current = published().revision();
    List<JsonNode> out = new java.util.ArrayList<>();
    for ( JsonNode m : store.revisionMetas() ) {
      ObjectNode o = m.deepCopy();
      int n = o.path( "revision" ).asInt();
      o.put( "current", n == current );
      try {
        Optional<BrandStore.Revision> r = store.revision( n );
        if ( r.isPresent() ) {
          JsonNode name = r.get().pack().brand().path( "name" );
          if ( name.isTextual() ) {
            o.put( "name", name.asText() );
          } else {
            o.putNull( "name" );
          }
          o.put( "isDefault", r.get().pack().isDefault() );
        }
      } catch ( IOException | RuntimeException e ) {
        o.put( "unreadable", true );
      }
      out.add( o );
    }
    return out;
  }

  /** What the admin banner and the Branding page need (the API's Status). */
  public Map<String, Object> status() throws IOException {
    Snapshot s = published();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "tenant", tenant );
    m.put( "revision", s.revision() );
    m.put( "hash", s.hash() );
    m.put( "isDefault", s.isDefault() );
    Optional<BrandStore.Draft> d = store.draft();
    m.put( "draft", d.isPresent() );
    m.put( "draftSavedBy", d.map( x -> x.meta().path( "savedBy" ).asText( null ) ).orElse( null ) );
    m.put( "draftSavedAt", d.map( x -> x.meta().path( "savedAt" ).asText( null ) ).orElse( null ) );
    m.put( "publishedBy", s.meta().path( "by" ).asText( null ) );
    m.put( "publishedAt", s.meta().path( "at" ).asText( null ) );
    m.put( "problem", s.problem() );
    m.put( "problemMessage", s.problemMessage() );
    m.put( "storage", folder.toString() );
    return m;
  }
}
