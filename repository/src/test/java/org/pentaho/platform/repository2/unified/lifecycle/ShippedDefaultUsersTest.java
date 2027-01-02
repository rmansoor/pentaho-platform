/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.lifecycle;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-525: a server ships with no sample user and no published password for one. Reads the files the server ships
 * (assemblies/pentaho-solutions): the users made at start-up, the in-memory security file, and the sign-in page's
 * settings. {@link DefaultUserRepositoryLifecycleManager} makes every user in the list that doesn't exist at every start,
 * so a name left in the list comes back after an administrator deletes it.
 */
public class ShippedDefaultUsersTest {

  private static final String SYSTEM = "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/";
  private static final File DEFAULT_USERS = new File( SYSTEM + "defaultUser.spring.xml" );
  private static final File MEMORY_SECURITY = new File( SYSTEM + "applicationContext-spring-security-memory.xml" );
  private static final File PENTAHO_XML =
    new File( "../assemblies/pentaho-solutions/src/main/resources-filtered/pentaho-solutions/system/pentaho.xml" );

  private static Document parse( File file ) throws Exception {
    assertTrue( "shipped file at " + file.getAbsolutePath(), file.isFile() );
    return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse( file );
  }

  private static Element byId( Document doc, String tag, String id ) {
    NodeList all = doc.getElementsByTagName( tag );
    for ( int i = 0; i < all.getLength(); i++ ) {
      Element e = (Element) all.item( i );
      if ( id.equals( e.getAttribute( "id" ) ) ) {
        return e;
      }
    }
    throw new AssertionError( "no <" + tag + " id=\"" + id + "\"> in the shipped file" );
  }

  private static List<Element> children( Element parent, String tag ) {
    List<Element> out = new ArrayList<>();
    NodeList all = parent.getChildNodes();
    for ( int i = 0; i < all.getLength(); i++ ) {
      if ( all.item( i ) instanceof Element && tag.equals( ( (Element) all.item( i ) ).getTagName() ) ) {
        out.add( (Element) all.item( i ) );
      }
    }
    return out;
  }

  @Test
  public void onlyTheFirstAdministratorIsMadeAtStartUp() throws Exception {
    Element map = byId( parse( DEFAULT_USERS ), "util:map", "defaultUserRoleMappings" );
    List<Element> entries = children( map, "entry" );
    assertEquals( "one user is made at start-up", 1, entries.size() );
    Element admin = entries.get( 0 );
    assertEquals( "the administrator, by the platform's own name for it", "singleTenantAdminUserName", admin.getAttribute( "key-ref" ) );
    assertEquals( "no user named in the file", "", admin.getAttribute( "key" ) );
  }

  /** CWBA-961: Report Author makes and saves reports in the web Report Designer, which needs Create Content. */
  @Test
  public void reportAuthorMayCreateContent() throws Exception {
    List<String> perms = new ArrayList<>();
    for ( Element v : children( byId( parse( DEFAULT_USERS ), "util:list", "reportAuthor" ), "value" ) ) {
      perms.add( v.getTextContent().trim() );
    }
    assertTrue( "Report Author has Create Content (" + perms + ")", perms.contains( "org.pentaho.repository.create" ) );
    assertTrue( "and still publishes (" + perms + ")", perms.contains( "org.pentaho.security.publish" ) );
  }

  /** CWBA-1043: Business Analyst saves analyses, reports and dashboards, which needs Create Content. */
  @Test
  public void businessAnalystMayCreateContent() throws Exception {
    List<String> perms = new ArrayList<>();
    for ( Element v : children( byId( parse( DEFAULT_USERS ), "util:list", "businessAnalyst" ), "value" ) ) {
      perms.add( v.getTextContent().trim() );
    }
    assertEquals( List.of( "org.pentaho.security.publish", "org.pentaho.repository.create" ), perms );
  }

