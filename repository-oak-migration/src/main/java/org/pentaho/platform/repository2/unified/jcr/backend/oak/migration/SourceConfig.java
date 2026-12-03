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
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Opens a Pentaho Jackrabbit 2 repository outside the server. Pentaho's repository.xml reaches its database through
 * JNDI and uses Pentaho's login and access control (SpringSecurityLoginModule, PentahoACLProvider), which need a running
 * platform. This writes a copy of the configuration, and of each workspace's, that does not:
 * <ul>
 * <li>JNDI data sources become the given JDBC connection;</li>
 * <li>Jackrabbit's default security, with Pentaho's admin id and Jackrabbit 2's user and group paths stated (Oak's
 * defaults differ, and oak-upgrade copies users to the paths the source declares);</li>
 * <li>no search index (the copy does not need it; Jackrabbit would otherwise open and update the source's), no cluster
 * journal.</li>
 * </ul>
 * The repository's own files and tables are used in place: run with the server stopped, on a backup.
 */
public class SourceConfig {

  static final String USERS_PATH = "/rep:security/rep:authorizables/rep:users";

  static final String GROUPS_PATH = "/rep:security/rep:authorizables/rep:groups";

  private final File repositoryXml;

  private final File home;

  private final String jdbcDriver;

  private final String jdbcUrl;

  private final String jdbcUser;

  private final String jdbcPassword;

  private final String adminId;

  /**
   * @param repositoryXml the server's jackrabbit/repository.xml
   * @param home          the repository home (jackrabbit/repository)
   * @param jdbcUrl       the database behind jdbc/jackrabbit (null if the configuration uses no JNDI data source)
   * @param adminId       Pentaho's repository admin (repositoryAdminUsername), used to log in
   */
  public SourceConfig( File repositoryXml, File home, String jdbcDriver, String jdbcUrl, String jdbcUser,
                       String jdbcPassword, String adminId ) {
    this.repositoryXml = repositoryXml;
    this.home = home;
    this.jdbcDriver = jdbcDriver;
    this.jdbcUrl = jdbcUrl;
    this.jdbcUser = jdbcUser;
    this.jdbcPassword = jdbcPassword;
    this.adminId = adminId;
  }

  public String getAdminId() {
    return adminId;
  }

  /**
   * Refuses a repository that is in use (the server running): Jackrabbit 2 holds a file lock on .lock in its home while
   * open. The tool opens the repository with this same home, so Jackrabbit's own lock check applies too; this says
   * what is wrong before anything is opened.
   */
  public void requireNotInUse() throws java.io.IOException {
    java.io.File lock = new java.io.File( home, ".lock" );
    if ( !lock.exists() ) {
      return;
    }
    try ( java.io.RandomAccessFile file = new java.io.RandomAccessFile( lock, "rw" );
          java.nio.channels.FileChannel channel = file.getChannel() ) {
      java.nio.channels.FileLock held = channel.tryLock();
      if ( held == null ) {
        throw inUse();
      }
      held.release();
    } catch ( java.nio.channels.OverlappingFileLockException e ) {
      throw inUse();
    }
  }

  private IllegalStateException inUse() {
    return new IllegalStateException( "The Jackrabbit 2 repository in " + home.getAbsolutePath() + " is in use: stop "
      + "the server (and anything else using the repository) before migrating" );
  }

  /** Writes the offline configuration under workDir and returns it. */
  public RepositoryConfig write( File workDir ) throws Exception {
    File workspaces = new File( workDir, "workspaces" );
    Document repo = parse( repositoryXml );
    Element root = repo.getDocumentElement();
    String sourceWorkspaces = new File( home, "workspaces" ).getAbsolutePath();
    for ( Element w : children( root, "Workspaces" ) ) {
      String rootPath = w.getAttribute( "rootPath" );
      if ( rootPath != null && !rootPath.isEmpty() ) {
        sourceWorkspaces = rootPath.replace( "${rep.home}", home.getAbsolutePath() );
      }
      w.setAttribute( "rootPath", workspaces.getAbsolutePath() );
    }
    rewrite( root );
    replaceSecurity( repo );
    removeAll( root, "Cluster" );
    File[] existing = new File( sourceWorkspaces ).listFiles( File::isDirectory );
    if ( existing != null ) {
      for ( File source : existing ) {
        File config = new File( source, "workspace.xml" );
        if ( config.isFile() ) {
          Document ws = parse( config );
          rewrite( ws.getDocumentElement() );
          File target = new File( workspaces, source.getName() );
          Files.createDirectories( target.toPath() );
          save( ws, new File( target, "workspace.xml" ), "${wsp.home}", source.getAbsolutePath() );
        }
      }
    }
    File out = new File( workDir, "repository.xml" );
    save( repo, out, null, null );
    return RepositoryConfig.create( out.getAbsolutePath(), home.getAbsolutePath() );
  }

  /** JNDI data sources to JDBC; no search index; Jackrabbit's own access control. */
  private void rewrite( Element root ) {
    NodeList params = root.getElementsByTagName( "param" );
    List<Element> list = new ArrayList<>();
    for ( int i = 0; i < params.getLength(); i++ ) {
      list.add( (Element) params.item( i ) );
    }
    for ( Element param : list ) {
      String name = param.getAttribute( "name" );
      String value = param.getAttribute( "value" );
      if ( "driver".equals( name ) && "javax.naming.InitialContext".equals( value ) ) {
        requireJdbc();
        param.setAttribute( "value", jdbcDriver );
        Element owner = (Element) param.getParentNode();
        addParam( owner, "user", jdbcUser );
        addParam( owner, "password", jdbcPassword );
      } else if ( "url".equals( name ) && value.startsWith( "java:" ) ) {
        requireJdbc();
        param.setAttribute( "value", jdbcUrl );
      }
    }
    removeAll( root, "SearchIndex" );
    removeAll( root, "WorkspaceSecurity" );
  }

  private void requireJdbc() {
    if ( jdbcUrl == null || jdbcDriver == null ) {
      throw new IllegalArgumentException( "The repository configuration uses a JNDI data source: give the source "
        + "database's JDBC driver and URL" );
    }
  }

  private static void addParam( Element owner, String name, String value ) {
    if ( value == null ) {
      return;
    }
    for ( Element p : children( owner, "param" ) ) {
      if ( name.equals( p.getAttribute( "name" ) ) ) {
        p.setAttribute( "value", value );
        return;
      }
    }
    Element p = owner.getOwnerDocument().createElement( "param" );
    p.setAttribute( "name", name );
    p.setAttribute( "value", value );
    owner.appendChild( p );
  }

  private void replaceSecurity( Document repo ) {
    Element root = repo.getDocumentElement();
    String securityWorkspace = "security";
    for ( Element old : children( root, "Security" ) ) {
      for ( Element sm : children( old, "SecurityManager" ) ) {
        if ( !sm.getAttribute( "workspaceName" ).isEmpty() ) {
          securityWorkspace = sm.getAttribute( "workspaceName" );
        }
      }
      Element security = repo.createElement( "Security" );
      security.setAttribute( "appName", "Jackrabbit" );
      Element sm = repo.createElement( "SecurityManager" );
      sm.setAttribute( "class", "org.apache.jackrabbit.core.DefaultSecurityManager" );
      sm.setAttribute( "workspaceName", securityWorkspace );
      Element um = repo.createElement( "UserManager" );
      um.setAttribute( "class", "org.apache.jackrabbit.core.security.user.UserManagerImpl" );
      addParam( um, "usersPath", USERS_PATH );
      addParam( um, "groupsPath", GROUPS_PATH );
      sm.appendChild( um );
      security.appendChild( sm );
      Element am = repo.createElement( "AccessManager" );
      am.setAttribute( "class", "org.apache.jackrabbit.core.security.DefaultAccessManager" );
      security.appendChild( am );
      Element lm = repo.createElement( "LoginModule" );
      lm.setAttribute( "class", "org.apache.jackrabbit.core.security.authentication.DefaultLoginModule" );
      addParam( lm, "adminId", adminId );
      addParam( lm, "anonymousId", "anonymous" );
      security.appendChild( lm );
      root.replaceChild( security, old );
    }
  }

  private static List<Element> children( Element parent, String tag ) {
    List<Element> found = new ArrayList<>();
    for ( Node n = parent.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && tag.equals( ( (Element) n ).getTagName() ) ) {
        found.add( (Element) n );
      }
    }
    return found;
  }

  private static void removeAll( Element root, String tag ) {
    NodeList found = root.getElementsByTagName( tag );
    List<Node> list = new ArrayList<>();
    for ( int i = 0; i < found.getLength(); i++ ) {
      list.add( found.item( i ) );
    }
    for ( Node n : list ) {
      n.getParentNode().removeChild( n );
    }
  }

  private static Document parse( File file ) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware( false );
    f.setFeature( "http://apache.org/xml/features/nonvalidating/load-external-dtd", false );
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", false );
    f.setExpandEntityReferences( false );
    return f.newDocumentBuilder().parse( file );
  }

  private static void save( Document doc, File file, String token, String replacement ) throws Exception {
    Transformer t = TransformerFactory.newInstance().newTransformer();
    t.setOutputProperty( OutputKeys.INDENT, "yes" );
    // keep the DOCTYPE, so Jackrabbit validates the configuration as it does the original
    if ( doc.getDoctype() != null ) {
      if ( doc.getDoctype().getPublicId() != null ) {
        t.setOutputProperty( OutputKeys.DOCTYPE_PUBLIC, doc.getDoctype().getPublicId() );
      }
      if ( doc.getDoctype().getSystemId() != null ) {
        t.setOutputProperty( OutputKeys.DOCTYPE_SYSTEM, doc.getDoctype().getSystemId() );
      }
    }
    java.io.StringWriter out = new java.io.StringWriter();
    t.transform( new DOMSource( doc ), new StreamResult( out ) );
    String xml = out.toString();
    if ( token != null ) {
      xml = xml.replace( token, replacement );
    }
    write( file, xml );
  }

  private static void write( File file, String content ) throws IOException {
    Files.write( file.toPath(), content.getBytes( java.nio.charset.StandardCharsets.UTF_8 ) );
  }
}
