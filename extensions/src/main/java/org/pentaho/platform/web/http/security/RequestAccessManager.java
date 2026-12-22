/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.security;

import java.util.List;
import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;

import org.pentaho.platform.engine.security.authorization.AccessDecision;
import org.pentaho.platform.engine.security.authorization.SignedIn;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;

/**
 * Who may reach which address (CWBA-719), for Spring Security's {@code AuthorizationFilter}: the first rule that takes
 * the request decides, through an {@link AccessDecision}.
 *
 * <p>As {@code FilterSecurityInterceptor} with {@code <sec:filter-security-metadata-source>} decided: a request no rule
 * takes passes without a check, also for nobody signed in; for a request a rule takes, nobody signed in fails as not
 * signed in (the 401 or the sign-in page), and the rule's decision applies to everybody else.</p>
 */
public class RequestAccessManager implements AuthorizationManager<HttpServletRequest> {

  private final AccessDecision decision;
  private final AuthenticationManager authenticationManager;
  private final List<RequestAccessRule> rules;

  /** @param rules in order: the first that takes a request decides */
  public RequestAccessManager( AccessDecision decision, AuthenticationManager authenticationManager,
                               List<RequestAccessRule> rules ) {
    this.decision = decision;
    this.authenticationManager = authenticationManager;
    this.rules = List.copyOf( rules );
    for ( RequestAccessRule rule : this.rules ) {
      rule.matcher();
      for ( String attribute : rule.attributes() ) {
        if ( !decision.supports( attribute ) ) {
          throw new IllegalArgumentException( "Unsupported configuration attributes: [" + attribute + "] in " + rule );
        }
      }
    }
  }

  public List<RequestAccessRule> getRules() {
    return rules;
  }

  public AccessDecision getDecision() {
    return decision;
  }

  /** The rule that decides a request; {@code null} when none takes it. */
  public RequestAccessRule ruleFor( HttpServletRequest request ) {
    for ( RequestAccessRule rule : rules ) {
      if ( rule.matcher().matches( request ) ) {
        return rule;
      }
    }
    return null;
  }

  @Override
  public AuthorizationResult authorize( Supplier<Authentication> authentication, HttpServletRequest request ) {
    RequestAccessRule rule = ruleFor( request );
    if ( rule == null ) {
      return new AuthorizationDecision( true ); // no rule: passes without a check
    }
    Authentication who = SignedIn.of( authentication, authenticationManager );
    return new AuthorizationDecision( decision.allows( who, rule.attributes() ) );
  }

  /** For Spring Security 6, whose interface still has this method; Spring Security 7 calls {@link #authorize}. */
  @Deprecated
  public AuthorizationDecision check( Supplier<Authentication> authentication, HttpServletRequest request ) {
    return (AuthorizationDecision) authorize( authentication, request );
  }
}
