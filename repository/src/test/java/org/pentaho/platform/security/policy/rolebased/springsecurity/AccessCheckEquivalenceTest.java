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

package org.pentaho.platform.security.policy.rolebased.springsecurity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.aopalliance.intercept.MethodInvocation;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.mt.ITenantManager;
import org.pentaho.platform.engine.security.PentahoSubstringRoleVoter;
import org.pentaho.platform.engine.security.authorization.AccessCheck;
import org.pentaho.platform.engine.security.authorization.AnyCheckGrants;
import org.pentaho.platform.engine.security.authorization.EveryAttributeGranted;
import org.pentaho.platform.engine.security.authorization.MethodAccessManager;
import org.pentaho.platform.engine.security.authorization.PermissionCheck;
import org.pentaho.platform.engine.security.authorization.RoleCheck;
import org.springframework.security.access.AccessDecisionVoter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.SecurityConfig;
import org.springframework.security.access.vote.AbstractAccessDecisionManager;
import org.springframework.security.access.vote.AffirmativeBased;
import org.springframework.security.access.vote.UnanimousBased;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * CWBA-719: the access checks and decisions that replace Spring Security's voters and access decision managers decide
 * as they did, for every combination of people and attributes tried here, and ask for the same permissions in the
 * same order.
 */
public class AccessCheckEquivalenceTest {

  private static final String P = "VOTE_AUTHZ_POLICY_";
  private final List<String> asked = new ArrayList<>();

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private IAuthorizationPolicy policy() {
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenAnswer( call -> {
      String action = call.getArgument( 0 );
      asked.add( action );
      if ( action.equals( "throws" ) ) {
        throw new IllegalStateException( "unknown user" );
      }
      return action.startsWith( "yes" );
    } );
    return policy;
  }

