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

package org.pentaho.platform.security.userroledao.jackrabbit;


import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Properties;
import java.util.concurrent.Callable;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.jackrabbit.api.security.user.Group;
import org.apache.jackrabbit.api.security.user.User;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.apache.jackrabbit.core.RepositoryImpl;
import org.apache.jackrabbit.core.SessionImpl;
import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.apache.jackrabbit.core.security.principal.PrincipalImpl;
import org.apache.jackrabbit.core.security.user.PentahoUserManagerImpl;
import org.junit.Test;

/**
 * Measures Jackrabbit's <code>initializeHierarchyCache</code> search-index setting (QW-8). The shipped
 * <code>repository.xml</code> sets it to <code>false</code>; Jackrabbit's default is <code>true</code>, which builds
 * the index's parent cache in the background whenever an index reader opens instead of filling it on demand.
 * <p>
 * The cache serves Lucene queries with a path constraint. In Pentaho those are the user manager's searches (users and
 * groups live in the default workspace, next to the content, so they search the whole content index) and the filtered
 * trash lookup. This builds a repository with content nodes, users and groups once, then for each setting restarts
 * the repository on the same files (as a server restart would) and times the user-manager calls
 * <code>JcrUserRoleDao</code> makes: cold (first call after the restart) and warm. Opt-in:
 *
 * <pre>
 * mvn -o -pl api,repository verify -DrunITs -DfailIfNoTests=false -Dit.test=HierarchyCacheBenchmarkIT \
 *     -Drepo.bench=true [-Drepo.bench.nodes=100000 -Drepo.bench.users=1000 -Drepo.bench.runs=7]
 * </pre>
 */
@SuppressWarnings( "nls" )
public class HierarchyCacheBenchmarkIT {

  private static final String TENANT_PATH = "/pentaho/tenant0";

  /** The shipped search-index settings (assemblies/.../system/jackrabbit/repository.xml), plus the setting under test. */
  private static final String SEARCH_INDEX =
    "<SearchIndex class=\"org.apache.jackrabbit.core.query.lucene.SearchIndex\">\n"
      + "  <param name=\"path\" value=\"${wsp.home}/index\"/>\n"
      + "  <param name=\"extractorPoolSize\" value=\"0\"/>\n"
      + "  <param name=\"enableConsistencyCheck\" value=\"false\"/>\n"
      + "  <param name=\"respectDocumentOrder\" value=\"false\"/>\n"
      + "  <param name=\"initializeHierarchyCache\" value=\"%s\"/>\n"
      + "</SearchIndex>";

  @Test
  public void benchmarkHierarchyCache() throws Exception {
    if ( !Boolean.getBoolean( "repo.bench" ) ) {
      return; // opt-in with -Drepo.bench=true (this runner reports an assumption as a failure)
    }
    final int nodes = Integer.getInteger( "repo.bench.nodes", 100_000 );
    final int users = Integer.getInteger( "repo.bench.users", 1000 );
    final int runs = Integer.getInteger( "repo.bench.runs", 7 );

    File home = Files.createTempDirectory( "hierarchy-cache-bench" ).toFile();
    try {
      long t0 = System.nanoTime();
      RepositoryImpl repository = start( home, false );
      Session session = login( repository );
      buildContent( session, nodes );
      buildUsers( session, users );
      session.logout();
      repository.shutdown();
      System.out.printf( "REPO-BENCH hc setup nodes=%d users=%d seconds=%.1f%n", nodes, users,
        ( System.nanoTime() - t0 ) / 1e9 );

      // alternate the settings, so neither always runs on a warmer OS file cache
      for ( boolean cache : new boolean[] { true, false, true, false } ) {
        measure( home, cache, users, runs );
      }
    } finally {
      FileUtils.deleteDirectory( home );
    }
  }

