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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import java.io.IOException;
import java.io.InputStream;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.yaml.snakeyaml.Yaml;

/**
 * Pentaho's magic ACEs for one session (a port of the loop in {@code PentahoEntryCollector#getAcesIncludingMagicAces}):
 * each rule in {@code jcr/config.yaml} grants its privileges to the session's user on the rule's path, its children
 * (except listed subtrees) and/or its ancestors, if one of the user's runtime roles is bound to the rule's logical
 * role. {@code {0}} in a rule's path is the tenant's root folder.
 * <p>
 * Rules are matched against the path of the ACL the entries are added to (the first non-inheriting ACL), as before.
 */
public final class PentahoMagicAces implements PentahoAccessEvaluator.MagicAceSource {

  /** The classpath resource the rules are read from, shared with Jackrabbit 2's PentahoEntryCollector. */
  public static final String RULES_RESOURCE = "jcr/config.yaml";

  /** One rule from the YAML file. */
  public static final class Rule {
    final String path;
    final String logicalRole;
    final Set<String> privileges;
    final boolean applyToTarget;
    final boolean applyToChildren;
    final boolean applyToAncestors;
    final List<String> exceptChildren;

    public Rule( String path, String logicalRole, Set<String> privileges, boolean applyToTarget,
                 boolean applyToChildren, boolean applyToAncestors, List<String> exceptChildren ) {
      this.path = path;
      this.logicalRole = logicalRole;
      this.privileges = Collections.unmodifiableSet( new LinkedHashSet<>( privileges ) );
      this.applyToTarget = applyToTarget;
      this.applyToChildren = applyToChildren;
      this.applyToAncestors = applyToAncestors;
      this.exceptChildren = exceptChildren == null ? Collections.emptyList() : new ArrayList<>( exceptChildren );
    }
  }

  private final List<Rule> rules;

  private final String tenantRoot;

  private final String userPrincipal;

  private final Set<String> boundLogicalRoles;

  /**
   * @param rules             the rules ({@link #loadRules()})
   * @param tenantRoot        the tenant's root folder, substituted for {@code {0}}
   * @param userPrincipal     the session's user principal name: the principal the entries are for
   * @param boundLogicalRoles the logical roles the user's runtime roles are bound to
   */
  public PentahoMagicAces( List<Rule> rules, String tenantRoot, String userPrincipal, Set<String> boundLogicalRoles ) {
    this.rules = rules;
    this.tenantRoot = tenantRoot;
    this.userPrincipal = userPrincipal;
    this.boundLogicalRoles = boundLogicalRoles;
  }

  @Override
  public List<PentahoAce> magicAces( String path, String owner ) {
    List<PentahoAce> aces = new ArrayList<>();
    for ( Rule rule : rules ) {
      if ( !boundLogicalRoles.contains( rule.logicalRole ) ) {
        continue;
      }
      String rulePath = MessageFormat.format( rule.path, tenantRoot );
      boolean match = rule.applyToTarget && path.equals( rulePath );
      if ( !match && rule.applyToChildren ) {
        match = path.startsWith( rulePath + "/" );
        if ( match ) {
          for ( String except : rule.exceptChildren ) {
            if ( path.startsWith( MessageFormat.format( except, tenantRoot ) + "/" ) ) {
              match = false;
              break;
            }
          }
        }
      }
      if ( !match && rule.applyToAncestors ) {
        match = rulePath.startsWith( path + "/" );
      }
      if ( match ) {
        aces.add( new PentahoAce( userPrincipal, true, rule.privileges ) );
      }
    }
    return aces;
  }

  /** Reads the rules from {@value #RULES_RESOURCE} on the classpath. */
  public static List<Rule> loadRules() throws IOException {
    try ( InputStream in = PentahoMagicAces.class.getClassLoader().getResourceAsStream( RULES_RESOURCE ) ) {
      if ( in == null ) {
        throw new IOException( "Magic ACE rules not found on the classpath: " + RULES_RESOURCE );
      }
      return parseRules( in );
    }
  }

  @SuppressWarnings( "unchecked" )
  static List<Rule> parseRules( InputStream yamlStream ) {
    Map<String, Object> yaml = (Map<String, Object>) new Yaml().load( yamlStream );
    List<Rule> rules = new ArrayList<>();
    for ( Map<String, Object> r : (List<Map<String, Object>>) yaml.get( "MagicAces" ) ) {
      rules.add( new Rule( r.get( "path" ).toString(), r.get( "logicalRole" ).toString(),
        new LinkedHashSet<>( (List<String>) r.get( "privileges" ) ),
        Boolean.parseBoolean( String.valueOf( r.get( "applyToTarget" ) ) ),
        Boolean.parseBoolean( String.valueOf( r.get( "applyToChildren" ) ) ),
        Boolean.parseBoolean( String.valueOf( r.get( "applyToAncestors" ) ) ),
        (List<String>) r.get( "exceptChildren" ) ) );
    }
    return Collections.unmodifiableList( rules );
  }
}
