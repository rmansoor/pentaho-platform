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

import java.util.HashSet;
import java.util.Set;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.PropertyIterator;
import javax.jcr.PropertyType;
import javax.jcr.Session;
import javax.jcr.Value;

import org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.MigrationReport.Level;

/**
 * Checks a Jackrabbit 2 repository before it is copied (read only):
 * <ul>
 * <li>same-name siblings: Oak has none (error);</li>
 * <li>access control entries for principals that are neither a user or group stored in the repository nor one of
 * Pentaho's special names: users and roles from LDAP or JDBC security look the same, so a warning;</li>
 * <li>large string values: Oak keeps them in its documents (warning above {@link #LARGE_STRING} characters).</li>
 * </ul>
 */
public class Preflight {

  static final String STEP = "preflight";

  static final int LARGE_STRING = 1024 * 1024;

  private final MigrationReport report;

  private final Set<String> principals = new HashSet<>();

  private final Set<String> aclPrincipals = new HashSet<>();

  public Preflight( MigrationReport report ) {
    this.report = report;
  }

  /**
   * @param session  a session on the default workspace (content, and the users Pentaho stores there)
   * @param security a session on Jackrabbit's security workspace (its own users), or null
   */
  public void run( Session session, Session security ) throws Exception {
    walk( session.getRootNode() );
    if ( security != null && security.nodeExists( "/rep:security" ) ) {
      securityWorkspaceUsers( security.getNode( "/rep:security" ) );
    }
    for ( String principal : aclPrincipals ) {
      if ( !principals.contains( principal ) && !isSpecial( principal ) ) {
        report.add( Level.WARNING, STEP, "ACL entries for principals not stored in the repository (LDAP/JDBC users "
          + "and roles look the same; deleted ones are orphans)", principal );
      }
    }
  }

  /**
   * oak-upgrade copies the default workspace, where Pentaho keeps its users and roles (JcrUserRoleDao), not Jackrabbit's
   * security workspace, which normally holds only Jackrabbit's own users and groups (admin, anonymous, administrators,
   * UserAdmin, GroupAdmin).
   */
  private void securityWorkspaceUsers( Node node ) throws Exception {
    String type = node.getPrimaryNodeType().getName();
    if ( ( "rep:User".equals( type ) || "rep:Group".equals( type ) ) && node.hasProperty( "rep:principalName" ) ) {
      String name = node.getProperty( "rep:principalName" ).getString();
      principals.add( name );
      if ( !JACKRABBIT_OWN.contains( name ) && !name.equals( node.getSession().getUserID() ) ) {
        report.add( Level.WARNING, STEP, "users and groups in Jackrabbit's security workspace (not copied: Pentaho "
          + "keeps its users in the default workspace)", name );
      }
      return;
    }
    NodeIterator children = node.getNodes();
    while ( children.hasNext() ) {
      securityWorkspaceUsers( children.nextNode() );
    }
  }

  /** What Jackrabbit 2 itself puts in its security workspace. */
  private static final Set<String> JACKRABBIT_OWN = new HashSet<>( java.util.Arrays.asList( "admin", "anonymous",
    "administrators", "UserAdmin", "GroupAdmin" ) );

  static boolean isSpecial( String principal ) {
    return "everyone".equals( principal ) || "administrators".equals( principal )
      || principal.startsWith( "org.pentaho.jcr:" );
  }

  private void walk( Node node ) throws Exception {
    String path = node.getPath();
    if ( "/jcr:system".equals( path ) ) {
      return;
    }
    report.count( "source nodes checked", 1 );
    if ( node.getIndex() > 1 ) {
      report.add( Level.ERROR, STEP, "same-name siblings (Oak has none: rename or remove them first)", path );
    }
    String type = node.getPrimaryNodeType().getName();
    if ( "rep:User".equals( type ) || "rep:Group".equals( type ) || "rep:SystemUser".equals( type ) ) {
      if ( node.hasProperty( "rep:principalName" ) ) {
        principals.add( node.getProperty( "rep:principalName" ).getString() );
      }
    }
    if ( ( "rep:GrantACE".equals( type ) || "rep:DenyACE".equals( type ) ) && node.hasProperty( "rep:principalName" ) ) {
      aclPrincipals.add( node.getProperty( "rep:principalName" ).getString() );
    }
    PropertyIterator props = node.getProperties();
    while ( props.hasNext() ) {
      Property p = props.nextProperty();
      if ( p.getType() == PropertyType.STRING ) {
        for ( Value v : p.isMultiple() ? p.getValues() : new Value[] { p.getValue() } ) {
          if ( v.getString().length() > LARGE_STRING ) {
            report.add( Level.WARNING, STEP, "string values over " + LARGE_STRING + " characters", p.getPath() );
          }
        }
      }
    }
    NodeIterator children = node.getNodes();
    while ( children.hasNext() ) {
      walk( children.nextNode() );
    }
  }
}
