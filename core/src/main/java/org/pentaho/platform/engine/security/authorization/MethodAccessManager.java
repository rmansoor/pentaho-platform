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

package org.pentaho.platform.engine.security.authorization;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.aopalliance.intercept.MethodInvocation;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.util.PatternMatchUtils;
import org.springframework.util.StringUtils;

/**
 * Which methods of an interface need what (CWBA-719): {@code method name -> attributes} (comma-separated), decided by
 * an {@link AccessDecision}. Use it in Spring Security's {@code AuthorizationManagerBeforeMethodInterceptor}.
 *
 * <p>As {@code <sec:method-security-metadata-source>} with {@code MethodSecurityInterceptor} decided: a name names every
 * method of the interface by that name (a {@code *} at either end matches more names); a method no rule names runs
 * without a check, also for nobody signed in; for a method a rule names, nobody signed in fails as not signed in.</p>
 */
public class MethodAccessManager implements AuthorizationManager<MethodInvocation> {

  private final AccessDecision decision;
  private final AuthenticationManager authenticationManager;
  private final Map<Method, List<String>> rules = new HashMap<>();

  /**
   * @param type    the interface whose methods are protected
   * @param methods method name, or {@code <interface>.<method name>} as in the old files, to attributes
   */
  public MethodAccessManager( AccessDecision decision, AuthenticationManager authenticationManager, Class<?> type,
                              Map<String, String> methods ) {
    this.decision = decision;
    this.authenticationManager = authenticationManager;
    for ( Map.Entry<String, String> rule : methods.entrySet() ) {
      String name = rule.getKey().trim();
      if ( name.startsWith( type.getName() + "." ) ) {
        name = name.substring( type.getName().length() + 1 );
      } else if ( name.contains( "." ) ) {
        throw new IllegalArgumentException( "\"" + rule.getKey() + "\" isn't a method of " + type.getName() );
      }
      List<String> attributes = attributes( rule.getValue() );
      for ( String attribute : attributes ) {
        if ( !decision.supports( attribute ) ) {
          throw new IllegalArgumentException( "Unsupported configuration attributes: [" + attribute + "]" );
        }
      }
      boolean found = false;
      for ( Method m : type.getMethods() ) {
        if ( m.getName().equals( name ) || PatternMatchUtils.simpleMatch( name, m.getName() ) ) {
          rules.put( m, attributes ); // a later, more specific name replaces an earlier one, as before
          found = true;
        }
      }
      if ( !found ) {
        throw new IllegalArgumentException( "Couldn't find method '" + name + "' on '" + type + "'" );
      }
    }
  }

  static List<String> attributes( String commaSeparated ) {
    List<String> out = new ArrayList<>();
    for ( String a : StringUtils.commaDelimitedListToStringArray( commaSeparated ) ) {
      out.add( a.trim() );
    }
    return Collections.unmodifiableList( out );
  }

  /** The attributes of a method; {@code null} when no rule names it. */
  public List<String> attributesOf( Method method ) {
    return rules.get( method );
  }

  @Override
  public AuthorizationResult authorize( Supplier<Authentication> authentication, MethodInvocation invocation ) {
    List<String> attributes = rules.get( invocation.getMethod() );
    if ( attributes == null ) {
      return new AuthorizationDecision( true ); // no rule: runs without a check
    }
    Authentication who = SignedIn.of( authentication, authenticationManager );
    return new AuthorizationDecision( decision.allows( who, attributes ) );
  }

  /** For Spring Security 6, whose interface still has this method; Spring Security 7 calls {@link #authorize}. */
  @Deprecated
  public AuthorizationDecision check( Supplier<Authentication> authentication, MethodInvocation invocation ) {
    return (AuthorizationDecision) authorize( authentication, invocation );
  }
}
