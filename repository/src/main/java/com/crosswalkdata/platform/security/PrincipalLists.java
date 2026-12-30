/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryCreateAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryReadAction;

/**
 * CWBA-952: who may read the server's user and role names. The full lists are for those who manage security; anyone
 * who may share something finds names through a search that answers a few at a time.
 */
public final class PrincipalLists {

  /** Fewest characters a search needs, unless the caller manages security. */
  public static final int MIN_QUERY = 2;

  /** Most names a search answers. */
  public static final int MAX_RESULTS = 20;

  /** The pentaho.xml setting: {@code prefix} (default) or {@code exact}. */
  public static final String SEARCH_SETTING = "principals-search";

  /** Said when a full list is refused. */
  public static final String LIST_REFUSED =
    "The full user and role lists need the Administer Security permission. Search names with /api/userrolelist/search.";

  private PrincipalLists() {
  }

  /** May the caller read every user or role name: Read, Create and Administer Security, as elsewhere in the API. */
  public static boolean mayListAll() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( RepositoryReadAction.NAME )
      && policy.isAllowed( RepositoryCreateAction.NAME ) && policy.isAllowed( AdministerSecurityAction.NAME );
  }

  /**
   * May the caller search names: anyone who may share something. For now that is any signed-in user; this is the one
   * place to tighten it.
   */
  public static boolean maySearch() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    return session != null && session.isAuthenticated();
  }

  /** {@code true} when the site lets searches match only a whole name. */
  public static boolean exactOnly() {
    return "exact".equalsIgnoreCase( Objects.toString( PentahoSystem.getSystemSetting( SEARCH_SETTING, "prefix" ),
      "prefix" ).trim() );
  }

  /**
   * The names that match {@code query}, sorted, at most {@link #MAX_RESULTS}. Someone who manages security finds by
   * prefix with any query, an empty one included; anyone else needs {@link #MIN_QUERY} characters, and with
   * {@code exact} a whole name.
   *
   * @return the matches; empty when the query is too short
   */
  public static List<String> search( Collection<String> names, String query, boolean manager, boolean exact ) {
    String q = query == null ? "" : query.trim().toLowerCase( Locale.ROOT );
    if ( !manager && q.length() < MIN_QUERY ) {
      return java.util.Collections.emptyList();
    }
    boolean whole = exact && !manager;
    return names.stream()
      .filter( Objects::nonNull )
      .distinct()
      .filter( n -> {
        String name = n.toLowerCase( Locale.ROOT );
        return whole ? name.equals( q ) : name.startsWith( q );
      } )
      .sorted( String.CASE_INSENSITIVE_ORDER )
      .limit( MAX_RESULTS )
      .collect( Collectors.toList() );
  }
}