  private static List<Authentication> people() {
    List<Authentication> out = new ArrayList<>();
    for ( String roles : new String[] { "", "Anonymous", "Authenticated", "Authenticated,Administrator", "Admin", "Nobody",
      "Authenticated,Power User", P + "yes.a", "cn=Administrator", "Sales,Finance" } ) {
      out.add( new UsernamePasswordAuthenticationToken( "u", null, AuthorityUtils.commaSeparatedStringToAuthorityList( roles ) ) );
    }
    out.add( new AnonymousAuthenticationToken( "k", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    return out;
  }

  private static List<List<String>> rules() {
    String[] atoms = { "Authenticated", "Anonymous", "Nobody", "Admin", "Administrator", "Power User", P + "yes.a",
      P + "no.b", P + "throws", "ROLE_X", "vote_authz_policy_yes.c" };
    List<List<String>> out = new ArrayList<>();
    for ( String a : atoms ) {
      out.add( List.of( a ) );
      for ( String b : atoms ) {
        out.add( List.of( a, b ) );
        out.add( List.of( a, b, P + "yes.z" ) );
      }
    }
    return out;
  }

  private String old( AbstractAccessDecisionManager manager, Authentication who, List<String> rule ) {
    asked.clear();
    try {
      manager.decide( who, new Object(), SecurityConfig.createList( rule.toArray( new String[ 0 ] ) ) );
      return "A" + asked;
    } catch ( AccessDeniedException e ) {
      return "D" + asked;
    } catch ( RuntimeException e ) {
      return "E:" + e.getClass().getSimpleName() + asked;
    }
  }

  private String now( org.pentaho.platform.engine.security.authorization.AccessDecision decision, Authentication who,
                      List<String> rule ) {
    asked.clear();
    try {
      return ( decision.allows( who, rule ) ? "A" : "D" ) + asked;
    } catch ( RuntimeException e ) {
      return "E:" + e.getClass().getSimpleName() + asked;
    }
  }

  @Test
  public void addressesDecideAsAffirmativeBasedWithTheRoleThenThePolicyVoter() {
    IAuthorizationPolicy policy = policy();
    List<AccessDecisionVoter<?>> voters = List.of( new PentahoSubstringRoleVoter( "" ), new AuthorizationPolicyVoter( policy, P ) );
    AffirmativeBased before = new AffirmativeBased( voters );
    AnyCheckGrants after = new AnyCheckGrants( List.of( new RoleCheck( "" ), new PermissionCheck( policy, P ) ) );
    int n = compare( before, after );
    assertTrue( n > 1000 );
  }

  @Test
  public void methodsDecideAsUnanimousBasedWithThePolicyVoter() {
    IAuthorizationPolicy policy = policy();
    UnanimousBased before = new UnanimousBased( List.of( new AuthorizationPolicyVoter( policy, P ) ) );
    EveryAttributeGranted after = new EveryAttributeGranted( List.of( new PermissionCheck( policy, P ) ) );
    assertTrue( compare( before, after ) > 1000 );
  }

  @Test
  public void bothOrdersOfTwoChecksDecideAsBefore() {
    IAuthorizationPolicy policy = policy();
    // the order is part of the decision: which permissions are asked, and whether an exception comes first
    AffirmativeBased before = new AffirmativeBased( List.of( new AuthorizationPolicyVoter( policy, P ), new PentahoSubstringRoleVoter( "" ) ) );
    AnyCheckGrants after = new AnyCheckGrants( List.of( new PermissionCheck( policy, P ), new RoleCheck( "" ) ) );
    compare( before, after );
    UnanimousBased before2 = new UnanimousBased( List.of( new PentahoSubstringRoleVoter( "ROLE_" ), new AuthorizationPolicyVoter( policy, P ) ) );
    EveryAttributeGranted after2 = new EveryAttributeGranted( List.of( new RoleCheck( "ROLE_" ), new PermissionCheck( policy, P ) ) );
    compare( before2, after2 );
  }

  private int compare( AbstractAccessDecisionManager before, org.pentaho.platform.engine.security.authorization.AccessDecision after ) {
    int n = 0;
    for ( List<String> rule : rules() ) {
      for ( Authentication who : people() ) {
        assertEquals( rule + " for " + who.getAuthorities(), old( before, who, rule ), now( after, who, rule ) );
        n++;
      }
    }
    return n;
  }

  @Test
  public void aCheckHasASayOnlyOnItsAttributes() {
    assertTrue( new RoleCheck( "" ).supports( P + "x" ) );
    assertFalse( new RoleCheck( "ROLE_" ).supports( "Admin" ) );
    assertTrue( new PermissionCheck( policy(), P ).supports( P + "x" ) );
    assertFalse( new PermissionCheck( policy(), P ).supports( "Admin" ) );
    assertEquals( AccessCheck.Vote.ABSTAIN, new PermissionCheck( policy(), P ).vote( people().get( 0 ), List.of( "Admin" ) ) );
  }

  // ------------------------------------------------------------------ methods

  private static MethodInvocation call( Method m ) {
    MethodInvocation mi = mock( MethodInvocation.class );
    when( mi.getMethod() ).thenReturn( m );
    return mi;
  }

  private MethodAccessManager methods( Map<String, String> rules ) {
    return new MethodAccessManager( new EveryAttributeGranted( List.of( new PermissionCheck( policy(), P ) ) ), a -> {
      throw new AssertionError( "authenticated already" );
    }, ITenantManager.class, rules );
  }

  @Test
  public void aMethodNoRuleNamesRunsWithoutAskingWhoIsThere() throws Exception {
    Map<String, String> rules = new LinkedHashMap<>();
    rules.put( ITenantManager.class.getName() + ".createTenant", P + "yes.create" );
    MethodAccessManager m = methods( rules );
    Supplier<Authentication> nobody = () -> {
      throw new AuthenticationCredentialsNotFoundException( "none" );
    };
    Method other = ITenantManager.class.getMethod( "getTenant", String.class );
    assertTrue( m.authorize( nobody, call( other ) ).isGranted() );
    for ( Method create : ITenantManager.class.getMethods() ) {
      if ( create.getName().equals( "createTenant" ) ) {
        assertEquals( List.of( P + "yes.create" ), m.attributesOf( create ) );
        try {
          m.authorize( nobody, call( create ) );
          fail( "nobody signed in" );
        } catch ( AuthenticationCredentialsNotFoundException expected ) {
          // as before: not signed in
        }
        assertTrue( m.authorize( () -> people().get( 2 ), call( create ) ).isGranted() );
      }
    }
    assertNull( m.attributesOf( other ) );
  }

  @Test
  public void aRuleForAMethodTheInterfaceDoesntHaveOrAnAttributeNobodyDecidesIsAMistake() {
    for ( Map<String, String> bad : List.of( Map.of( "nothingLikeThis", P + "a" ), Map.of( "createTenant", "Admin" ),
      Map.of( "java.lang.Object.toString", P + "a" ) ) ) {
      try {
        methods( bad );
        fail( bad.toString() );
      } catch ( IllegalArgumentException expected ) {
        // refused when the file is read
      }
    }
  }

  @Test
  public void aSignInThatIsntAuthenticatedYetIsAuthenticatedFirst() throws Exception {
    Authentication raw = new TestingAuthenticationToken( "u", "p", "Authenticated" );
    raw.setAuthenticated( false );
    Authentication checked = new UsernamePasswordAuthenticationToken( "u", null, AuthorityUtils.createAuthorityList( "Authenticated" ) );
    MethodAccessManager m = new MethodAccessManager( new EveryAttributeGranted( List.of( new PermissionCheck( policy(), P ) ) ),
      a -> checked, ITenantManager.class, Map.of( "getTenant", P + "yes.read" ) );
    assertTrue( m.authorize( () -> raw, call( ITenantManager.class.getMethod( "getTenant", String.class ) ) ).isGranted() );
    assertSame( checked, SecurityContextHolder.getContext().getAuthentication() );
  }
}
