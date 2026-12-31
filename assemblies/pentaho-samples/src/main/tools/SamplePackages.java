/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * CWBA-1118: builds the samples packages, one per demo business, from the samples of this module (design: Confluence
 * 7799913, sections 3 and 11). Runs with the JDK alone ({@code java SamplePackages.java ...}), so the build needs no
 * other tool.
 *
 * <pre>
 *   java SamplePackages.java &lt;samples dir&gt; &lt;packages dir&gt; &lt;out dir&gt;
 * </pre>
 *
 * <p>For each package of {@code packages.properties} it writes {@code <out>/server/<id>/plugin.xml}, a bare
 * {@code <plugin name="<id>" title="..."/>} as the connector-only packages have, so that the server registers the plugin
 * and the Plugin Manager sees it load (its health check), lists it and can turn it off; and
 * {@code <out>/server/<id>/samples/}: one repository export
 * zip per group ({@code shared}, {@code reports}, {@code analyses}, {@code dashboards}, {@code pipelines}), each with an
 * {@code exportManifest.xml} that holds only that group's entries, copied from the module's, and {@code samples.json},
 * the index the samples importer reads (groups, the content type each needs, every piece with its SHA-256, and the
 * SHA-256 of every earlier version of each file, for adopting the content of servers that imported {@code samples.zip}).
 * It copies {@code <packages>/<id>/helix-plugin.json} to {@code <out>/manifests/<id>/}. The bytes are the same for the
 * same input: entries are sorted and carry a fixed time.</p>
 *
 * <p>It fails when the samples and the packages disagree: a file without a manifest entry or the other way round, a kind
 * of file no group takes, a model, catalog or data source in no package or in two, a catalog whose data source no
 * package has. Entries of {@code exportManifest.xml} outside every package's folder are in no package and listed: since
 * CWBA-1124 no server imports them (they are manifest entries whose files CWBA-525 removed).</p>
 */
public final class SamplePackages {

  /** The groups, in order, with the content type each needs (none for shared); a file's group is by its extension. */
  static final Map<String, String> GROUPS = new LinkedHashMap<>();
  static {
    GROUPS.put("shared", "");
    GROUPS.put("reports", "prpt");
    GROUPS.put("analyses", "xview");
    GROUPS.put("dashboards", "xboard");
    GROUPS.put("pipelines", "ktr");
  }

  /** The time every zip entry carries: the bytes don't depend on when or where the build ran. */
  static final LocalDateTime ENTRY_TIME = LocalDateTime.of(2026, 1, 1, 0, 0);
  static final String SAMPLES_JSON_FORMAT = "1";
  /** CWBA-1122: a samples database name, as the server takes it (SampleDatabases). */
  static final java.util.regex.Pattern DATABASE = java.util.regex.Pattern.compile("[a-z][a-z0-9_]{0,30}");

  private SamplePackages() {
  }

  public static void main(String[] args) throws Exception {
    if (args.length != 3) {
      System.err.println("usage: java SamplePackages.java <samples dir> <packages dir> <out dir>");
      System.exit(2);
    }
    Path samples = Path.of(args[0]);
    Path packages = Path.of(args[1]);
    Path out = Path.of(args[2]);
    try {
      List<String> report = build(samples, packages, out);
      report.forEach(System.out::println);
    } catch (Problem p) {
      System.err.println("SamplePackages: " + p.getMessage());
      System.exit(1);
    }
  }

  /** A disagreement between the samples and the packages: the build stops. */
  static final class Problem extends Exception {
    private static final long serialVersionUID = 1L;

    Problem(String message) {
      super(message);
    }
  }

  /** One package of packages.properties. */
  record Pkg(String id, String business, String folder, List<String> connections, List<String> domains, String database,
      Map<String, List<String>> roles, Map<String, List<String>> sampleUsers, List<String> datasets) {
  }

  /** CWBA-1126: a sample dataset's id, as data-access takes it. */
  static final java.util.regex.Pattern DATASET_ID = java.util.regex.Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
  static final java.util.regex.Pattern DATASET_CONNECTION =
      java.util.regex.Pattern.compile("\"connection\"\\s*:\\s*\"([^\"]*)\"");

