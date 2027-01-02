/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Navigation rules per role (CWBA-1498), from brand.json's {@code layout}: what the console hides for a user (areas,
 * New items, admin tabs), the links it adds to the rail, and the page it starts on.
 * <ul>
 *   <li>A user gets the <b>first</b> rule in {@code layout.roles} that names one of their roles (exactly, as the
 *   server spells it), or {@code "*"}; with none, nothing is hidden. The order is the administrator's.</li>
 *   <li>Links: everyone's ({@code layout.navLinks}), then the rule's; labels in the user's language when the pack has
 *   them ({@code localized.<lang>.navLinks}). Labels are plain text: the console shows them as text.</li>
 *   <li>Start page: the rule's, else everyone's, else none (the console's own). Only ever a path in the console
 *   ({@link #startPageProblem}); anything else is dropped here too, so no brand.json can send a user to another
 *   site.</li>
 *   <li>A user who holds Manage Branding always keeps Administration and its Branding tab, so no rule can lock the
 *   people who fix the rules out of them.</li>
 * </ul>
 * Hiding is for comfort only. Nothing here grants anything, and the server's permission checks stay as they are:
 * a hidden area's API still answers a user who may use it, and still refuses one who may not.
 */
public final class BrandNav {

  public static final String EVERYONE = "*";
  /** Kept for users who hold Manage Branding. */
  static final String ADMIN_AREA = "admin";
  static final String BRANDING_TAB = "branding";

  private static final Pattern CONSOLE_PATH = Pattern.compile( "/[A-Za-z0-9._~%!$&'()*+,;=:@/?#-]{0,199}" );

  private BrandNav() {
  }

  /** What is wrong with a start page, or null when it is a path in the console. */
  public static String startPageProblem( String path ) {
    if ( path == null || !CONSOLE_PATH.matcher( path ).matches() ) {
      return "must be a page in the console: one leading /, letters, digits and URL punctuation, at most 200 characters";
    }
    if ( path.contains( "//" ) ) {
      return "must not hold // (that could be another site)";
    }
    String decoded;
    try {
      decoded = URLDecoder.decode( path.replace( "+", "%2B" ), StandardCharsets.UTF_8 );
    } catch ( IllegalArgumentException e ) {
      return "has a broken %-escape";
    }
    if ( decoded.contains( "//" ) || decoded.contains( "\\" ) || decoded.chars().anyMatch( c -> c < 0x20 || c == 0x7f ) ) {
      return "must not hold //, a backslash or a control character, also %-escaped";
    }
    return null;
  }

  /**
   * The navigation block for a user, as the bootstrap and {@code GET /api/helix/brand/nav} give it:
   * {@code rule} (the index of the rule that applies, or null), {@code hideAreas}, {@code hideNewItems},
   * {@code hideAdminTabs}, {@code navLinks} ({@code id}, {@code label}, {@code url}) and {@code startPage} (or null).
   */
  public static Map<String, Object> resolve( JsonNode brand, String language, Collection<String> roles,
                                             boolean canManageBranding ) {
    JsonNode layout = brand.path( "layout" );
    JsonNode loc = BrandView.localized( brand, language );
    Integer index = null;
    JsonNode rule = null;
    JsonNode rules = layout.path( "roles" );
    Set<String> mine = roles == null ? Set.of() : new HashSet<>( roles );
    for ( int i = 0; i < rules.size() && rule == null; i++ ) {
      for ( JsonNode r : rules.get( i ).path( "roles" ) ) {
        if ( EVERYONE.equals( r.asText() ) || mine.contains( r.asText() ) ) {
          rule = rules.get( i );
          index = i;
          break;
        }
      }
    }
    JsonNode none = com.fasterxml.jackson.databind.node.MissingNode.getInstance();
    JsonNode r = rule == null ? none : rule;
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "rule", index );
    List<String> areas = ids( r.path( "hideAreas" ) );
    List<String> tabs = ids( r.path( "hideAdminTabs" ) );
    if ( canManageBranding ) {
      areas.remove( ADMIN_AREA );
      tabs.remove( BRANDING_TAB );
    }
    out.put( "hideAreas", areas );
    out.put( "hideNewItems", ids( r.path( "hideNewItems" ) ) );
    out.put( "hideAdminTabs", tabs );
    List<Map<String, Object>> links = new ArrayList<>();
    links( layout.path( "navLinks" ), loc, links );
    links( r.path( "navLinks" ), loc, links );
    out.put( "navLinks", links );
    String start = null;
    for ( JsonNode s : List.of( r.path( "startPage" ), layout.path( "startPage" ) ) ) {
      if ( s.isTextual() ) {
        start = s.asText();
        break;
      }
    }
    out.put( "startPage", start != null && startPageProblem( start ) == null ? start : null );
    return out;
  }

  private static List<String> ids( JsonNode a ) {
    List<String> out = new ArrayList<>();
    for ( JsonNode n : a ) {
      if ( n.isTextual() && !out.contains( n.asText() ) ) {
        out.add( n.asText() );
      }
    }
    return out;
  }

  private static void links( JsonNode a, JsonNode loc, List<Map<String, Object>> out ) {
    for ( JsonNode l : a ) {
      String url = l.path( "url" ).asText( null );
      if ( url == null || BrandUrls.problem( url ) != null ) {
        continue;
      }
      String id = l.path( "id" ).asText();
      JsonNode own = loc == null ? null : loc.path( "navLinks" ).path( id );
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "id", id );
      m.put( "label", own != null && own.isTextual() ? own.asText() : l.path( "label" ).asText() );
      m.put( "url", url );
      out.add( m );
    }
  }

  /**
   * The checks the schema can't make. Errors: link URLs (as the other brand links), start pages, repeated roles, ids or
   * link ids in one rule. Warnings: rules after a {@code "*"} rule (they never apply), and, when the server's roles are
   * known, role names it doesn't have (roles from LDAP or single sign-on may still be right, so not an error).
   *
   * @param knownRoles the server's roles, or null when they can't be listed
   */
  public static void check( JsonNode brand, List<BrandProblem> errors, List<BrandProblem> warnings,
                            Collection<String> knownRoles ) {
    JsonNode layout = brand.path( "layout" );
    links( layout.path( "navLinks" ), "layout.navLinks", errors );
    start( layout.path( "startPage" ), "layout.startPage", errors );
    JsonNode rules = layout.path( "roles" );
    int everyone = -1;
    for ( int i = 0; i < rules.size(); i++ ) {
      String at = "layout.roles[" + i + "]";
      JsonNode r = rules.get( i );
      if ( everyone >= 0 ) {
        warnings.add( BrandProblem.of( at, "NAV_RULE_UNREACHABLE", at + " never applies: rule " + everyone
          + " is for everyone (*) and comes first" ) );
      }
      unique( r.path( "roles" ), at + ".roles", errors );
      for ( String k : List.of( "hideAreas", "hideNewItems", "hideAdminTabs" ) ) {
        unique( r.path( k ), at + "." + k, errors );
      }
      links( r.path( "navLinks" ), at + ".navLinks", errors );
      start( r.path( "startPage" ), at + ".startPage", errors );
      for ( JsonNode role : r.path( "roles" ) ) {
        String name = role.asText();
        if ( EVERYONE.equals( name ) ) {
          everyone = everyone < 0 ? i : everyone;
        } else if ( knownRoles != null && !knownRoles.contains( name ) ) {
          warnings.add( BrandProblem.of( at + ".roles", "NAV_ROLE_UNKNOWN", at + " names the role \"" + name
            + "\", which this server doesn't have" ) );
        }
      }
    }
  }

  private static void start( JsonNode s, String field, List<BrandProblem> errors ) {
    String p = s.isTextual() ? startPageProblem( s.asText() ) : null;
    if ( p != null ) {
      errors.add( BrandProblem.of( field, "START_PAGE", field + " " + p ) );
    }
  }

  private static void unique( JsonNode a, String field, List<BrandProblem> errors ) {
    Set<String> seen = new HashSet<>();
    for ( JsonNode n : a ) {
      if ( !seen.add( n.asText() ) ) {
        errors.add( BrandProblem.of( field, "DUPLICATE", field + " names \"" + n.asText() + "\" twice" ) );
        return;
      }
    }
  }

  private static void links( JsonNode a, String field, List<BrandProblem> errors ) {
    Set<String> ids = new HashSet<>();
    for ( int i = 0; i < a.size(); i++ ) {
      JsonNode l = a.get( i );
      if ( !ids.add( l.path( "id" ).asText() ) ) {
        errors.add( BrandProblem.of( field, "DUPLICATE", field + " has the link id \"" + l.path( "id" ).asText()
          + "\" twice" ) );
      }
      String p = l.path( "url" ).isTextual() ? BrandUrls.problem( l.path( "url" ).asText() ) : null;
      if ( p != null ) {
        errors.add( BrandProblem.of( field + "[" + i + "].url", "URL", field + "[" + i + "].url " + p ) );
      }
    }
  }
}