  @Test
  public void theRolesTheSampleUsersNeedAreStillMadeAtStartUp() throws Exception {
    Element roles = byId( parse( DEFAULT_USERS ), "util:map", "role-mappings" );
    List<String> names = new ArrayList<>();
    for ( Element e : children( roles, "entry" ) ) {
      names.add( e.getAttribute( "key" ) );
    }
    for ( String role : new String[] { "Power User", "Business Analyst", "Report Author" } ) {
      assertTrue( role + " is made at start-up: the sample users need it (" + names + ")", names.contains( role ) );
    }
  }

  /**
   * CWBA-1522: Studio Pipelines' designer needs its own permission, Design pipelines ({@code pipelines.design}). A new
   * server makes the role Pipeline Designer with it, and gives it to no other role (Administrator holds every
   * permission); Authenticated doesn't get it. The plugin declares the permission itself (helix-plugin.json), and the
   * Plugin Manager never makes the roles a plugin names, so the role is made here.
   */
  @Test
  public void pipelineDesignerIsMadeWithDesignPipelines() throws Exception {
    Document doc = parse( DEFAULT_USERS );
    String list = null;
    for ( Element e : children( byId( doc, "util:map", "role-mappings" ), "entry" ) ) {
      if ( "Pipeline Designer".equals( e.getAttribute( "key" ) ) ) {
        list = e.getAttribute( "value-ref" );
      }
    }
    assertTrue( "Pipeline Designer is made at start-up", list != null );
    List<String> perms = new ArrayList<>();
    for ( Element v : children( byId( doc, "util:list", list ), "value" ) ) {
      perms.add( v.getTextContent().trim() );
    }
    assertEquals( List.of( "pipelines.use", "pipelines.design", "org.pentaho.repository.read",
      "org.pentaho.repository.create", "org.pentaho.repository.execute" ), perms );
  }

  @Test
  public void noOtherShippedRoleDesignsPipelines() throws Exception {
    Document doc = parse( DEFAULT_USERS );
    for ( Element e : children( byId( doc, "util:map", "role-mappings" ), "entry" ) ) {
      if ( "Pipeline Designer".equals( e.getAttribute( "key" ) ) ) {
        continue;
      }
      for ( Element v : children( byId( doc, "util:list", e.getAttribute( "value-ref" ) ), "value" ) ) {
        assertFalse( e.getAttribute( "key" ) + " designs pipelines", v.getTextContent().trim().startsWith( "pipelines." ) );
      }
    }
    // nor Authenticated: its bindings for a new server are in repository.spring.xml
    String repository = new String( java.nio.file.Files.readAllBytes( new File( SYSTEM + "repository.spring.xml" ).toPath() ),
      java.nio.charset.StandardCharsets.UTF_8 );
    assertFalse( "Authenticated designs pipelines", repository.contains( "pipelines.design" ) );
  }

  @Test
  public void theInMemorySecurityFileHasNoSampleUsers() throws Exception {
    NodeList props = parse( MEMORY_SECURITY ).getElementsByTagName( "prop" );
    List<String> users = new ArrayList<>();
    for ( int i = 0; i < props.getLength(); i++ ) {
      Element p = (Element) props.item( i );
      // a user line is "name -> password,role,role"; other props of the file have no roles
      if ( p.getTextContent().contains( "Authenticated" ) ) {
        users.add( p.getAttribute( "key" ) );
      }
    }
    assertEquals( List.of( "admin" ), users );
  }

  @Test
  public void theSignInPageNamesNoSampleUsers() throws Exception {
    Document doc = parse( PENTAHO_XML );
    for ( String setting : new String[] { "login-show-users-list", "login-show-sample-users-hint" } ) {
      NodeList found = doc.getElementsByTagName( setting );
      assertEquals( setting + " is set once", 1, found.getLength() );
      assertEquals( setting, "false", found.item( 0 ).getTextContent().trim() );
    }
  }
}