  /** CWBA-1123: a package with data roles is samples.json format 2 (a server reading only 1 refuses it at once). */
  static final String SAMPLES_JSON_FORMAT_ROLES = "2";
  static final java.util.regex.Pattern ROLE_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}");
  static final java.util.regex.Pattern PERMISSION = java.util.regex.Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+");
  static final java.util.regex.Pattern USER_NAME = java.util.regex.Pattern.compile("[a-z][a-z0-9_-]{0,30}");
  /** The server's own roles (defaultUser.spring.xml), which a sample user or a model may name without a package having them. */
  static final Set<String> BUILT_IN_ROLES = Set.of("Administrator", "Power User", "Report Author", "Business Analyst",
      "Schedule Power User",
      "Authenticated", "Anonymous");

  /**
   * "Name: a, b; Other: c" as name to values, in order. A name with no values is "Name:". Used for a package's roles
   * (name: permissions) and its sample users (name: roles).
   */
  static Map<String, List<String>> namedLists(String text, String what) throws Problem {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (String item : text.split(";")) {
      if (item.isBlank()) {
        continue;
      }
      int colon = item.indexOf(':');
      if (colon < 0) {
        throw new Problem(what + ": '" + item.trim() + "' needs a colon after the name");
      }
      String name = item.substring(0, colon).trim();
      if (out.put(name, list(item.substring(colon + 1))) != null) {
        throw new Problem(what + " has " + name + " twice");
      }
    }
    return out;
  }

  static List<String> build(Path samples, Path packagesDir, Path out) throws Exception {
    Properties p = new Properties();
    try (InputStream in = Files.newInputStream(packagesDir.resolve("packages.properties"))) {
      p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
    }
    List<Pkg> pkgs = new ArrayList<>();
    for (String id : list(p.getProperty("packages"))) {
      String folder = required(p, id + ".folder");
      if (folder.endsWith("/") || folder.startsWith("/")) {
        throw new Problem(id + ".folder must be a repository path such as public/Retail");
      }
      // CWBA-1122: the package's HSQLDB sample database, its seed in src/main/packages/<id>/database/<name>.script
      String database = p.getProperty(id + ".database", "").trim();
      if (!database.isEmpty() && !DATABASE.matcher(database).matches()) {
        throw new Problem(id + ".database must be a database name such as retail (letters, digits, _)");
      }
      if (!database.isEmpty() && !Files.isRegularFile(packagesDir.resolve(id).resolve("database").resolve(database + ".script"))) {
        throw new Problem(id + ".database is " + database + ", but " + id + "/database/" + database + ".script is missing");
      }
      // CWBA-1123: the package's data roles and the sample users the console's dialog offers (names and roles only)
      Map<String, List<String>> roles = namedLists(p.getProperty(id + ".roles", ""), id + ".roles");
      for (Map.Entry<String, List<String>> r : roles.entrySet()) {
        if (!ROLE_NAME.matcher(r.getKey()).matches() || BUILT_IN_ROLES.contains(r.getKey())) {
          throw new Problem(id + ".roles names the role '" + r.getKey() + "'");
        }
        for (String perm : r.getValue()) {
          if (!PERMISSION.matcher(perm).matches()) {
            throw new Problem(id + ".roles gives " + r.getKey() + " the permission '" + perm + "'");
          }
        }
      }
      Map<String, List<String>> users = namedLists(p.getProperty(id + ".sampleUsers", ""), id + ".sampleUsers");
      for (Map.Entry<String, List<String>> u : users.entrySet()) {
        if (!USER_NAME.matcher(u.getKey()).matches()) {
          throw new Problem(id + ".sampleUsers names the user '" + u.getKey() + "'");
        }
        for (String role : u.getValue()) {
          if (!roles.containsKey(role) && !BUILT_IN_ROLES.contains(role)) {
            throw new Problem(id + ".sampleUsers gives " + u.getKey() + " the role " + role
                + ", which is neither the package's nor the server's own");
          }
        }
      }
      List<String> connections = list(required(p, id + ".connections"));
      List<String> datasets = list(p.getProperty(id + ".datasets", ""));
      for (String d : datasets) {
        Path def = packagesDir.resolve(id).resolve("datasets").resolve(d + ".json");
        if (!DATASET_ID.matcher(d).matches() || !Files.isRegularFile(def)) {
          throw new Problem(id + ".datasets names " + d + ", but " + id + "/datasets/" + d + ".json is missing");
        }
        java.util.regex.Matcher c = DATASET_CONNECTION.matcher(Files.readString(def, StandardCharsets.UTF_8));
        if (!c.find() || !connections.contains(c.group(1))) {
          throw new Problem(id + "/datasets/" + d + ".json isn't on one of the package's connections " + connections);
        }
      }
      pkgs.add(new Pkg(id, required(p, id + ".business"), folder, connections,
          list(p.getProperty(id + ".domains", "")), database, roles, users, datasets));
    }
    if (pkgs.isEmpty()) {
      throw new Problem("packages.properties names no package");
    }
    Map<String, List<String>> earlier = earlierVersions(packagesDir.resolve("earlier-versions.txt"));

    Document manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(samples.resolve("exportManifest.xml").toFile());
    Element root = manifest.getDocumentElement();
    List<Element> entities = children(root, "ExportManifestEntity");
    List<Element> domains = children(root, "ExportManifestMetadata");
    List<Element> catalogs = children(root, "ExportManifestMondrian");
    List<Element> sources = children(root, "ExportManifestDatasource");
    for (String unknown : List.of("ExportManifestMetaStore", "ExportManifestSchedule", "ExportManifestUser",
        "ExportManifestRole", "ExportManifestDatasourceRef")) {
      if (!children(root, unknown).isEmpty()) {
        throw new Problem("exportManifest.xml has " + unknown + " entries, which no package takes yet");
      }
    }

    // every model, catalog and data source in exactly one package
    Map<Element, String> owner = new LinkedHashMap<>();
    for (Pkg k : pkgs) {
      for (String c : k.connections()) {
        assign(owner, one(sources, e -> c.equals(text(e, "name")), "data source " + c), k.id());
      }
      for (String d : k.domains()) {
        assign(owner, one(domains, e -> d.equals(e.getAttribute("domainId")), "metadata model " + d), k.id());
      }
    }
    for (Element c : catalogs) {
      String ds = catalogDataSource(c);
      Pkg k = null;
      for (Pkg x : pkgs) {
        if (x.connections().contains(ds)) {
          k = x;
        }
      }
      if (k == null) {
        throw new Problem("Mondrian catalog " + text(c, "catalogName") + " uses data source " + ds + ", which no package has");
      }
      assign(owner, c, k.id());
    }
    for (Element e : concat(domains, sources)) {
      if (!owner.containsKey(e)) {
        throw new Problem((e.getTagName().equals("ExportManifestMetadata") ? "metadata model " + e.getAttribute("domainId")
            : "data source " + text(e, "name")) + " belongs to no package (packages.properties)");
      }
    }

    // the files of the module, and their manifest entries
    Set<String> filesOnDisk = new TreeSet<>();
    try (Stream<Path> s = Files.walk(samples)) {
      s.filter(Files::isRegularFile).forEach(f -> filesOnDisk.add(samples.relativize(f).toString().replace('\\', '/')));
    }
    Map<String, Element> entityByPath = new TreeMap<>();
    for (Element e : entities) {
      entityByPath.put(e.getAttribute("path"), e);
    }

    List<String> report = new ArrayList<>();
    Set<String> claimed = new TreeSet<>();
    for (Pkg k : pkgs) {
      Map<String, List<Element>> groupEntities = new LinkedHashMap<>();
      Map<String, List<String>> groupFiles = new LinkedHashMap<>();
      for (String g : GROUPS.keySet()) {
        groupEntities.put(g, new ArrayList<>());
        groupFiles.put(g, new ArrayList<>());
      }
      Element top = entityByPath.get(k.folder());
      if (top == null) {
        throw new Problem(k.id() + ": exportManifest.xml has no entry for its folder " + k.folder());
      }
      groupEntities.get("shared").add(top);
      claimed.add(k.folder());
      Map<String, String> folderGroup = new TreeMap<>();
      for (Map.Entry<String, Element> en : entityByPath.entrySet()) {
        String path = en.getKey();
        if (!path.startsWith(k.folder() + "/")) {
          continue;
        }
        claimed.add(path);
        boolean folder = "true".equals(metaData(en.getValue()).getAttribute("isFolder"));
        if (folder) {
          continue;                                         // placed below, with the group of what is in it
        }
        if (!filesOnDisk.contains(path)) {
          throw new Problem(k.id() + ": exportManifest.xml has " + path + ", which is not in the samples");
        }
        String g = groupOf(path);
        groupEntities.get(g).add(en.getValue());
        groupFiles.get(g).add(path);
        for (String parent = parentOf(path); parent.length() > k.folder().length(); parent = parentOf(parent)) {
          String was = folderGroup.putIfAbsent(parent, g);
          if (was != null && !was.equals(g)) {
            throw new Problem(k.id() + ": folder " + parent + " holds files of two groups (" + was + ", " + g + ")");
          }
        }
      }
      for (Map.Entry<String, String> f : folderGroup.entrySet()) {
        Element e = entityByPath.get(f.getKey());
        if (e == null) {
          throw new Problem(k.id() + ": exportManifest.xml has no entry for folder " + f.getKey());
        }
        groupEntities.get(f.getValue()).add(0, e);
      }
      for (String f : filesOnDisk) {
        if (f.startsWith(k.folder() + "/") && !entityByPath.containsKey(f)) {
          throw new Problem(k.id() + ": " + f + " has no entry in exportManifest.xml");
        }
      }
      // folders that hold no file go with shared
      for (Map.Entry<String, Element> en : entityByPath.entrySet()) {
        String path = en.getKey();
        if (path.startsWith(k.folder() + "/") && "true".equals(metaData(en.getValue()).getAttribute("isFolder"))
            && !folderGroup.containsKey(path)) {
          groupEntities.get("shared").add(en.getValue());
        }
      }

      Path dir = out.resolve("server").resolve(k.id()).resolve("samples");
      Files.createDirectories(dir);
      List<String[]> pieces = new ArrayList<>();           // group, kind, path or id, sha256, extra
      Map<String, List<String>> earlierHere = new TreeMap<>();
      List<String[]> groupRows = new ArrayList<>();
      for (String g : GROUPS.keySet()) {
        List<Element> own = new ArrayList<>(groupEntities.get(g));
        Map<String, byte[]> files = new TreeMap<>();
        for (String f : groupFiles.get(g)) {
          byte[] b = Files.readAllBytes(samples.resolve(f));
          files.put(f, b);
          pieces.add(new String[] {g, "file", "/" + f, sha256(b), ""});
          List<String> was = earlier.getOrDefault(f, List.of());
          if (!was.isEmpty()) {
            earlierHere.put("/" + f, was);
          }
        }
        List<Element> extra = new ArrayList<>();
        if (g.equals("shared")) {
          for (Map.Entry<Element, String> o : owner.entrySet()) {
            if (!o.getValue().equals(k.id())) {
              continue;
            }
            Element e = o.getKey();
            extra.add(e);
            switch (e.getTagName()) {
              case "ExportManifestDatasource" -> pieces.add(new String[] {g, "connection", text(e, "name"), "", ""});
              case "ExportManifestMetadata" -> {
                byte[] b = readPiece(samples, e.getAttribute("file"));
                files.put(e.getAttribute("file"), b);
                pieces.add(new String[] {g, "domain", e.getAttribute("domainId"), sha256(b), ""});
                earlierModel(earlier, earlierHere, e.getAttribute("file"), "domain:" + e.getAttribute("domainId"));
              }
              case "ExportManifestMondrian" -> {
                byte[] b = readPiece(samples, e.getAttribute("file"));
                files.put(e.getAttribute("file"), b);
                pieces.add(new String[] {g, "catalog", text(e, "catalogName"), sha256(b), catalogDataSource(e)});
                earlierModel(earlier, earlierHere, e.getAttribute("file"), "catalog:" + text(e, "catalogName"));
              }
              default -> throw new IllegalStateException(e.getTagName());
            }
          }
        }
        if (own.isEmpty() && extra.isEmpty()) {
          continue;                                         // a business without this kind of content
        }
        String zip = g + ".zip";
        byte[] manifestBytes = manifestOf(manifest, own, extra);
        files.put("exportManifest.xml", manifestBytes);
        // a directory entry for each folder of the group, as the platform's own exports (and samples.zip) have: without
        // one the importer makes the folder on the way, without the title and description of its manifest entry
        for (Element e : own) {
          if ("true".equals(metaData(e).getAttribute("isFolder"))) {
            files.put(e.getAttribute("path") + "/", new byte[0]);
          }
        }
        writeZip(dir.resolve(zip), files);
        groupRows.add(new String[] {g, zip, GROUPS.get(g)});
        long folders = files.keySet().stream().filter(n -> n.endsWith("/")).count();
        report.add(k.id() + "/" + zip + ": " + (files.size() - 1 - folders) + " files, " + folders + " folders, "
            + (own.size() + extra.size()) + " manifest entries");
      }
      // CWBA-1122: the seed of the package's database, gzipped the same way every time (no time or name in the header)
      String[] db = null;
      if (!k.database().isEmpty()) {
        Path seed = packagesDir.resolve(k.id()).resolve("database").resolve(k.database() + ".script");
        java.io.ByteArrayOutputStream gz = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream z = new java.util.zip.GZIPOutputStream(gz)) {
          Files.copy(seed, z);
        }
        byte[] bytes = gz.toByteArray();
        Files.createDirectories(dir.resolve("database"));
        Files.write(dir.resolve("database").resolve(k.database() + ".script.gz"), bytes);
        db = new String[] {k.database(), "database/" + k.database() + ".script.gz", sha256(bytes)};
        report.add(k.id() + "/database/" + k.database() + ".script.gz: " + Files.size(seed) + " bytes, " + bytes.length + " gzipped");
      }
      // CWBA-1123: the data roles, each a piece (its hash that of its sorted permissions) and in roles.json
      if (!k.roles().isEmpty()) {
        StringBuilder r = new StringBuilder("{\n  \"roles\": [\n");
        int i = 0;
        for (Map.Entry<String, List<String>> e : new TreeMap<>(k.roles()).entrySet()) {
          List<String> perms = new ArrayList<>(new TreeSet<>(e.getValue()));
          pieces.add(new String[] {"roles", "role", e.getKey(), permissionsHash(perms), ""});
          r.append("    { \"name\": ").append(json(e.getKey())).append(", \"permissions\": [");
          for (int j = 0; j < perms.size(); j++) {
            r.append(j == 0 ? "" : ", ").append(json(perms.get(j)));
          }
          r.append("] }").append(++i < k.roles().size() ? ",\n" : "\n");
        }
        r.append("  ]\n}\n");
        Files.writeString(dir.resolve("roles.json"), r.toString(), StandardCharsets.UTF_8);
        report.add(k.id() + "/roles.json: " + k.roles().size() + " roles");
      }
      // CWBA-1126: the sample datasets' definitions, as they are; samples.json lists them with their connection
      List<String[]> datasetRows = new ArrayList<>();
      for (String d : k.datasets()) {
        Path def = packagesDir.resolve(k.id()).resolve("datasets").resolve(d + ".json");
        byte[] bytes = Files.readAllBytes(def);
        Files.createDirectories(dir.resolve("datasets"));
        Files.write(dir.resolve("datasets").resolve(d + ".json"), bytes);
        java.util.regex.Matcher c = DATASET_CONNECTION.matcher(new String(bytes, StandardCharsets.UTF_8));
        c.find();
        datasetRows.add(new String[] {d, "datasets/" + d + ".json", sha256(bytes), c.group(1)});
        report.add(k.id() + "/datasets/" + d + ".json: " + bytes.length + " bytes, on " + c.group(1));
      }
      Files.writeString(dir.resolve("samples.json"), samplesJson(k, groupRows, pieces, earlierHere, db, datasetRows),
          StandardCharsets.UTF_8);
      // a bare plugin.xml, as the connector-only packages have: the server registers the plugin (with nothing in it),
      // so the Plugin Manager's health check sees it load, lists it, and can turn it off and on
      Files.writeString(out.resolve("server").resolve(k.id()).resolve("plugin.xml"), barePluginXml(k), StandardCharsets.UTF_8);
      Path m = out.resolve("manifests").resolve(k.id());
      Files.createDirectories(m);
      Files.copy(packagesDir.resolve(k.id()).resolve("helix-plugin.json"), m.resolve("helix-plugin.json"),
          java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    // what no package took: left to samples.zip, and said
    List<String> left = new ArrayList<>();
    for (String path : entityByPath.keySet()) {
      if (!claimed.contains(path)) {
        left.add(path);
      }
    }
    if (!left.isEmpty()) {
      Map<String, Integer> byTop = new TreeMap<>();
      for (String path : left) {
        String[] parts = path.split("/");
        byTop.merge(parts.length > 1 ? parts[0] + "/" + parts[1] : parts[0], 1, Integer::sum);
      }
      report.add("In no package (no server imports these entries): " + byTop);
    }
    return report;
  }

  // ------------------------------------------------------------------------------------------------ helpers

  @FunctionalInterface
  interface Test<T> {
    boolean test(T t);
  }

  static Element one(List<Element> all, Test<Element> t, String what) throws Problem {
    Element found = null;
    for (Element e : all) {
      if (t.test(e)) {
        if (found != null) {
          throw new Problem("exportManifest.xml has " + what + " twice");
        }
        found = e;
      }
    }
    if (found == null) {
      throw new Problem("packages.properties names " + what + ", which exportManifest.xml doesn't have");
    }
    return found;
  }

  static void assign(Map<Element, String> owner, Element e, String id) throws Problem {
    String was = owner.put(e, id);
    if (was != null && !was.equals(id)) {
      throw new Problem(e.getTagName() + " " + describe(e) + " is in two packages: " + was + " and " + id);
    }
  }

  static String describe(Element e) {
    return switch (e.getTagName()) {
      case "ExportManifestMetadata" -> e.getAttribute("domainId");
      case "ExportManifestMondrian" -> text(e, "catalogName");
      default -> text(e, "name");
    };
  }

  static String groupOf(String path) throws Problem {
    String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
    for (Map.Entry<String, String> g : GROUPS.entrySet()) {
      if (!g.getValue().isEmpty() && g.getValue().equals(ext)) {
        return g.getKey();
      }
    }
    throw new Problem(path + ": no group takes ." + ext + " files (SamplePackages.GROUPS)");
  }

  static String catalogDataSource(Element c) {
    for (Element e : descendants(c, "entry")) {
      if ("DataSource".equals(e.getAttribute("key"))) {
        return e.getAttribute("value");
      }
    }
    return "";
  }

  static byte[] readPiece(Path samples, String file) throws IOException, Problem {
    if (file == null || file.isEmpty() || file.contains("/") || file.contains("\\")) {
      throw new Problem("a model or catalog names the file '" + file + "', which must be at the top of the samples");
    }
    Path f = samples.resolve(file);
    if (!Files.isRegularFile(f)) {
      throw new Problem("exportManifest.xml names " + file + ", which is not in the samples");
    }
    return Files.readAllBytes(f);
  }

  static Element metaData(Element entity) {
    List<Element> m = descendants(entity, "EntityMetaData");
    return m.isEmpty() ? entity : m.get(0);
  }

  static String parentOf(String path) {
    int i = path.lastIndexOf('/');
    return i < 0 ? "" : path.substring(0, i);
  }

  static List<Element> children(Element parent, String tag) {
    List<Element> out = new ArrayList<>();
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element && ((Element) n).getTagName().equals(tag)) {
        out.add((Element) n);
      }
    }
    return out;
  }

  static List<Element> descendants(Element parent, String tag) {
    List<Element> out = new ArrayList<>();
    var nl = parent.getElementsByTagName(tag);
    for (int i = 0; i < nl.getLength(); i++) {
      out.add((Element) nl.item(i));
    }
    return out;
  }

  static String text(Element e, String child) {
    List<Element> c = children(e, child);
    return c.isEmpty() ? "" : c.get(0).getTextContent().trim();
  }

  @SafeVarargs
  static List<Element> concat(List<Element>... lists) {
    List<Element> out = new ArrayList<>();
    for (List<Element> l : lists) {
      out.addAll(l);
    }
    return out;
  }

  static List<String> list(String s) {
    List<String> out = new ArrayList<>();
    if (s != null) {
      for (String x : s.split(",")) {
        if (!x.isBlank()) {
          out.add(x.strip());
        }
      }
    }
    return out;
  }

  static String required(Properties p, String key) throws Problem {
    String v = p.getProperty(key);
    if (v == null || v.isBlank()) {
      throw new Problem("packages.properties has no " + key);
    }
    return v.strip();
  }

  /**
   * CWBA-1431: a model's or catalog's earlier versions, keyed {@code domain:<id>} or {@code catalog:<name>} (a file's
   * key is its path, which always starts with "/", so the two can't meet).
   */
  static void earlierModel(Map<String, List<String>> earlier, Map<String, List<String>> here, String file, String key) {
    List<String> was = earlier.getOrDefault(file, List.of());
    if (!was.isEmpty()) {
      here.put(key, was);
    }
  }

  /** earlier-versions.txt: "{@code <sha256> <path>}" lines (scripts/earlier-versions.sh writes it from git). */
  static Map<String, List<String>> earlierVersions(Path file) throws IOException, Problem {
    Map<String, List<String>> out = new TreeMap<>();
    if (!Files.exists(file)) {
      throw new Problem(file + " is missing: run src/main/tools/earlier-versions.sh");
    }
    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      if (line.isBlank() || line.startsWith("#")) {
        continue;
      }
      int sp = line.indexOf(' ');
      String hash = line.substring(0, sp);
      if (!hash.matches("[0-9a-f]{64}")) {
        throw new Problem("earlier-versions.txt: not a SHA-256: " + hash);
      }
      out.computeIfAbsent(line.substring(sp + 1), k -> new ArrayList<>()).add(hash);
    }
    out.values().forEach(l -> l.sort(null));
    return out;
  }

  /** The module's manifest with only these entries (copied as they are), in the module's order. */
  static byte[] manifestOf(Document source, List<Element> entities, List<Element> extra) throws Exception {
    Document d = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
    d.setXmlStandalone(true);
    Element root = (Element) d.importNode(source.getDocumentElement(), false);
    d.appendChild(root);
    Set<Element> keep = new java.util.HashSet<>(entities);
    keep.addAll(extra);
    for (Node n = source.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && (e.getTagName().equals("ExportManifestInformation") || keep.contains(e))) {
        root.appendChild(d.importNode(e, true));
      }
    }
    var t = TransformerFactory.newInstance().newTransformer();
    t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
    t.setOutputProperty(OutputKeys.STANDALONE, "yes");
    StringWriter w = new StringWriter();
    t.transform(new DOMSource(d), new StreamResult(w));
    return w.toString().getBytes(StandardCharsets.UTF_8);
  }

  static void writeZip(Path zip, Map<String, byte[]> files) throws IOException {
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(buf, StandardCharsets.UTF_8)) {
      z.setLevel(Deflater.BEST_COMPRESSION);
      // exportManifest.xml first, as the platform's own exports have it; then the folders and files by name (a folder's
      // entry, ending with /, sorts before what is in it)
      List<String> names = new ArrayList<>(files.keySet());
      names.remove("exportManifest.xml");
      names.add(0, "exportManifest.xml");
      for (String name : names) {
        ZipEntry e = new ZipEntry(name);
        e.setTimeLocal(ENTRY_TIME);
        z.putNextEntry(e);
        z.write(files.get(name));
        z.closeEntry();
      }
    }
    try (OutputStream o = Files.newOutputStream(zip)) {
      buf.writeTo(o);
    }
  }

  static String barePluginXml(Pkg k) {
    return "<plugin name=\"" + xmlAttr(k.id()) + "\" title=\"" + xmlAttr("Samples: " + k.business()) + "\"/>\n";
  }

  static String xmlAttr(String s) {
    return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
  }

  static String sha256(byte[] b) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String json(String s) {
    StringBuilder b = new StringBuilder("\"");
    for (char c : s.toCharArray()) {
      switch (c) {
        case '"' -> b.append("\\\"");
        case '\\' -> b.append("\\\\");
        case '\n' -> b.append("\\n");
        case '\r' -> b.append("\\r");
        case '\t' -> b.append("\\t");
        default -> {
          if (c < 0x20) {
            b.append(String.format("\\u%04x", (int) c));
          } else {
            b.append(c);
          }
        }
      }
    }
    return b.append('"').toString();
  }

  /** As the server's SamplePackages.permissionsHash: sha256 of the sorted permissions, without repeats, one per line. */
  static String permissionsHash(List<String> permissions) {
    return sha256(String.join("\n", new TreeSet<>(permissions)).getBytes(StandardCharsets.UTF_8));
  }

  static String samplesJson(Pkg k, List<String[]> groups, List<String[]> pieces, Map<String, List<String>> earlier,
      String[] database, List<String[]> datasets) {
    StringBuilder b = new StringBuilder();
    b.append("{\n  \"formatVersion\": ").append(k.roles().isEmpty() ? SAMPLES_JSON_FORMAT : SAMPLES_JSON_FORMAT_ROLES).append(",\n");
    b.append("  \"id\": ").append(json(k.id())).append(",\n");
    b.append("  \"business\": ").append(json(k.business())).append(",\n");
    b.append("  \"folder\": ").append(json("/" + k.folder())).append(",\n");
    if (database != null) {
      b.append("  \"database\": { \"name\": ").append(json(database[0])).append(", \"seed\": ").append(json(database[1]))
          .append(", \"sha256\": ").append(json(database[2])).append(" },\n");
    }
    if (!k.sampleUsers().isEmpty()) {
      // names and roles only: an administrator chooses the passwords in the console
      b.append("  \"sampleUsers\": [\n");
      int n = 0;
      for (Map.Entry<String, List<String>> u : k.sampleUsers().entrySet()) {
        b.append("    { \"name\": ").append(json(u.getKey())).append(", \"roles\": [");
        for (int j = 0; j < u.getValue().size(); j++) {
          b.append(j == 0 ? "" : ", ").append(json(u.getValue().get(j)));
        }
        b.append("] }").append(++n < k.sampleUsers().size() ? ",\n" : "\n");
      }
      b.append("  ],\n");
    }
    b.append("  \"groups\": [\n");
    for (int i = 0; i < groups.size(); i++) {
      String[] g = groups.get(i);
      b.append("    { \"id\": ").append(json(g[0])).append(", \"zip\": ").append(json(g[1])).append(", \"needs\": [")
          .append(g[2].isEmpty() ? "" : json(g[2])).append("] }").append(i + 1 < groups.size() ? ",\n" : "\n");
    }
    b.append("  ],\n  \"pieces\": [\n");
    for (int i = 0; i < pieces.size(); i++) {
      String[] p = pieces.get(i);
      b.append("    { \"group\": ").append(json(p[0])).append(", \"kind\": ").append(json(p[1]))
          .append(p[1].equals("file") ? ", \"path\": " : ", \"id\": ").append(json(p[2]));
      if (!p[3].isEmpty()) {
        b.append(", \"sha256\": ").append(json(p[3]));
      }
      if (!p[4].isEmpty()) {
        b.append(", \"dataSource\": ").append(json(p[4]));
      }
      b.append(" }").append(i + 1 < pieces.size() ? ",\n" : "\n");
    }
    b.append("  ],\n");
    if (!datasets.isEmpty()) {
      // CWBA-1126: a field of its own, outside pieces: a server from before ignores it (and installs no dataset)
      b.append("  \"datasets\": [\n");
      for (int i = 0; i < datasets.size(); i++) {
        String[] d = datasets.get(i);
        b.append("    { \"id\": ").append(json(d[0])).append(", \"file\": ").append(json(d[1])).append(", \"sha256\": ")
            .append(json(d[2])).append(", \"connection\": ").append(json(d[3])).append(" }")
            .append(i + 1 < datasets.size() ? ",\n" : "\n");
      }
      b.append("  ],\n");
    }
    b.append("  \"earlierVersions\": {");
    int n = 0;
    for (Map.Entry<String, List<String>> e : earlier.entrySet()) {
      b.append(n++ == 0 ? "\n" : ",\n").append("    ").append(json(e.getKey())).append(": [");
      for (int i = 0; i < e.getValue().size(); i++) {
        b.append(i == 0 ? "" : ", ").append(json(e.getValue().get(i)));
      }
      b.append("]");
    }
    b.append(n == 0 ? "}\n}\n" : "\n  }\n}\n");
    return b.toString();
  }
}
