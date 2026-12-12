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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.migration;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The migration tool's options for one Pentaho server folder (CWBA-282): {@code migrate-repository.sh} passes
 * {@code --install <server folder>}, and every option not given on the command line is read from that install.
 * <ul>
 * <li>Source: {@code pentaho-solutions/system/jackrabbit/repository.xml} and its repository home; the database behind
 * {@code jdbc/jackrabbit} in {@code tomcat/webapps/pentaho/META-INF/context.xml}. The bundled HSQLDB server
 * ({@code hsql://localhost:9001/...}) only runs inside Tomcat, so with the server stopped its files are opened
 * directly, from {@code web.xml}'s {@code hsqldb-databases}.</li>
 * <li>Target, from {@code oak.store} in {@code repository.spring.properties}: {@code segment}, Oak's file store in
 * {@code pentaho-solutions/system/jackrabbit/oak}; {@code document} (the default), Oak's tables ({@code oak_}) in the
 * same {@code jdbc/jackrabbit} database, which is what {@code backend=oak} reads.</li>
 * <li>Passwords: never from the command line. From {@code context.xml} ({@code ENC:} values decrypted as the
 * server's DecryptingDataSourceFactory does), else asked for.</li>
 * <li>Refuses to run while the server answers on its ports.</li>
 * </ul>
 */
final class InstallDefaults {

  static final String JNDI_NAME = "jdbc/jackrabbit";

  private static final Pattern HSQL_SERVER_URL =
    Pattern.compile( "jdbc:hsqldb:hsql://(localhost|127\\.0\\.0\\.1)(:\\d+)?/([^;?]+).*" );

  private final File install;

  private final PrintStream out;

  /** Asks for a password: prompt in, password out (null when nobody can answer). */
  private final Function<String, String> askPassword;

  /** Whether something answers on this local port. */
  private final java.util.function.IntPredicate portAnswers;

  InstallDefaults( File install, PrintStream out, Function<String, String> askPassword,
                   java.util.function.IntPredicate portAnswers ) {
    this.install = install;
    this.out = out;
    this.askPassword = askPassword;
    this.portAnswers = portAnswers;
  }

  /** For the command line: prompts on the console, and checks ports on localhost. */
  static InstallDefaults forConsole( File install, PrintStream out ) {
    return new InstallDefaults( install, out, prompt -> {
      java.io.Console console = System.console();
      if ( console == null ) {
        return null;
      }
      char[] answer = console.readPassword( "%s", prompt );
      return answer == null ? null : new String( answer );
    }, InstallDefaults::localPortAnswers );
  }

  /**
   * The options for this install: {@code given} (the command line) wins over what is read here.
   *
   * @throws IllegalStateException with a message for the administrator when the install cannot be migrated as it is
   */
  Map<String, String> resolve( Map<String, String> given ) {
    File system = new File( install, "pentaho-solutions/system" );
    if ( !system.isDirectory() ) {
      throw new IllegalStateException( install + " is not a Pentaho server folder (no pentaho-solutions/system)" );
    }
    Map<String, String> opts = new LinkedHashMap<>( given );
    opts.remove( "install" );
    for ( String secret : new String[] { "source-password", "target-password" } ) {
      if ( opts.containsKey( secret ) ) {
        throw new IllegalStateException( "--" + secret + " is not taken with --install: passwords on the command line"
          + " end up in the shell history and the process list. The password is read from context.xml, or asked"
          + " for." );
      }
    }
    refuseWhileRunning();

    File jackrabbit = new File( system, "jackrabbit" );
    opts.putIfAbsent( "source-config", new File( jackrabbit, "repository.xml" ).getPath() );
    opts.putIfAbsent( "source-home", new File( jackrabbit, "repository" ).getPath() );

    Map<String, String> ds = dataSource();
    String url = ds.get( "url" );
    String sourceUrl = opts.containsKey( "source-url" ) ? opts.get( "source-url" ) : url;
    if ( sourceUrl != null && !opts.containsKey( "source-url" ) ) {
      String fileUrl = hsqldbFileUrl( url );
      if ( fileUrl != null ) {
        out.println( "The bundled HSQLDB runs only inside the server; reading its files directly: " + fileUrl );
        sourceUrl = fileUrl;
      }
      opts.put( "source-url", sourceUrl );
    }
    if ( ds.get( "driverClassName" ) != null ) {
      opts.putIfAbsent( "source-driver", ds.get( "driverClassName" ) );
    }
    if ( ds.get( "username" ) != null ) {
      opts.putIfAbsent( "source-user", ds.get( "username" ) );
    }
    if ( sourceUrl != null ) {
      opts.put( "source-password", password( ds.get( "password" ), "Password of " + opts.get( "source-user" )
        + " on " + sourceUrl + ": " ) );
    }

    if ( !opts.containsKey( "target-url" ) && !opts.containsKey( "target-segment" ) && !opts.containsKey( "check" ) ) {
      String store = springProperties( system ).getProperty( "oak.store", "document" ).trim();
      if ( "segment".equals( store ) ) {
        opts.put( "target-segment", new File( jackrabbit, "oak" ).getPath() );
      } else if ( "document".equals( store ) ) {
        if ( url == null || url.startsWith( "jdbc:hsqldb:" ) ) {
          throw new IllegalStateException( "oak.store=document keeps Oak's tables in the jdbc/jackrabbit database, and "
            + "Oak cannot use HSQLDB (" + url + "). Either set oak.store=segment in "
            + "pentaho-solutions/system/repository.spring.properties (Oak's file store: one server, no database), or "
            + "point jdbc/jackrabbit at H2, PostgreSQL, MySQL, Oracle, SQL Server or DB2 first." );
        }
        opts.put( "target-url", url );
        opts.putIfAbsent( "target-user", opts.get( "source-user" ) );
        opts.put( "target-password", opts.get( "source-password" ) );
      } else {
        throw new IllegalStateException( "Unknown oak.store=" + store
          + " in repository.spring.properties: document or segment" );
      }
    }
    return opts;
  }

  /** What the run will do, for the administrator to read before it starts (no passwords). */
  void describe( Map<String, String> opts ) {
    out.println( "Pentaho server:  " + install.getAbsolutePath() );
    out.println( "Source:          Jackrabbit 2, " + opts.get( "source-config" ) );
    if ( opts.get( "source-url" ) != null ) {
      out.println( "                 database " + opts.get( "source-url" ) + " as " + opts.get( "source-user" ) );
    }
    if ( opts.containsKey( "check" ) ) {
      out.println( "Mode:            pre-flight checks only (--check), nothing is written" );
    } else if ( opts.containsKey( "target-segment" ) ) {
      out.println( "Target:          Oak file store (oak.store=segment), " + opts.get( "target-segment" ) );
    } else {
      out.println( "Target:          Oak document store (oak.store=document), tables "
        + opts.getOrDefault( "table-prefix", "oak_" ) + "* in " + opts.get( "target-url" ) );
    }
    out.println();
    out.println( "The Jackrabbit 2 repository is only read. Back it up first all the same: pentaho-solutions/system/"
      + "jackrabbit, and its database (for the bundled server, tomcat/bin/data/hsqldb)." );
  }

  /** What to do after a verified run. */
  void nextSteps( Map<String, String> opts ) {
    out.println();
    out.println( "Next, in pentaho-solutions/system/repository.spring.properties:" );
    out.println( "  backend=oak" );
    out.println( "  oak.store=" + ( opts.containsKey( "target-segment" ) ? "segment" : "document" ) );
    out.println( "then start the server. To go back to Jackrabbit 2, run the previous release again: this tool did not"
      + " change its data (content created on Oak in the meantime stays on Oak)." );
  }

  private void refuseWhileRunning() {
    for ( int port : serverPorts() ) {
      if ( portAnswers.test( port ) ) {
        throw new IllegalStateException( "Something answers on port " + port + ", this server's port (tomcat/conf/"
          + "server.xml): stop the server first. The migration needs the repository to itself." );
      }
    }
  }

  /** Tomcat's shutdown and connector ports; Tomcat's defaults when server.xml is not there. */
  List<Integer> serverPorts() {
    List<Integer> ports = new ArrayList<>();
    File serverXml = new File( install, "tomcat/conf/server.xml" );
    if ( !serverXml.isFile() ) {
      ports.add( 8080 );
      return ports;
    }
    Document doc = parse( serverXml );
    addPort( ports, doc.getDocumentElement().getAttribute( "port" ) );
    NodeList connectors = doc.getElementsByTagName( "Connector" );
    for ( int i = 0; i < connectors.getLength(); i++ ) {
      addPort( ports, ( (Element) connectors.item( i ) ).getAttribute( "port" ) );
    }
    return ports;
  }

  private static void addPort( List<Integer> ports, String value ) {
    try {
      int port = Integer.parseInt( value.trim() );
      if ( port > 0 && !ports.contains( port ) ) {
        ports.add( port );
      }
    } catch ( NumberFormatException e ) {
      // "-1" turns the shutdown port off; ${...} placeholders cannot be checked
    }
  }

  /** The attributes of the jdbc/jackrabbit Resource in the WAR's context.xml; empty when there is none. */
  Map<String, String> dataSource() {
    Map<String, String> attrs = new LinkedHashMap<>();
    File contextXml = new File( install, "tomcat/webapps/pentaho/META-INF/context.xml" );
    if ( !contextXml.isFile() ) {
      return attrs;
    }
    NodeList resources = parse( contextXml ).getElementsByTagName( "Resource" );
    for ( int i = 0; i < resources.getLength(); i++ ) {
      Element r = (Element) resources.item( i );
      if ( JNDI_NAME.equals( r.getAttribute( "name" ) ) ) {
        for ( String a : new String[] { "driverClassName", "url", "username", "password" } ) {
          if ( r.hasAttribute( a ) ) {
            attrs.put( a, r.getAttribute( a ).trim() );
          }
        }
      }
    }
    return attrs;
  }

  /**
   * For the bundled HSQLDB server's URL ({@code jdbc:hsqldb:hsql://localhost:9001/jackrabbit}): the same database
   * opened from its files, as web.xml's hsqldb-databases names them (relative to tomcat/bin, where Tomcat starts).
   * Null for any other URL.
   */
  String hsqldbFileUrl( String url ) {
    if ( url == null ) {
      return null;
    }
    Matcher m = HSQL_SERVER_URL.matcher( url );
    if ( !m.matches() ) {
      return null;
    }
    String alias = m.group( 3 );
    File webXml = new File( install, "tomcat/webapps/pentaho/WEB-INF/web.xml" );
    if ( !webXml.isFile() ) {
      return null;
    }
    NodeList params = parse( webXml ).getElementsByTagName( "context-param" );
    for ( int i = 0; i < params.getLength(); i++ ) {
      Element p = (Element) params.item( i );
      if ( "hsqldb-databases".equals( text( p, "param-name" ) ) ) {
        for ( String entry : text( p, "param-value" ).split( "," ) ) {
          String[] parts = entry.trim().split( "@", 2 );
          if ( parts.length == 2 && parts[ 0 ].equals( alias ) && parts[ 1 ].startsWith( "file:" ) ) {
            File base = new File( parts[ 1 ].substring( "file:".length() ) );
            if ( !base.isAbsolute() ) {
              base = new File( new File( install, "tomcat/bin" ), base.getPath() );
            }
            // ifexists: a wrong path fails instead of quietly creating an empty database
            return "jdbc:hsqldb:file:" + base.toPath().normalize() + ";ifexists=true";
          }
        }
      }
    }
    return null;
  }

  private String password( String fromContext, String prompt ) {
    if ( fromContext != null && !fromContext.isEmpty() ) {
      String plain = decrypt( fromContext );
      if ( plain != null ) {
        return plain;
      }
      out.println( "The jdbc/jackrabbit password in context.xml is encrypted and could not be decrypted here." );
    }
    if ( fromContext != null && fromContext.isEmpty() ) {
      return "";
    }
    String answer = askPassword.apply( prompt );
    if ( answer == null ) {
      throw new IllegalStateException( "No password for the jdbc/jackrabbit database, and no console to ask on. Run "
        + "the script from a terminal." );
    }
    return answer;
  }

  /**
   * The password as the server's DecryptingDataSourceFactory reads it: plain, or "Encrypted ..." / "ENC:..."
   * decrypted with Pentaho's encoder (in WEB-INF/lib, on the script's classpath). Null when it cannot be decrypted.
   */
  static String decrypt( String value ) {
    if ( !value.startsWith( "ENC:" ) && !value.startsWith( "Encrypted " ) ) {
      return value;
    }
    try {
      Class<?> encr = Class.forName( "org.pentaho.support.encryption.Encr" );
      Object instance = encr.getMethod( "getInstance" ).invoke( null );
      Object plain = encr.getMethod( "decryptPasswordOptionallyEncrypted", String.class ).invoke( instance, value );
      return plain == null || value.equals( plain ) ? null : plain.toString();
    } catch ( ReflectiveOperationException | LinkageError | RuntimeException e ) {
      return null;
    }
  }

  private static Properties springProperties( File system ) {
    Properties p = new Properties();
    File f = new File( system, "repository.spring.properties" );
    if ( f.isFile() ) {
      try ( InputStream in = new FileInputStream( f ) ) {
        p.load( in );
      } catch ( IOException e ) {
        throw new IllegalStateException( "Cannot read " + f + ": " + e.getMessage(), e );
      }
    }
    return p;
  }

  private static String text( Element parent, String tag ) {
    NodeList l = parent.getElementsByTagName( tag );
    return l.getLength() == 0 ? "" : l.item( 0 ).getTextContent().trim();
  }

  private static Document parse( File f ) {
    try {
      DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
      dbf.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", false );
      dbf.setFeature( "http://apache.org/xml/features/nonvalidating/load-external-dtd", false );
      dbf.setExpandEntityReferences( false );
      return dbf.newDocumentBuilder().parse( f );
    } catch ( Exception e ) {
      throw new IllegalStateException( "Cannot read " + f + ": " + e.getMessage(), e );
    }
  }

  static boolean localPortAnswers( int port ) {
    try ( Socket s = new Socket() ) {
      s.connect( new InetSocketAddress( "localhost", port ), 500 );
      return true;
    } catch ( IOException e ) {
      return false;
    }
  }
}