  private void measure( File home, boolean cache, int users, int runs ) throws Exception {
    long t0 = System.nanoTime();
    RepositoryImpl repository = start( home, cache );
    Session session = login( repository );
    long startMs = ( System.nanoTime() - t0 ) / 1_000_000;
    try {
      UserManager userMgr = userManager( session );
      String label = "initializeHierarchyCache=" + cache;
      Callable<Integer> listUsers = () -> count( userMgr.findAuthorizables( "rep:principalName", null,
        UserManager.SEARCH_TYPE_USER ) );
      Callable<Integer> listRoles = () -> count( userMgr.findAuthorizables( "rep:principalName", null,
        UserManager.SEARCH_TYPE_GROUP ) );
      Callable<Integer> byPrincipal = () -> {
        int n = 0;
        for ( int u = 0; u < users; u += Math.max( 1, users / 20 ) ) {
          n += userMgr.getAuthorizable( new PrincipalImpl( "user-" + u ) ) != null ? 1 : 0;
        }
        return n;
      };
      Callable<Integer> byId = () -> {
        int n = 0;
        for ( int u = 0; u < users; u += Math.max( 1, users / 20 ) ) {
          n += userMgr.getAuthorizable( "user-" + u ) != null ? 1 : 0;
        }
        return n;
      };
      Callable<Integer> rolesOfUser = () -> count( ( (User) userMgr.getAuthorizable( "user-" + users / 2 ) )
        .memberOf() );
      Callable<Integer> roleMembers = () -> count( ( (Group) userMgr.getAuthorizable( "role-3" ) ).getMembers() );

      System.out.printf( "REPO-BENCH hc %s op=\"restart + login\" ms=%d%n", label, startMs );
      // cold: the first call after the restart, in the order a console would make them
      cold( label, "list users (cold)", listUsers );
      cold( label, "list roles (cold)", listRoles );
      cold( label, "20 lookups by principal (cold)", byPrincipal );
      warm( label, "list users", runs, listUsers );
      warm( label, "list roles", runs, listRoles );
      warm( label, "20 lookups by principal", runs, byPrincipal );
      warm( label, "20 lookups by id", runs, byId );
      warm( label, "roles of one user", runs, rolesOfUser );
      warm( label, "members of one role", runs, roleMembers );
    } finally {
      session.logout();
      repository.shutdown();
    }
  }

  private static void cold( String label, String op, Callable<Integer> call ) throws Exception {
    long t0 = System.nanoTime();
    int n = call.call();
    System.out.printf( "REPO-BENCH hc %s op=\"%s\" results=%d ms=%d%n", label, op, n,
      ( System.nanoTime() - t0 ) / 1_000_000 );
  }

  private static void warm( String label, String op, int runs, Callable<Integer> call ) throws Exception {
    int n = 0;
    long[] millis = new long[ runs ];
    for ( int i = 0; i < runs; i++ ) {
      long t0 = System.nanoTime();
      n = call.call();
      millis[ i ] = ( System.nanoTime() - t0 ) / 1_000_000;
    }
    Arrays.sort( millis );
    System.out.printf( "REPO-BENCH hc %s op=\"%s\" results=%d medianMs=%d bestMs=%d%n", label, op, n,
      millis[ runs / 2 ], millis[ 0 ] );
  }

  /** Folders of files shaped like Pentaho's: each file has a content child and a metadata child. */
  private static void buildContent( Session session, int nodes ) throws Exception {
    Node home = session.getRootNode().addNode( "pentaho", "nt:unstructured" ).addNode( "tenant0", "nt:unstructured" )
      .addNode( "home", "nt:unstructured" );
    int perFolder = 50;
    int made = 0;
    for ( int f = 0; made < nodes; f++ ) {
      Node folder = home.addNode( "folder-" + f, "nt:unstructured" );
      folder.setProperty( "title", "Folder " + f );
      made++;
      for ( int i = 0; i < perFolder && made < nodes; i++ ) {
        Node file = folder.addNode( "report-" + i + ".prpt", "nt:unstructured" );
        file.setProperty( "title", "Report " + i );
        file.setProperty( "locale", "en" );
        file.addNode( "content", "nt:unstructured" ).setProperty( "data", "x" );
        file.addNode( "metadata", "nt:unstructured" ).setProperty( "owner", "suzy" );
        made += 3;
      }
      session.save();
    }
  }

  private static void buildUsers( Session session, int users ) throws Exception {
    UserManager userMgr = userManager( session );
    for ( int u = 0; u < users; u++ ) {
      userMgr.createUser( "user-" + u, "password", new PrincipalImpl( "user-" + u ), "" );
      if ( u % 100 == 99 ) {
        session.save();
      }
    }
    session.save();
    for ( int r = 0; r < 10; r++ ) {
      Group group = userMgr.createGroup( new PrincipalImpl( "role-" + r ), "" );
      for ( int u = r * users / 10; u < ( r + 1 ) * users / 10; u++ ) {
        group.addMember( userMgr.getAuthorizable( "user-" + u ) );
      }
      session.save();
    }
  }

  /** The user manager <code>AbstractJcrBackedUserRoleDao</code> builds for a tenant. */
  private static UserManager userManager( Session session ) throws Exception {
    Properties config = new Properties();
    config.put( PentahoUserManagerImpl.PARAM_USERS_PATH, PentahoUserManagerImpl.USERS_PATH + TENANT_PATH );
    config.put( PentahoUserManagerImpl.PARAM_GROUPS_PATH, PentahoUserManagerImpl.GROUPS_PATH + TENANT_PATH );
    return new PentahoUserManagerImpl( (SessionImpl) session, session.getUserID(), config );
  }

  private static RepositoryImpl start( File home, boolean cache ) throws Exception {
    String xml;
    // the unit tests' repository config (not on the IT classpath; failsafe runs in the module directory)
    try ( InputStream in = Files.newInputStream( new File( "src/test/resources/jackrabbit/repository.xml" ).toPath() ) ) {
      xml = IOUtils.toString( in, StandardCharsets.UTF_8 );
    }
    // the IT classpath has Derby, not H2
    xml = xml.replace( "pool.H2PersistenceManager", "pool.DerbyPersistenceManager" )
      .replaceAll( "jdbc:h2:([^\"]*)/db", "jdbc:derby:$1/db;create=true" );
    // the workspace's search index only; the repository-level one indexes versions
    String marker = "<Workspace name=\"${wsp.name}\">";
    int ws = xml.indexOf( marker );
    int from = xml.indexOf( "<SearchIndex", ws );
    int to = xml.indexOf( "</SearchIndex>", from ) + "</SearchIndex>".length();
    xml = xml.substring( 0, from ) + String.format( SEARCH_INDEX, cache ) + xml.substring( to );
    // the workspace keeps a copy of its config from the first start: replace it so the setting takes effect
    File wsConfig = new File( home, "workspaces/default/workspace.xml" );
    if ( wsConfig.exists() ) {
      String wsXml = FileUtils.readFileToString( wsConfig, StandardCharsets.UTF_8 );
      wsXml = wsXml.replaceAll( "initializeHierarchyCache\" value=\"(true|false)\"",
        "initializeHierarchyCache\" value=\"" + cache + "\"" );
      FileUtils.writeStringToFile( wsConfig, wsXml, StandardCharsets.UTF_8 );
    }
    RepositoryConfig config = RepositoryConfig.create(
      new ByteArrayInputStream( xml.getBytes( StandardCharsets.UTF_8 ) ), home.getAbsolutePath() );
    return RepositoryImpl.create( config );
  }

  private static Session login( RepositoryImpl repository ) throws Exception {
    return repository.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
  }

  private static int count( Iterator<?> it ) {
    int n = 0;
    while ( it.hasNext() ) {
      it.next();
      n++;
    }
    return n;
  }
}
